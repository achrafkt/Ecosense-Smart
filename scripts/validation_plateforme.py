"""EcoSense Smart - validation de bout en bout de la plateforme (remarques du professeur, partie 3).

Prérequis : `docker compose up -d --build` lancé, base vide (sinon `docker compose down -v` avant).
Usage    : python scripts/validation_plateforme.py            (bibliothèque standard uniquement)

Depuis le sprint 3.1, tous les appels passent par la passerelle api-gateway (http://localhost:8080) :
les services métier et ai-inference ne publient plus de port vers l'hôte.

Étapes :
  1. santé de la passerelle et des 4 services (annuaire Eureka, GET /api/platform/status) ;
  2. import de data/jena_test_avec_anomalies.csv (observation-service) ;
  3. prévisions GRU en lot sur toute la période + réévaluation des alertes (prediction-service) ;
  4. détection des anomalies injectées (environment-alert-service) : pics, capteur figé, rejets ;
  5. latence REST de bout en bout de POST /api/predictions : médiane et 95e percentile (après échauffement) ;
  6. écrit docs/resultats_v2/validation_plateforme_passerelle.json
     (référence avant passerelle : docs/resultats_v2/validation_plateforme.json)
"""
import csv
import json
import statistics
import time
import urllib.error
import urllib.request
import uuid
from datetime import datetime, timedelta
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
GATEWAY = "http://localhost:8080"
OBS = PRED = ALERT = GATEWAY            # routes /api/data, /api/observations, /api/predictions, /api/alerts
CSV_DEMO = ROOT / "data" / "jena_test_avec_anomalies.csv"
OUT = ROOT / "docs" / "resultats_v2" / "validation_plateforme_passerelle.json"
CAPTEUR = "JENA-01"
N_LATENCE, N_WARMUP = 50, 5


def call(method, url, body=None, headers=None, timeout=900):
    data = json.dumps(body).encode() if isinstance(body, (dict, list)) else body
    h = {"Content-Type": "application/json"} if isinstance(body, (dict, list)) else (headers or {})
    req = urllib.request.Request(url, data=data, method=method, headers=h)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            txt = r.read().decode()
            return r.status, (json.loads(txt) if txt else None)
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode()


def multipart(path):
    boundary = uuid.uuid4().hex
    head = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"{path.name}\"\r\n"
            f"Content-Type: text/csv\r\n\r\n").encode()
    return head + path.read_bytes() + f"\r\n--{boundary}--\r\n".encode(), {"Content-Type": f"multipart/form-data; boundary={boundary}"}


def step(t):
    print(f"\n=== {t}")


def main():
    res = {"date": datetime.now().isoformat(timespec="seconds"), "via": GATEWAY + " (api-gateway)"}

    step("1. Santé de la passerelle et des services")
    sante = {}
    code, b = call("GET", GATEWAY + "/actuator/health")
    sante["api-gateway"] = (b or {}).get("status") if code == 200 else f"HTTP {code}"
    code, etat = call("GET", GATEWAY + "/api/platform/status")
    etat = etat if code == 200 and isinstance(etat, dict) else {}
    for name, service in [("observation", "observation-service"), ("prediction", "prediction-service"),
                          ("alertes", "environment-alert-service"), ("ai-inference", "ai-inference")]:
        sante[name] = etat.get(service, f"HTTP {code}")
    for name, v in sante.items():
        print(f"{name:14s} {v}")
    res["sante"] = sante
    if any(v != "UP" for v in sante.values()):
        raise SystemExit("Tous les services doivent être UP.")

    step("2. Import des mesures de démonstration")
    labels = {}
    with open(CSV_DEMO, newline="", encoding="utf-8") as f:
        rows = list(csv.DictReader(f))
    for r in rows:
        if r["anomalie"]:
            labels[r["timestamp"][:16].replace(" ", "T")] = r["anomalie"]   # CSV « AAAA-MM-JJ HH:MM », API « …THH:MM »
    body, h = multipart(CSV_DEMO)
    t0 = time.perf_counter()
    code, rep = call("POST", f"{OBS}/api/data/import?capteurCode={CAPTEUR}", body, h)
    res["import"] = dict(http=code, duree_s=round(time.perf_counter() - t0, 1), bilan=rep)
    print(code, {k: rep[k] for k in ["nbLignes", "nbImportees", "nbIncompletes", "nbRejetees", "nbDoublons"]})
    time.sleep(10)                                   # notification asynchrone du service d'alerte

    step("3. Prévisions GRU en lot + réévaluation des alertes")
    first = datetime.fromisoformat(rows[0]["timestamp"])
    last = datetime.fromisoformat(rows[-1]["timestamp"])
    debut, fin = first + timedelta(hours=71), last - timedelta(hours=1)
    t0 = time.perf_counter()
    code, lot = call("POST", f"{PRED}/api/predictions/batch?capteurCode={CAPTEUR}&modele=GRU"
                             f"&debut={debut:%Y-%m-%dT%H:%M:%S}&fin={fin:%Y-%m-%dT%H:%M:%S}&reevaluer=true")
    res["lot"] = dict(http=code, duree_s=round(time.perf_counter() - t0, 1), resultat=lot)
    print(code, lot if code != 200 else {k: lot[k] for k in ["previsions", "ignorees", "latenceTotaleMs", "reevaluationAlertes"]})

    step("4. Détection des anomalies injectées")
    code, alertes = call("GET", f"{ALERT}/api/alerts?capteurCode={CAPTEUR}&limite=5000")
    par_heure = {}
    for a in alertes:
        par_heure.setdefault(a["horodatage"][:16], []).append(a)
    pics_t = [t for t, l in labels.items() if l.startswith("pic T")]
    pics_rh = [t for t, l in labels.items() if l.startswith("pic humidité")]
    figes = sorted(t for t, l in labels.items() if l.startswith("pression figée"))
    episodes = []
    for t in figes:
        dt = datetime.fromisoformat(t)
        if not episodes or dt - episodes[-1][-1] > timedelta(hours=1):
            episodes.append([dt])
        else:
            episodes[-1].append(dt)

    def detecte(t, variable, types):
        return any(a["variable"] == variable and a["type"] in types for a in par_heure.get(t, []))

    det_t = sum(detecte(t, "TEMPERATURE", {"ECART_PREVISION", "DEPASSEMENT_SEUIL"}) for t in pics_t)
    det_rh = sum(detecte(t, "HUMIDITE", {"ECART_PREVISION"}) for t in pics_rh)
    det_fig, delais = 0, []
    for ep in episodes:
        hits = [k for k, dt in enumerate(ep) if detecte(f"{dt:%Y-%m-%dT%H:%M}", "PRESSION", {"CAPTEUR_FIGE"})]
        if hits:
            det_fig += 1
            delais.append(hits[0])
    marquees = set(labels)
    hors_labels = [a for a in alertes if a["horodatage"][:16] not in marquees]
    types = {}
    for a in alertes:
        types[a["type"]] = types.get(a["type"], 0) + 1
    res["detection"] = dict(
        pics_temperature=f"{det_t}/{len(pics_t)}", pics_humidite=f"{det_rh}/{len(pics_rh)}",
        pression_figee=f"{det_fig}/{len(episodes)}", delai_capteur_fige_h=delais,
        rejet_kelvin=rep["nbRejetees"] >= 1, alertes_total=len(alertes), alertes_par_type=types,
        alertes_hors_anomalies_injectees=len(hors_labels),
        heures_evaluees=rep["nbImportees"],
        taux_alertes_hors_injection_pour_1000h=round(1000 * len(hors_labels) / max(rep["nbImportees"], 1), 2))
    print(json.dumps(res["detection"], indent=1, ensure_ascii=False))

    step("5. Latence REST de bout en bout (POST /api/predictions)")
    lat, lat_modele = [], []
    for k in range(N_WARMUP + N_LATENCE):
        f = fin - timedelta(hours=24 * k)
        t0 = time.perf_counter()
        code, p = call("POST", f"{PRED}/api/predictions", {"capteurCode": CAPTEUR, "modele": "GRU",
                                                          "fin": f"{f:%Y-%m-%dT%H:%M:%S}"})
        dt = (time.perf_counter() - t0) * 1000
        if code == 201 and k >= N_WARMUP:
            lat.append(dt)
            lat_modele.append(p["latenceModeleMs"])
    q = lambda xs, p: sorted(xs)[min(len(xs) - 1, int(round(p * (len(xs) - 1))))]
    res["latence_ms"] = dict(appels=len(lat), materiel="CPU (conteneur ai-inference, tensorflow-cpu)",
                             client_mediane=round(statistics.median(lat), 1), client_p95=round(q(lat, 0.95), 1),
                             modele_mediane=round(statistics.median(lat_modele), 2),
                             modele_p95=round(q(lat_modele, 0.95), 2))
    print(res["latence_ms"])

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(res, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"\nRésultats écrits dans {OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
