// EcoSense Smart - test du tableau de bord dans Chrome headless (protocole DevTools, sans dépendance npm).
//
// Usage : node scripts/test_tableau_de_bord.mjs [dossier-captures]
//   CHROME=<chemin de chrome>  (défaut : emplacements Windows / Linux / macOS usuels)
//   ECOSENSE_OPERATEUR_PASSWORD / ECOSENSE_ADMIN_PASSWORD  (défaut : lus dans .env)
//
// Pour operateur puis admin : connexion par le formulaire Keycloak (PKCE), ouverture des 4 onglets, relevé des
// erreurs JavaScript, des messages console d'erreur et des réponses HTTP >= 400, visibilité des boutons réservés à
// ADMIN, capture d'écran de chaque onglet, rafraîchissement du jeton, puis déconnexion. Code de sortie 0 si tout est conforme.
import { mkdirSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { attendre, attendreQue, env, evaluer, lancerChrome, session } from "./lib_chrome.mjs";

const URL_TB = "http://localhost:3000/";
const CAPTURES = process.argv[2] ? resolve(process.argv[2]) : null;
const ONGLETS = ["mesures", "previsions", "alertes", "regles"];
// boutons réservés à ADMIN, vérifiés quand leur onglet est affiché
const BOUTONS_ADMIN = { mesures: ["#importCard"], previsions: ["#batchCard"], regles: ["#reloadRules", ".rule-edit"] };

async function capture(s, nom) {
  if (!CAPTURES) return;
  const { data } = await s("Page.captureScreenshot", { format: "png" });
  writeFileSync(join(CAPTURES, nom), Buffer.from(data, "base64"));
}

async function scenario(cdp, utilisateur, motDePasse) {
  const journal = { exceptions: [], console: [], http: [] };
  const { s, fermer } = await session(cdp, journal);
  const r = { utilisateur, onglets: {}, boutons_admin_visibles: {} };
  await s("Page.navigate", { url: URL_TB });
  await attendreQue(s, "!!document.querySelector('#kc-form-login')", 20000, "page de connexion Keycloak");
  r.page_connexion = await evaluer(s, "location.origin + location.pathname");
  await evaluer(s, `(() => { document.querySelector('#username').value = ${JSON.stringify(utilisateur)};
    document.querySelector('#password').value = ${JSON.stringify(motDePasse)};
    document.querySelector('#kc-form-login').submit(); return true; })()`);
  await attendreQue(s, "location.origin === 'http://localhost:3000' && !document.querySelector('#user').hidden",
    20000, "retour au tableau de bord, connecté");
  r.en_tete = await evaluer(s, "({ utilisateur: document.querySelector('#userName').textContent, role: document.querySelector('#userRole').textContent, deconnexion: !!document.querySelector('#logoutBtn') })");
  // 6 pastilles de base, +3 (prometheus, grafana, zipkin) si le profil compose « obs » est actif : toutes UP
  await attendreQue(s, "(n => n >= 6 && document.querySelectorAll('#status .pill.up').length === n)(document.querySelectorAll('#status .pill').length)",
    20000, "toutes les pastilles de l'en-tête UP (6 ou 9)");
  r.etat_plateforme = await evaluer(s, "[...document.querySelectorAll('#status .pill')].map(p => p.textContent + ':' + (p.classList.contains('up') ? 'UP' : 'DOWN'))");

  const contenu = {
    mesures: "document.querySelectorAll('#mesures canvas').length === 4 && !!window.Chart",
    previsions: "document.querySelectorAll('#previsions canvas').length === 4",
    alertes: "document.querySelector('#stats').children.length > 0 && document.querySelector('#alertTable').innerHTML.length > 0",
    regles: "!!document.querySelector('#rulesTable table')",
  };
  for (const o of ONGLETS) {
    const avant = journal.exceptions.length + journal.console.length + journal.http.length;
    await evaluer(s, `document.querySelector('.tab[data-tab="${o}"]').click(), true`);
    await attendreQue(s, `document.querySelector('#${o}').classList.contains('active') && (${contenu[o]})`, 15000, `onglet ${o}`);
    await attendre(800);
    r.onglets[o] = {
      affiche: await evaluer(s, `getComputedStyle(document.querySelector('#${o}')).display !== 'none'`),
      nouvelles_erreurs: journal.exceptions.length + journal.console.length + journal.http.length - avant,
    };
    for (const b of BOUTONS_ADMIN[o] || []) {
      r.boutons_admin_visibles[b] = await evaluer(s, `[...document.querySelectorAll('${b}')].some(e => e.offsetParent !== null)`);
    }
    if (o === "previsions") {    // onglet rempli avant la capture : prévisions GRU et Transformer à partir de la dernière mesure
      await evaluer(s, "document.querySelector('#compareBtn').click(), true");
      await attendreQue(s, "!!document.querySelector('#predTable table') && !document.querySelector('#compareBtn').disabled",
        30000, "prévisions affichées (GRU et Transformer)");
      await attendre(1200);
      r.previsions_lignes = await evaluer(s, "document.querySelectorAll('#predTable tr').length - 1");
      // langue du navigateur : 31/12/2016 (fr-FR) et non 12/31/2016
      r.format_date = await evaluer(s, "new Intl.DateTimeFormat(navigator.language).format(new Date(2016, 11, 31)) + ' (' + navigator.language + ')'");
    }
    if (o === "regles") r.regles = await evaluer(s, "document.querySelectorAll('#rulesTable tr').length - 1");
    if (o === "alertes") r.alertes_total = await evaluer(s, "document.querySelector('#stats .stat .v')?.textContent");
    await capture(s, `${utilisateur}-${o}.png`);
  }
  r.bouton_acquitter_visible = await evaluer(s, "(document.querySelector('.tab[data-tab=\"alertes\"]').click(), true)")
    && await (async () => { await attendre(1500); return evaluer(s, "[...document.querySelectorAll('#alertTable button')].some(e => e.offsetParent !== null)"); })();

  // rafraîchissement du jeton (flux refresh_token de keycloak-js), puis appel d'API avec le nouveau jeton
  r.rafraichissement_jeton = await evaluer(s, `(async () => {
    const avant = keycloak.token, expAvant = keycloak.tokenParsed.exp;
    await new Promise((ok) => setTimeout(ok, 1100));
    const rafraichi = await keycloak.updateToken(-1);
    const stats = await api("/api/alerts/stats");
    return { rafraichi, jeton_change: avant !== keycloak.token, exp_avant: expAvant, exp_apres: keycloak.tokenParsed.exp,
             appel_api_apres: stats.total };
  })()`);
  await evaluer(s, "document.querySelector('#logoutBtn').click(), true");
  await attendreQue(s, "!!document.querySelector('#kc-form-login')", 20000, "retour à la connexion après déconnexion");
  r.deconnexion = "ok";
  r.erreurs = journal;
  await fermer();
  return r;
}

const e = env();
const comptes = [["operateur", e.ECOSENSE_OPERATEUR_PASSWORD || "operateur", false],
                 ["admin", e.ECOSENSE_ADMIN_PASSWORD || "admin", true]];
if (CAPTURES) mkdirSync(CAPTURES, { recursive: true });
let code = 1;
let chrome;
try {
  chrome = await lancerChrome(9333);
  const resultats = [];
  let conforme = true;
  for (const [u, mdp, admin] of comptes) {
    const r = await scenario(chrome.cdp, u, mdp);
    const erreurs = r.erreurs.exceptions.length + r.erreurs.console.length + r.erreurs.http.length;
    const boutonsOk = Object.values(r.boutons_admin_visibles).every((v) => v === admin);
    r.conforme = erreurs === 0 && boutonsOk && r.en_tete.role === (admin ? "ADMIN" : "OPERATEUR")
      && Object.values(r.onglets).every((o) => o.affiche && o.nouvelles_erreurs === 0)
      && r.rafraichissement_jeton.rafraichi && r.rafraichissement_jeton.jeton_change;
    conforme &&= r.conforme;
    resultats.push(r);
  }
  console.log(JSON.stringify(resultats, null, 2));
  code = conforme ? 0 : 2;
} catch (err) {
  console.error("ÉCHEC :", err.message);
} finally {
  if (chrome) await chrome.arreter();
}
process.exit(code);
