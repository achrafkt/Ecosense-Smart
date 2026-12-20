// EcoSense Smart — tableau de bord (vanilla JS + Chart.js).
// Les API sont appelées via le proxy nginx /api/ -> api-gateway:8080 (routage Eureka vers les services).
// Connexion obligatoire (Keycloak, client public ecosense-dashboard, Authorization Code + PKCE S256) : chaque appel
// porte Authorization: Bearer <jeton> ; le jeton (5 min) est rafraîchi automatiquement.
const CAPTEUR = () => document.getElementById("capteur").value || "JENA-01";
const VARS = [
  { key: "T", field: "temperature", code: "TEMPERATURE", label: "Température", unit: "°C" },
  { key: "p", field: "pression", code: "PRESSION", label: "Pression", unit: "mbar" },
  { key: "rh", field: "humidite", code: "HUMIDITE", label: "Humidité", unit: "%" },
  { key: "wv", field: "vitesseVent", code: "VENT", label: "Vent", unit: "m/s" },
];
const COLORS = { obs: "#1d2a24", GRU: "#0a7d3c", TRANSFORMER: "#d9822b", alert: "#c0392b" };
const charts = {};

// ---------------------------------------------------------------- utilitaires
const $ = (id) => document.getElementById(id);
const fmt = (v, d = 2) => (v === null || v === undefined ? "—" : Number(v).toFixed(d));
const label = (iso) => iso.slice(5, 16).replace("T", " ");
// arithmétique horaire en UTC : évite les heures sautées/doublées des changements d'heure locaux
const addHours = (s, h) => new Date(new Date(s.slice(0, 19) + "Z").getTime() + h * 3600e3).toISOString().slice(0, 19);
const inputTime = (id) => ($(id).value ? $(id).value + (($(id).value.length === 16) ? ":00" : "") : null);

// ---------------------------------------------------------------- authentification (keycloak-js)
const keycloak = new Keycloak({
  url: window.ECOSENSE_KEYCLOAK_URL || `${location.protocol}//${location.hostname}:8180`,
  realm: "ecosense",
  clientId: "ecosense-dashboard",
});
const roles = () => keycloak.tokenParsed?.realm_access?.roles || [];
const estAdmin = () => roles().includes("ADMIN");

// jeton valable au moins 30 s de plus, sinon rafraîchi ; session expirée : retour à la page de connexion
async function jeton() {
  try { await keycloak.updateToken(30); } catch { await keycloak.login(); }
  return keycloak.token;
}
keycloak.onTokenExpired = () => keycloak.updateToken(30).catch(() => keycloak.login());

function afficherUtilisateur() {
  const admin = estAdmin();
  document.body.classList.toggle("is-admin", admin);
  $("userName").textContent = keycloak.tokenParsed?.preferred_username || "";
  $("userRole").textContent = admin ? "ADMIN" : "OPERATEUR";
  $("userRole").className = `role ${admin ? "ADMIN" : "OPERATEUR"}`;
  $("user").hidden = false;
}
$("logoutBtn").addEventListener("click", () => keycloak.logout({ redirectUri: `${location.origin}/` }));

async function api(url, opts = {}) {
  const headers = { ...(opts.headers || {}), Authorization: `Bearer ${await jeton()}` };
  const r = await fetch(url, { ...opts, headers });
  if (r.status === 401) { await keycloak.login(); }
  const text = await r.text();
  let body; try { body = text ? JSON.parse(text) : null; } catch { body = text; }
  if (!r.ok) throw new Error((body && (body.detail || body.message)) || `${r.status} ${r.statusText}`);
  return body;
}

function chart(id, labels, datasets) {
  if (charts[id]) charts[id].destroy();
  charts[id] = new Chart($(id), {
    type: "line",
    data: { labels, datasets },
    options: {
      animation: false, responsive: true, maintainAspectRatio: false, spanGaps: true,
      interaction: { mode: "index", intersect: false },
      plugins: { legend: { labels: { boxWidth: 12, font: { size: 11 } } } },
      scales: { x: { ticks: { maxTicksLimit: 8, font: { size: 10 } } }, y: { ticks: { font: { size: 10 } } } },
      elements: { point: { radius: 0 }, line: { borderWidth: 1.5 } },
    },
  });
}

function setResult(id, html, error = false) {
  $(id).innerHTML = html;
  $(id).classList.toggle("error", error);
}

// ---------------------------------------------------------------- état des services
async function status() {
  // état publié par la passerelle d'après l'annuaire Eureka (ai-inference n'est pas exposé directement)
  const svc = [["observation", "observation-service"], ["prediction", "prediction-service"],
               ["alertes", "environment-alert-service"], ["ai-inference", "ai-inference"], ["rabbitmq", "rabbitmq"], ["keycloak", "keycloak"]];
  let etat = {};
  try { etat = await api("/api/platform/status"); } catch { /* passerelle indisponible */ }
  const out = svc.map(([n, id]) => [n, etat[id] === "UP"]);
  // profil compose « obs » : prometheus, grafana et zipkin n'apparaissent que s'ils sont déployés
  ["prometheus", "grafana", "zipkin"].filter((id) => id in etat).forEach((id) => out.push([id, etat[id] === "UP"]));
  $("status").innerHTML = out.map(([n, ok]) => `<span class="pill ${ok ? "up" : "down"}">${n}</span>`).join("");
}

// ---------------------------------------------------------------- onglets
document.querySelectorAll(".tab").forEach((b) => b.addEventListener("click", () => {
  document.querySelectorAll(".tab, .panel").forEach((e) => e.classList.remove("active"));
  b.classList.add("active");
  $(b.dataset.tab).classList.add("active");
  if (b.dataset.tab === "alertes") loadAlerts();
  if (b.dataset.tab === "regles") loadRules();
}));

// ---------------------------------------------------------------- mesures
$("importForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const btn = e.submitter; btn.disabled = true;
  setResult("importResult", "Import en cours…");
  try {
    const fd = new FormData(); fd.append("file", $("csvFile").files[0]);
    const r = await api(`/api/data/import?capteurCode=${encodeURIComponent(CAPTEUR())}`, { method: "POST", body: fd });
    setResult("importResult", `<b>${r.nbImportees}</b> mesures stockées (dont ${r.nbIncompletes} incomplètes), `
      + `<b>${r.nbRejetees}</b> rejetées, ${r.nbDoublons} doublons sur ${r.nbLignes} lignes.`
      + (r.erreurs.length ? `<br>${r.erreurs.slice(0, 5).join("<br>")}` : ""));
    await loadSeries();
  } catch (err) { setResult("importResult", err.message, true); }
  btn.disabled = false;
});

async function loadSeries() {
  const h = $("hours").value, fin = inputTime("endTime");
  let url = `/api/observations?capteurCode=${encodeURIComponent(CAPTEUR())}&heures=${h}`;
  if (fin) url += `&fin=${fin}`;
  const obs = await api(url);
  if (!obs.length) return;
  const debut = obs[0].horodatage, end = obs[obs.length - 1].horodatage;
  let alerts = [];
  try { alerts = await api(`/api/alerts?capteurCode=${encodeURIComponent(CAPTEUR())}&debut=${debut}&fin=${end}&limite=2000`); } catch { /* service d'alerte indisponible */ }
  const labels = obs.map((o) => label(o.horodatage));
  for (const v of VARS) {
    const al = new Set(alerts.filter((a) => a.variable === v.code).map((a) => a.horodatage.slice(0, 16)));
    chart(`c_${v.key}`, labels, [
      { label: `${v.label} mesurée`, data: obs.map((o) => o[v.field]), borderColor: COLORS.obs },
      { label: "Alertes", data: obs.map((o) => (al.has(o.horodatage.slice(0, 16)) ? o[v.field] : null)),
        borderColor: COLORS.alert, backgroundColor: COLORS.alert, showLine: false, pointRadius: 4 },
    ]);
  }
}
$("refresh").addEventListener("click", () => loadSeries().catch((e) => alert(e.message)));

// ---------------------------------------------------------------- prévisions
async function predict(modele, fin) {
  const body = { capteurCode: CAPTEUR(), modele };
  if (fin) body.fin = fin;
  return api("/api/predictions", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
}

async function showForecasts(preds) {
  const emission = preds[0].dateEmission;
  const obs = await api(`/api/observations?capteurCode=${encodeURIComponent(CAPTEUR())}&heures=96&fin=${addHours(emission, 24)}`);
  const times = []; for (let h = -71; h <= 24; h++) times.push(addHours(emission, h));
  const byTime = Object.fromEntries(obs.map((o) => [o.horodatage.slice(0, 16), o]));
  for (const v of VARS) {
    const ds = [{ label: "Mesurée", data: times.map((t) => byTime[t.slice(0, 16)]?.[v.field] ?? null), borderColor: COLORS.obs }];
    for (const p of preds) {
      const vals = Object.fromEntries(p.valeurs.filter((x) => x.variable === v.code).map((x) => [x.cible.slice(0, 16), x.valeur]));
      const last = byTime[emission.slice(0, 16)]?.[v.field];
      ds.push({ label: `Prévision ${p.modele}`, borderColor: COLORS[p.modele], borderDash: [5, 3], pointRadius: 3,
        data: times.map((t) => (t.slice(0, 16) === emission.slice(0, 16) ? last : vals[t.slice(0, 16)] ?? null)) });
    }
    chart(`f_${v.key}`, times.map(label), ds);
  }
  const head = `<tr><th>Variable</th><th>Modèle</th>${[1, 3, 6, 12, 24].map((h) => `<th class="num">+${h} h</th>`).join("")}</tr>`;
  const rows = preds.flatMap((p) => VARS.map((v) => `<tr><td>${v.label} (${v.unit})</td><td>${p.modele}</td>${[1, 3, 6, 12, 24].map((h) =>
    `<td class="num">${fmt(p.valeurs.find((x) => x.variable === v.code && x.horizonH === h)?.valeur)}</td>`).join("")}</tr>`));
  $("predTable").innerHTML = `<table>${head}${rows.join("")}</table>`;
}

$("predictBtn").addEventListener("click", async (e) => {
  e.target.disabled = true; setResult("predInfo", "Prévision en cours…");
  try {
    const p = await predict($("modele").value, inputTime("predEnd"));
    setResult("predInfo", `Émise à <b>${p.dateEmission.replace("T", " ")}</b> · modèle ${p.modele} · `
      + `inférence <b>${fmt(p.latenceModeleMs, 1)} ms</b> · bout en bout <b>${fmt(p.latenceTotaleMs, 0)} ms</b>`);
    await showForecasts([p]);
  } catch (err) { setResult("predInfo", err.message, true); }
  e.target.disabled = false;
});

$("compareBtn").addEventListener("click", async (e) => {
  e.target.disabled = true; setResult("predInfo", "Prévisions GRU et Transformer…");
  try {
    const fin = inputTime("predEnd");
    const g = await predict("GRU", fin), t = await predict("TRANSFORMER", fin);
    setResult("predInfo", `Émises à <b>${g.dateEmission.replace("T", " ")}</b> · GRU : ${fmt(g.latenceModeleMs, 1)} ms / ${fmt(g.latenceTotaleMs, 0)} ms`
      + ` · Transformer : ${fmt(t.latenceModeleMs, 1)} ms / ${fmt(t.latenceTotaleMs, 0)} ms (inférence / bout en bout)`);
    await showForecasts([g, t]);
  } catch (err) { setResult("predInfo", err.message, true); }
  e.target.disabled = false;
});

$("batchBtn").addEventListener("click", async (e) => {
  e.target.disabled = true; setResult("batchResult", "Calcul en cours, patientez…");
  try {
    const r = await api(`/api/predictions/batch?capteurCode=${encodeURIComponent(CAPTEUR())}&modele=GRU`
      + `&debut=${inputTime("batchStart")}&fin=${inputTime("batchEnd")}&reevaluer=true`, { method: "POST" });
    const re = r.reevaluationAlertes || {};
    // la réévaluation des alertes est asynchrone (prediction.batch.completed -> RabbitMQ -> service d'alerte)
    setResult("batchResult", `<b>${r.previsions}</b> prévisions (${r.ignorees} fenêtres ignorées) en ${fmt(r.latenceTotaleMs / 1000, 1)} s · `
      + (re.mode === "asynchrone" ? "réévaluation des alertes en cours (RabbitMQ)…" : `alertes créées : <b>${re.alertesCreees ?? "—"}</b>`));
    refreshBadge();
    if (re.mode === "asynchrone") [5, 15, 45].forEach((s) => setTimeout(refreshBadge, s * 1000));
  } catch (err) { setResult("batchResult", err.message, true); }
  e.target.disabled = false;
});

// ---------------------------------------------------------------- alertes
async function refreshBadge() {
  try { const s = await api("/api/alerts/stats"); $("badge").textContent = s.parStatut.OUVERTE || ""; } catch { /* ignore */ }
}

async function loadAlerts() {
  const s = await api("/api/alerts/stats");
  const card = (v, l) => `<div class="stat"><div class="v">${v ?? 0}</div><div class="l">${l}</div></div>`;
  $("stats").innerHTML = card(s.total, "alertes au total") + card(s.parStatut.OUVERTE, "ouvertes")
    + card(s.parSeverite.CRITIQUE, "critiques") + card(s.parType.ECART_PREVISION, "écarts à la prévision")
    + card(s.parType.CAPTEUR_FIGE, "capteurs figés") + card(s.parType.DEPASSEMENT_SEUIL, "dépassements de seuil");
  $("badge").textContent = s.parStatut.OUVERTE || "";
  let url = "/api/alerts?limite=300";
  if ($("fStatut").value) url += `&statut=${$("fStatut").value}`;
  if ($("fType").value) url += `&type=${$("fType").value}`;
  const list = await api(url);
  if (!list.length) { $("alertTable").innerHTML = "<p class='hint'>Aucune alerte.</p>"; return; }
  $("alertTable").innerHTML = `<table><tr><th>Heure</th><th>Variable</th><th>Type</th><th>Sévérité</th>
    <th class="num">Mesure</th><th class="num">Prévue</th><th class="num">Écart</th><th>Détail</th><th></th></tr>`
    + list.map((a) => `<tr><td>${a.horodatage.replace("T", " ").slice(0, 16)}</td><td>${a.variable}</td><td>${a.type}</td>
      <td><span class="sev ${a.severite}">${a.severite}</span></td><td class="num">${fmt(a.valeurMesuree)}</td>
      <td class="num">${fmt(a.valeurPrevue)}</td><td class="num">${fmt(a.ecart)}</td><td>${a.message}</td>
      <td>${a.statut === "OUVERTE" ? `<button class="secondary" onclick="ack(${a.id})">Acquitter</button>` : "✓"}</td></tr>`).join("")
    + "</table>";
}
async function ack(id) { await api(`/api/alerts/${id}/ack`, { method: "PUT" }); loadAlerts(); }
window.ack = ack;
$("alertRefresh").addEventListener("click", () => loadAlerts().catch((e) => alert(e.message)));
$("fStatut").addEventListener("change", () => loadAlerts());
$("fType").addEventListener("change", () => loadAlerts());

// ---------------------------------------------------------------- règles
async function loadRules() {
  const rules = await api("/api/rules");
  // édition (activation / désactivation, PUT /api/rules/{id}) réservée à ADMIN
  $("rulesTable").innerHTML = `<table><tr><th>Variable</th><th>Type</th><th class="num">Horizon</th><th class="num">Seuil min</th>
    <th class="num">Seuil max</th><th class="num">Durée</th><th>Description</th><th>Active</th><th class="admin-only"></th></tr>`
    + rules.map((r) => `<tr><td>${r.variable}</td><td>${r.type}</td><td class="num">${r.horizonH ?? "—"}</td>
      <td class="num">${fmt(r.seuilMin, 3)}</td><td class="num">${fmt(r.seuilMax, 3)}</td><td class="num">${r.dureeH ?? "—"}</td>
      <td>${r.description}</td><td>${r.active ? "oui" : "non"}</td>
      <td class="admin-only"><button class="secondary rule-edit" onclick="basculerRegle(${r.id}, ${!r.active})">${r.active ? "Désactiver" : "Activer"}</button></td></tr>`).join("")
    + "</table>";
}
async function basculerRegle(id, active) {
  try {
    await api(`/api/rules/${id}`, { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ active }) });
    loadRules();
  } catch (e) { alert(e.message); }
}
window.basculerRegle = basculerRegle;
$("reloadRules").addEventListener("click", async () => { await api("/api/rules/reload", { method: "POST" }); loadRules(); });

// ---------------------------------------------------------------- démarrage (après connexion)
keycloak.init({ onLoad: "login-required", pkceMethod: "S256", checkLoginIframe: false })
  .then((connecte) => {
    if (!connecte) return keycloak.login();
    afficherUtilisateur();
    status(); setInterval(status, 15000);
    refreshBadge();
    loadSeries().catch(() => { /* aucune mesure encore importée */ });
  })
  .catch((e) => { document.body.innerHTML = `<p class="result error" style="padding:28px">Keycloak injoignable : ${e?.error || e}</p>`; });
