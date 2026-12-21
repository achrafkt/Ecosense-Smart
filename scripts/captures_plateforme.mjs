// EcoSense Smart - captures d'écran de la plateforme (Chrome headless en fr-FR, protocole DevTools, sans dépendance npm).
//
// Usage : node scripts/captures_plateforme.mjs [dossier-captures]      (défaut : docs/captures)
//   Prérequis : stack complète avec le profil « obs » (docker compose -p ecosense-s3 --profile obs up -d), validation
//   passée (tableau de bord Grafana et traces Zipkin alimentés). Les captures du tableau de bord sont produites par
//   scripts/test_tableau_de_bord.mjs.
//
// Captures : page de connexion Keycloak, Eureka, RabbitMQ (échanges, files), Grafana (tableau de bord EcoSense),
// une trace Zipkin passerelle -> prediction -> observation -> ai-inference, Swagger de prediction-service.
// Swagger : les services métier ne publient aucun port ; un conteneur socat éphémère (alpine/socat, arrêté en fin de
// script) relaie localhost:18082 vers prediction-service:8082 sur le réseau compose.
import { execFileSync } from "node:child_process";
import { mkdirSync, writeFileSync } from "node:fs";
import { join, resolve } from "node:path";
import { attendre, attendreQue, env, evaluer, lancerChrome, RACINE, session } from "./lib_chrome.mjs";

const DOSSIER = resolve(process.argv[2] || join(RACINE, "docs", "captures"));
mkdirSync(DOSSIER, { recursive: true });
const e = env();
const PROJET = e.COMPOSE_PROJECT_NAME || "ecosense-s3";
const journal = { exceptions: [], console: [], http: [] };

async function capturer(s, nom, { delai = 800 } = {}) {
  await attendre(delai);
  const { data } = await s("Page.captureScreenshot", { format: "png" });
  writeFileSync(join(DOSSIER, nom), Buffer.from(data, "base64"));
  console.log("capture :", nom);
}

async function aller(s, url, pret, quoi) {
  await s("Page.navigate", { url });
  await attendreQue(s, pret, 30000, quoi || url);
}

const remplir = (s, selecteur, valeur) => evaluer(s, `(() => { const i = document.querySelector(${JSON.stringify(selecteur)});
  const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set; set.call(i, ${JSON.stringify(valeur)});
  i.dispatchEvent(new Event('input', { bubbles: true })); i.dispatchEvent(new Event('change', { bubbles: true })); return true; })()`);

async function trouverTrace() {
  const attendus = ["api-gateway", "prediction-service", "observation-service", "ai-inference"];
  const url = "http://localhost:9411/api/v2/traces?serviceName=prediction-service&limit=300&lookback=3600000";
  const traces = await (await fetch(url)).json();
  // la plus récente des traces qui contiennent les quatre services (et le plus de spans)
  const ok = traces.filter((t) => attendus.every((a) => t.some((sp) => sp.localEndpoint?.serviceName === a)));
  if (!ok.length) throw new Error("aucune trace Zipkin complète gateway -> prediction -> observation -> ai-inference");
  ok.sort((a, b) => Math.max(...b.map((x) => x.timestamp)) - Math.max(...a.map((x) => x.timestamp)));
  return ok[0][0].traceId;
}

const socat = `ecosense-swagger-socat-${process.pid}`;
let chrome;
let code = 0;
try {
  chrome = await lancerChrome(9334);
  const { s, fermer } = await session(chrome.cdp, journal, { largeur: 1440, hauteur: 900 });

  // 1. Keycloak : page de connexion (en français)
  await aller(s, "http://localhost:3000/", "!!document.querySelector('#kc-form-login')", "page de connexion Keycloak");
  await capturer(s, "keycloak-connexion.png");

  // 2. Eureka : instances enregistrées
  await s("Emulation.setDeviceMetricsOverride", { width: 1440, height: 1000, deviceScaleFactor: 1, mobile: false });
  await aller(s, "http://localhost:8761/", "document.querySelectorAll('#instances tbody tr').length >= 4", "instances Eureka");
  await capturer(s, "eureka.png", { delai: 1500 });

  // 3. RabbitMQ : échanges et files (console de management, compte ecosense-admin)
  await s("Page.navigate", { url: "http://localhost:15672/#/" });
  // le formulaire de connexion est rendu après le chargement : on l'attend (absent si une session existe déjà)
  await attendreQue(s, "!!document.querySelector('input[name=username]')", 10000, "formulaire RabbitMQ").catch(() => {});
  if (await evaluer(s, "!!document.querySelector('input[name=username]')")) {
    await remplir(s, "input[name=username]", e.RABBITMQ_ADMIN_USER || "ecosense-admin");
    await remplir(s, "input[name=password]", e.RABBITMQ_ADMIN_PASSWORD);
    await evaluer(s, "(document.querySelector('form') || document.querySelector('input[type=submit]')).requestSubmit?.() ?? true");
    await evaluer(s, "(document.querySelector('input[type=submit]') || document.querySelector('button[type=submit]'))?.click(), true");
    await attendreQue(s, "!!document.querySelector('#main') && !document.querySelector('input[name=username]')", 20000, "connexion RabbitMQ");
  }
  await aller(s, "http://localhost:15672/#/exchanges", "[...document.querySelectorAll('table.list td')].some(td => td.textContent.includes('ecosense.events'))",
    "échange ecosense.events");
  await s("Emulation.setDeviceMetricsOverride", { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
  await capturer(s, "rabbitmq-echanges.png", { delai: 1500 });
  await aller(s, "http://localhost:15672/#/queues", "[...document.querySelectorAll('table.list td')].some(td => td.textContent.includes('alert.observations.q'))",
    "files alert.*.q");
  await capturer(s, "rabbitmq-files.png", { delai: 2500 });

  // 4. Grafana : tableau de bord EcoSense (provisionné), 6 panneaux
  await s("Emulation.setDeviceMetricsOverride", { width: 1600, height: 1250, deviceScaleFactor: 1, mobile: false });
  await aller(s, "http://localhost:3001/login", "!!document.querySelector('input[name=user]')", "connexion Grafana");
  await remplir(s, "input[name=user]", e.GRAFANA_ADMIN_USER);
  await remplir(s, "input[name=password]", e.GRAFANA_ADMIN_PASSWORD);
  await evaluer(s, "document.querySelector('button[type=submit]').click(), true");
  await attendreQue(s, "!location.pathname.startsWith('/login')", 20000, "connexion Grafana");
  await aller(s, "http://localhost:3001/d/ecosense-plateforme/ecosense-smart-plateforme?orgId=1&from=now-45m&to=now&refresh=10s",
    "document.querySelectorAll('[data-testid*=\"Panel header\"]').length >= 6", "6 panneaux Grafana");
  await attendre(6000);                                  // requêtes Prometheus terminées, courbes dessinées
  await capturer(s, "grafana-tableau-de-bord.png", { delai: 1500 });

  // 5. Zipkin : une trace complète gateway -> prediction -> observation -> ai-inference
  const traceId = await trouverTrace();
  await s("Emulation.setDeviceMetricsOverride", { width: 1440, height: 800, deviceScaleFactor: 1, mobile: false });
  await aller(s, `http://localhost:9411/zipkin/traces/${traceId}`, "document.body.innerText.includes('ai-inference')",
    "trace Zipkin " + traceId);
  await capturer(s, "zipkin-trace.png", { delai: 2500 });
  console.log("trace Zipkin :", traceId);

  // 6. Swagger de prediction-service (relais socat éphémère sur le réseau compose)
  execFileSync("docker", ["run", "-d", "--rm", "--name", socat, "--network", `${PROJET}_default`, "-p", "18082:8082",
    "alpine/socat", "tcp-listen:8082,fork,reuseaddr", "tcp-connect:prediction-service:8082"], { stdio: "ignore" });
  await attendre(1500);
  await s("Emulation.setDeviceMetricsOverride", { width: 1440, height: 1100, deviceScaleFactor: 1, mobile: false });
  await aller(s, "http://localhost:18082/swagger-ui/index.html", "document.querySelectorAll('.opblock').length >= 4",
    "Swagger UI de prediction-service");
  await capturer(s, "swagger-prediction-service.png", { delai: 1500 });

  await fermer();
  const erreurs = journal.exceptions.length;
  console.log(`exceptions JavaScript : ${erreurs} ; réponses HTTP en erreur (attendues : navigation, 401 de connexion) : ${journal.http.length}`);
} catch (err) {
  console.error("ÉCHEC :", err.message);
  code = 1;
} finally {
  try { execFileSync("docker", ["stop", socat], { stdio: "ignore" }); } catch { /* jamais démarré */ }
  if (chrome) await chrome.arreter();
}
process.exit(code);
