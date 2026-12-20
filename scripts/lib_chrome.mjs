// EcoSense Smart - utilitaires Chrome headless (protocole DevTools, sans dépendance npm), partagés par
// test_tableau_de_bord.mjs et captures_plateforme.mjs. Chrome est lancé en français (fr-FR) : dates et libellés
// du navigateur au format français.
import { spawn } from "node:child_process";
import { existsSync, mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

export const RACINE = resolve(dirname(fileURLToPath(import.meta.url)), "..");
export const attendre = (ms) => new Promise((r) => setTimeout(r, ms));
export const LANGUE = "fr-FR";

/** Variables du .env (les variables déjà définies dans l'environnement l'emportent). */
export function env() {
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

export function cheminChrome() {
  const c = [process.env.CHROME, "C:/Program Files/Google/Chrome/Application/chrome.exe",
    "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe", "/usr/bin/google-chrome", "/usr/bin/chromium",
    "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"].filter(Boolean);
  const p = c.find((x) => existsSync(x));
  if (!p) throw new Error("Chrome introuvable (variable CHROME)");
  return p;
}

export class Cdp {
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

/** Lance Chrome headless en fr-FR ; renvoie { cdp, arreter }. */
export async function lancerChrome(port = 9333) {
  const profil = mkdtempSync(join(tmpdir(), "ecosense-chrome-"));
  const proc = spawn(cheminChrome(), ["--headless=new", `--remote-debugging-port=${port}`, `--user-data-dir=${profil}`,
    `--lang=${LANGUE}`, `--accept-lang=${LANGUE},fr`, "--force-device-scale-factor=1", "--hide-scrollbars",
    "--no-first-run", "--no-default-browser-check", "--disable-extensions", "about:blank"], { stdio: "ignore" });
  let ws;
  for (let i = 0; i < 50 && !ws; i++) {
    try { ws = (await (await fetch(`http://127.0.0.1:${port}/json/version`)).json()).webSocketDebuggerUrl; }
    catch { await attendre(200); }
  }
  if (!ws) { proc.kill(); throw new Error("Chrome n'a pas démarré"); }
  const cdp = await Cdp.ouvrir(ws);
  return {
    cdp,
    async arreter() {
      try { cdp.ws.close(); } catch { /* déjà fermé */ }
      proc.kill();
      await attendre(500);
      try { rmSync(profil, { recursive: true, force: true }); } catch { /* profil verrouillé */ }
    },
  };
}

/** Nouvel onglet, journal des erreurs (exceptions JS, console.error, réponses HTTP >= 400), locale fr-FR. */
export async function session(cdp, journal, { largeur = 1440, hauteur = 1000 } = {}) {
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
  await s("Emulation.setLocaleOverride", { locale: LANGUE }).catch(() => {});
  await s("Emulation.setUserAgentOverride", { userAgent: (await s("Browser.getVersion").catch(() => ({}))).userAgent
    || "Mozilla/5.0", acceptLanguage: `${LANGUE},fr;q=0.9` }).catch(() => {});
  await s("Emulation.setDeviceMetricsOverride", { width: largeur, height: hauteur, deviceScaleFactor: 1, mobile: false });
  return { s, fermer: () => cdp.envoyer("Target.closeTarget", { targetId }) };
}

export async function evaluer(s, expr) {
  const r = await s("Runtime.evaluate", { expression: expr, awaitPromise: true, returnByValue: true });
  if (r.exceptionDetails) throw new Error(`${expr} : ${r.exceptionDetails.text}`);
  return r.result.value;
}

export async function attendreQue(s, expr, delai = 20000, quoi = expr) {
  const t0 = Date.now();
  while (Date.now() - t0 < delai) {
    try { if (await evaluer(s, expr)) return; } catch { /* navigation en cours */ }
    await attendre(200);
  }
  throw new Error(`délai dépassé : ${quoi}`);
}
