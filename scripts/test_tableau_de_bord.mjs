// EcoSense Smart - test du tableau de bord dans Chrome headless (protocole DevTools, sans dépendance npm).
//
// Usage : node scripts/test_tableau_de_bord.mjs [dossier-captures]
//   CHROME=<chemin de chrome>  (défaut : emplacements Windows / Linux / macOS usuels)
//   ECOSENSE_OPERATEUR_PASSWORD / ECOSENSE_ADMIN_PASSWORD  (défaut : lus dans .env)
//
// Pour operateur puis admin : connexion par le formulaire Keycloak (PKCE), ouverture des 4 onglets, relevé des
// erreurs JavaScript, des messages console d'erreur et des réponses HTTP >= 400, visibilité des boutons réservés à
// ADMIN, capture d'écran de chaque onglet, rafraîchissement du jeton, puis déconnexion. Code de sortie 0 si tout est conforme.
import { spawn } from "node:child_process";
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const RACINE = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const URL_TB = "http://localhost:3000/";
const CAPTURES = process.argv[2] ? resolve(process.argv[2]) : null;
const ONGLETS = ["mesures", "previsions", "alertes", "regles"];
// boutons réservés à ADMIN, vérifiés quand leur onglet est affiché
const BOUTONS_ADMIN = { mesures: ["#importCard"], previsions: ["#batchCard"], regles: ["#reloadRules", ".rule-edit"] };

function env() {
  const out = { ...process.env };
  const f = join(RACINE, ".env");
  if (existsSync(f)) {
    for (const l of readFileSync(f, "utf8").split(/\r?\n/)) {
      const m = l.match(/^\s*([A-Z0-9_]+)\s*=\s*(.*)\s*$/);
      if (m && out[m[1]] === undefined) out[m[1]] = m[2];
    }
  }
  return out;
}

function chrome() {
  const c = [process.env.CHROME, "C:/Program Files/Google/Chrome/Application/chrome.exe",
    "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe", "/usr/bin/google-chrome", "/usr/bin/chromium",
    "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"].filter(Boolean);
  const p = c.find((x) => existsSync(x));
  if (!p) throw new Error("Chrome introuvable (variable CHROME)");
  return p;
}

const attendre = (ms) => new Promise((r) => setTimeout(r, ms));

class Cdp {
  constructor(ws) { this.ws = ws; this.id = 0; this.attente = new Map(); this.ecouteurs = []; }
  static async ouvrir(url) {
    const ws = new WebSocket(url);
    await new Promise((ok, ko) => { ws.onopen = ok; ws.onerror = ko; });
    const c = new Cdp(ws);
    ws.onmessage = (e) => {
      const m = JSON.parse(e.data);
      if (m.id && c.attente.has(m.id)) {
        const { ok, ko } = c.attente.get(m.id); c.attente.delete(m.id);
        m.error ? ko(new Error(m.error.message)) : ok(m.result);
      } else if (m.method) c.ecouteurs.forEach((f) => f(m));
    };
    return c;
  }
  envoyer(method, params = {}, sessionId) {
    const id = ++this.id;
    this.ws.send(JSON.stringify({ id, method, params, ...(sessionId ? { sessionId } : {}) }));
    return new Promise((ok, ko) => this.attente.set(id, { ok, ko }));
  }
}

async function session(cdp, journal) {
  const { targetId } = await cdp.envoyer("Target.createTarget", { url: "about:blank" });
  const { sessionId } = await cdp.envoyer("Target.attachToTarget", { targetId, flatten: true });
  const s = (m, p) => cdp.envoyer(m, p, sessionId);
  cdp.ecouteurs.push((m) => {
    if (m.sessionId !== sessionId) return;
    if (m.method === "Runtime.exceptionThrown") {
      const d = m.params.exceptionDetails;
      journal.exceptions.push(`${d.exception?.description || d.text} (${d.url || ""}:${d.lineNumber})`);
    } else if (m.method === "Runtime.consoleAPICalled" && m.params.type === "error") {
      journal.console.push(m.params.args.map((a) => a.value ?? a.description).join(" "));
    } else if (m.method === "Network.responseReceived" && m.params.response.status >= 400) {
      journal.http.push(`${m.params.response.status} ${m.params.response.url}`);
    } else if (m.method === "Network.loadingFailed" && !m.params.canceled) {
      journal.http.push(`échec ${m.params.errorText} (${m.params.type})`);
    }
  });
  await s("Page.enable"); await s("Runtime.enable"); await s("Network.enable");
  await s("Emulation.setDeviceMetricsOverride", { width: 1440, height: 1000, deviceScaleFactor: 1, mobile: false });
  return { s, fermer: () => cdp.envoyer("Target.closeTarget", { targetId }) };
}

async function evaluer(s, expr) {
  const r = await s("Runtime.evaluate", { expression: expr, awaitPromise: true, returnByValue: true });
  if (r.exceptionDetails) throw new Error(`${expr} : ${r.exceptionDetails.text}`);
  return r.result.value;
}

async function attendreQue(s, expr, delai = 20000, quoi = expr) {
  const t0 = Date.now();
  while (Date.now() - t0 < delai) {
    try { if (await evaluer(s, expr)) return; } catch { /* navigation en cours */ }
    await attendre(200);
  }
  throw new Error(`délai dépassé : ${quoi}`);
}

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
  await attendreQue(s, "document.querySelectorAll('#status .pill.up').length === 6", 20000, "6 services UP dans l'en-tête");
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
const profil = mkdtempSync(join(tmpdir(), "ecosense-chrome-"));
const port = 9333;
const proc = spawn(chrome(), ["--headless=new", `--remote-debugging-port=${port}`, `--user-data-dir=${profil}`,
  "--no-first-run", "--no-default-browser-check", "--disable-extensions", "about:blank"], { stdio: "ignore" });
let code = 1;
try {
  let ws;
  for (let i = 0; i < 50 && !ws; i++) {
    try { ws = (await (await fetch(`http://127.0.0.1:${port}/json/version`)).json()).webSocketDebuggerUrl; }
    catch { await attendre(200); }
  }
  const cdp = await Cdp.ouvrir(ws);
  const resultats = [];
  let conforme = true;
  for (const [u, mdp, admin] of comptes) {
    const r = await scenario(cdp, u, mdp);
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
  cdp.ws.close();
} catch (err) {
  console.error("ÉCHEC :", err.message);
} finally {
  proc.kill();
  await attendre(500);
  try { rmSync(profil, { recursive: true, force: true }); } catch { /* profil verrouillé */ }
}
process.exit(code);
