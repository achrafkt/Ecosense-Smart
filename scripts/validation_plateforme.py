"""EcoSense Smart - validation de bout en bout de la plateforme (remarques du professeur, partie 3).

Prérequis : `docker compose up -d --build` lancé, base vide (sinon `docker compose down -v` avant).
Usage    : python scripts/validation_plateforme.py            (bibliothèque standard uniquement)

Depuis le sprint 3.1, tous les appels passent par la passerelle api-gateway (http://localhost:8080) :
les services métier et ai-inference ne publient plus de port vers l'hôte. Depuis le sprint 3.2, les notifications
vers le service d'alerte passent par RabbitMQ : le script attend que les files soient vidées (API de management,
http://localhost:15672, utilisateur ecosense-admin) avant de compter les alertes. Depuis le sprint 3.3, chaque
appel à /api/** porte un jeton Keycloak obtenu par client credentials (client ecosense-validation, rôles ADMIN et
SERVICE), renouvelé avant expiration (jeton de 5 min) entre les appels des étapes longues ; secrets lus dans .env.

Étapes :
  1. santé de la passerelle, des 4 services, de rabbitmq et de keycloak (GET /api/platform/status, public) ;
  2. import de data/jena_test_avec_anomalies.csv, puis consommation des messages observation.validated ;
  3. prévisions GRU en lot (réponse sans attendre la réévaluation), puis consommation de prediction.batch.completed ;
  4. détection des anomalies injectées (environment-alert-service) : pics, capteur figé, rejets ;
  5. latence REST de bout en bout de POST /api/predictions : médiane et 95e percentile (après échauffement) ;
  6. RabbitMQ : idempotence (message rejoué), message invalide -> 3 tentatives puis DLQ, compteurs des files ;
  7. sécurité : 401 sans jeton ou jeton invalide, 403 selon le rôle (operateur, jeton SERVICE), 200 sinon ;
  8. observabilité (profil compose « obs » actif) : cibles Prometheus toutes UP, tableau de bord Grafana provisionné
     et alimenté, trace Zipkin complète passerelle -> prediction -> observation -> ai-inference ;
  9. test de panne : `docker compose stop ai-inference`, ouverture du disjoncteur, 503 immédiat, import et consultation
     toujours disponibles, redémarrage puis retour des prévisions en 201 ;
 10. écrit docs/resultats_v3/validation_plateforme_finale.json
     (références : resultats_v3/validation_plateforme_securite.json, validation_plateforme_rabbitmq.json,
     resultats_v2/validation_plateforme.json et validation_plateforme_passerelle.json)

Sprint 3.4 : latence de bout en bout sur 200 appels après 20 appels de chauffe (le moins de charge possible sur le poste).
Variables : ECOSENSE_SKIP_PANNE=1 ignore l'étape 9 ; COMPOSE_PROJECT_NAME (défaut ecosense-s3).
"""
import base64
import csv
import json
import math
import os
import statistics
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def charger_env(chemin=ROOT / ".env"):
    """Secrets de la plateforme (.env, ignoré par git) ; les variables déjà définies l'emportent."""
    if chemin.exists():
        for ligne in chemin.read_text(encoding="utf-8").splitlines():
            ligne = ligne.strip()
            if ligne and not ligne.startswith("#") and "=" in ligne:
                cle, val = ligne.split("=", 1)
                os.environ.setdefault(cle.strip(), val.strip())


charger_env()
GATEWAY = "http://localhost:8080"
OBS = PRED = ALERT = GATEWAY            # routes /api/data, /api/observations, /api/predictions, /api/alerts
CSV_DEMO = ROOT / "data" / "jena_test_avec_anomalies.csv"
OUT = ROOT / "docs" / "resultats_v3" / "validation_plateforme_finale.json"
RABBIT_API = "http://localhost:15672/api"
RABBIT_AUTH = "Basic " + base64.b64encode(
    (os.getenv("RABBITMQ_ADMIN_USER", "ecosense-admin") + ":" + os.environ["RABBITMQ_ADMIN_PASSWORD"]).encode()).decode()
Q_OBS, Q_PRED, Q_NOTIF = "alert.observations.q", "alert.predictions.q", "notification.q"
CAPTEUR = "JENA-01"
N_LATENCE, N_WARMUP = 200, 20
PROJET = os.getenv("COMPOSE_PROJECT_NAME", "ecosense-s3")
PROMETHEUS, GRAFANA, ZIPKIN = "http://localhost:9090", "http://localhost:3001", "http://localhost:9411"
KEYCLOAK_TOKEN = "http://localhost:8180/realms/ecosense/protocol/openid-connect/token"


class JetonClient:
    """Jeton client credentials, redemandé quand il expire dans moins de MARGE_S secondes."""
    MARGE_S = 60

    def __init__(self, client_id, secret):
        self.client_id, self.secret = client_id, secret
        self.jeton, self.expire, self.duree_s = None, 0.0, None
        self.demandes, self.renouvellements = 0, []

    def valeur(self):
        if self.jeton is None or time.time() > self.expire - self.MARGE_S:
            self._demander()
        return self.jeton

    def _demander(self):
        corps = urllib.parse.urlencode({"grant_type": "client_credentials", "client_id": self.client_id,
                                        "client_secret": self.secret}).encode()
        with urllib.request.urlopen(KEYCLOAK_TOKEN, corps, timeout=15) as r:
            rep = json.load(r)
        if self.jeton is not None:
            self.renouvellements.append(datetime.now().isoformat(timespec="seconds"))
        self.jeton, self.duree_s = rep["access_token"], rep["expires_in"]
        self.expire = time.time() + rep["expires_in"]
        self.demandes += 1


JETON = JetonClient("ecosense-validation", os.environ["ECOSENSE_VALIDATION_CLIENT_SECRET"])


def call(method, url, body=None, headers=None, timeout=900, jeton="validation"):
    """jeton : "validation" (client ecosense-validation, par défaut), une chaîne (jeton donné) ou None (sans jeton)."""
    data = json.dumps(body).encode() if isinstance(body, (dict, list)) else body
    h = {"Content-Type": "application/json"} if isinstance(body, (dict, list)) else dict(headers or {})
    if jeton is not None:
        h["Authorization"] = "Bearer " + (JETON.valeur() if jeton == "validation" else jeton)
    req = urllib.request.Request(url, data=data, method=method, headers=h)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            txt = r.read().decode()
            return r.status, (json.loads(txt) if txt else None)
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode()


def rabbit(method, chemin, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(RABBIT_API + chemin, data=data, method=method,
                                 headers={"Authorization": RABBIT_AUTH, "Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=30) as r:
        txt = r.read().decode()
        return json.loads(txt) if txt else None


def file(nom):
    """État d'une file : messages prêts, non acquittés, compteurs cumulés (publiés, acquittés, remis)."""
    q = rabbit("GET", "/queues/%2F/" + nom)
    st = q.get("message_stats", {})
    return dict(prets=q.get("messages_ready", 0), non_acquittes=q.get("messages_unacknowledged", 0),
                consommateurs=q.get("consumers", 0), publies=st.get("publish", 0), acquittes=st.get("ack", 0),
                remis=st.get("redeliver", 0))


def attendre_file(nom, acquittes_min, delai_s=600):
    """Attend que la file ait acquitté au moins `acquittes_min` messages et soit vide ; renvoie la durée."""
    t0 = time.perf_counter()
    while True:
        f = file(nom)
        if f["acquittes"] >= acquittes_min and f["prets"] == 0 and f["non_acquittes"] == 0:
            return round(time.perf_counter() - t0, 1), f
        if time.perf_counter() - t0 > delai_s:
            raise SystemExit(f"{nom} non vidée en {delai_s} s : {f}")
        time.sleep(0.5)


def publier(routing_key, enveloppe):
    r = rabbit("POST", "/exchanges/%2F/ecosense.events/publish", {
        "properties": {"content_type": "application/json", "delivery_mode": 2, "message_id": str(uuid.uuid4())},
        "routing_key": routing_key, "payload": json.dumps(enveloppe), "payload_encoding": "string"})
    assert r.get("routed"), f"message {routing_key} non routé"


def enveloppe(type_, payload, trace):
    return {"eventId": str(uuid.uuid4()), "type": type_, "version": 1,
            "occurredAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"), "source": "validation-plateforme",
            "traceId": trace, "payload": payload}


def nb_alertes():
    code, l = call("GET", f"{ALERT}/api/alerts?capteurCode={CAPTEUR}&limite=5000")
    return len(l)


def multipart(path):
    boundary = uuid.uuid4().hex
    head = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"{path.name}\"\r\n"
            f"Content-Type: text/csv\r\n\r\n").encode()
    return head + path.read_bytes() + f"\r\n--{boundary}--\r\n".encode(), {"Content-Type": f"multipart/form-data; boundary={boundary}"}


def http_json(url, headers=None, timeout=20):
    req = urllib.request.Request(url, headers=headers or {})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read().decode())


def docker(*args, timeout=300):
    """Commande docker dans le dossier du projet ; renvoie (code, sortie)."""
    r = subprocess.run(["docker", *args], cwd=ROOT, capture_output=True, text=True, timeout=timeout)
    return r.returncode, (r.stdout + r.stderr).strip()


def etat_plateforme():
    code, etat = call("GET", GATEWAY + "/api/platform/status", jeton=None)
    return etat if code == 200 and isinstance(etat, dict) else {}


def etat_disjoncteur():
    """/actuator/circuitbreakers de prediction-service (réseau interne : docker exec + curl)."""
    code, sortie = docker("compose", "-p", PROJET, "exec", "-T", "prediction-service", "curl", "-fsS",
                          "http://localhost:8082/actuator/circuitbreakers")
    try:
        return json.loads(sortie)["circuitBreakers"]["aiInference"]["state"] if code == 0 else f"indisponible ({sortie[:80]})"
    except (ValueError, KeyError):
        return f"indisponible ({sortie[:80]})"


def step(t):
    print(f"\n=== {t}")


def main():
    res = {"date": datetime.now().isoformat(timespec="seconds"), "via": GATEWAY + " (api-gateway)"}

    step("1. Santé de la passerelle, des services et de rabbitmq")
    sante = {}
    # actuator de la passerelle : port de management 8090, non publié (réseau interne) -> docker exec ; le port 8080 public
    # ne l'expose plus
    code, sortie = docker("compose", "-p", PROJET, "exec", "-T", "api-gateway", "curl", "-fsS", "http://localhost:8090/actuator/health")
    try:
        sante["api-gateway"] = json.loads(sortie).get("status") if code == 0 else f"indisponible ({sortie[:60]})"
    except ValueError:
        sante["api-gateway"] = f"indisponible ({sortie[:60]})"
    code, _ = call("GET", GATEWAY + "/actuator/prometheus", jeton=None)
    res["metriques_non_publiees"] = dict(port_public_8080_actuator_prometheus_http=code)
    code, etat = call("GET", GATEWAY + "/api/platform/status", jeton=None)     # route publique
    etat = etat if code == 200 and isinstance(etat, dict) else {}
    for name, service in [("observation", "observation-service"), ("prediction", "prediction-service"),
                          ("alertes", "environment-alert-service"), ("ai-inference", "ai-inference"),
                          ("rabbitmq", "rabbitmq"), ("keycloak", "keycloak")]:
        sante[name] = etat.get(service, f"HTTP {code}")
    for name in ("prometheus", "grafana", "zipkin"):          # profil compose « obs » : présents seulement s'il est actif
        if name in etat:
            sante[name] = etat[name]
    for name, v in sante.items():
        print(f"{name:14s} {v}")
    res["sante"] = sante
    res["platform_status_debut"] = etat
    base_obs, base_pred = file(Q_OBS)["acquittes"], file(Q_PRED)["acquittes"]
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
    print(code, {k: rep[k] for k in ["nbLignes", "nbImportees", "nbIncompletes", "nbRejetees", "nbDoublons"]},
          f"en {res['import']['duree_s']} s")
    valides = rep["nbImportees"] - rep["nbIncompletes"]
    attendus = math.ceil(valides / 500)              # observation.validated : 500 mesures au plus par message
    duree, f = attendre_file(Q_OBS, base_obs + attendus)
    res["import"]["rabbitmq"] = dict(mesures_valides_publiees=valides, messages_observation_validated=attendus,
                                     consommes=f["acquittes"] - base_obs, remis=f["remis"],
                                     duree_consommation_s=duree, alertes_apres_import=nb_alertes())
    print(f"{Q_OBS} : {attendus} messages consommés en {duree} s après la réponse ; "
          f"{res['import']['rabbitmq']['alertes_apres_import']} alertes")

    step("3. Prévisions GRU en lot + réévaluation des alertes")
    first = datetime.fromisoformat(rows[0]["timestamp"])
    last = datetime.fromisoformat(rows[-1]["timestamp"])
    debut, fin = first + timedelta(hours=71), last - timedelta(hours=1)
    t0 = time.perf_counter()
    code, lot = call("POST", f"{PRED}/api/predictions/batch?capteurCode={CAPTEUR}&modele=GRU"
                             f"&debut={debut:%Y-%m-%dT%H:%M:%S}&fin={fin:%Y-%m-%dT%H:%M:%S}&reevaluer=true")
    res["lot"] = dict(http=code, duree_s=round(time.perf_counter() - t0, 1), resultat=lot)
    print(code, lot if code != 200 else {k: lot[k] for k in ["previsions", "ignorees", "latenceTotaleMs", "reevaluationAlertes"]},
          f"réponse en {res['lot']['duree_s']} s")
    alertes_avant = nb_alertes()
    duree, f = attendre_file(Q_PRED, base_pred + 1)
    res["lot"]["rabbitmq"] = dict(alertes_a_la_reponse=alertes_avant, duree_reevaluation_asynchrone_s=duree,
                                  alertes_apres_reevaluation=nb_alertes())
    print(f"{Q_PRED} : réévaluation asynchrone terminée {duree} s après la réponse ; alertes : "
          f"{alertes_avant} à la réponse -> {res['lot']['rabbitmq']['alertes_apres_reevaluation']}")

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
    lat, lat_modele, ecartes, reussis = [], [], {}, 0
    k = 0
    while len(lat) < N_LATENCE:            # fenêtres de 72 h incomplètes (heures manquantes) : 422, écartées, non comptées
        f = fin - timedelta(hours=24 * k)
        k += 1
        t0 = time.perf_counter()
        code, p = call("POST", f"{PRED}/api/predictions", {"capteurCode": CAPTEUR, "modele": "GRU",
                                                          "fin": f"{f:%Y-%m-%dT%H:%M:%S}"})
        dt = (time.perf_counter() - t0) * 1000
        if code != 201:
            ecartes[code] = ecartes.get(code, 0) + 1
            if k > 4 * (N_WARMUP + N_LATENCE):
                raise SystemExit(f"trop d'échecs dans la mesure de latence : {ecartes}")
            continue
        reussis += 1
        if reussis > N_WARMUP:               # les N_WARMUP premiers appels réussis servent de chauffe
            lat.append(dt)
            lat_modele.append(p["latenceModeleMs"])
    q = lambda xs, p: sorted(xs)[min(len(xs) - 1, int(round(p * (len(xs) - 1))))]
    res["latence_ms"] = dict(appels=len(lat), appels_de_chauffe=N_WARMUP, appels_ecartes_hors_201=ecartes,
                             materiel="CPU (conteneur ai-inference, tensorflow-cpu)",
                             client_mediane=round(statistics.median(lat), 1), client_p95=round(q(lat, 0.95), 1),
                             modele_mediane=round(statistics.median(lat_modele), 2),
                             modele_p95=round(q(lat_modele, 0.95), 2))
    print(res["latence_ms"])

    step("6. RabbitMQ : idempotence, message invalide -> DLQ, compteurs")
    # rejeu : les 48 premières heures marquées « pics » ou « pression figée » sont republiées telles quelles
    t_pic = min(t for t, l in labels.items() if l.startswith("pression figée"))
    d = datetime.fromisoformat(t_pic)
    code, serie = call("GET", f"{OBS}/api/observations?capteurCode={CAPTEUR}&debut={d - timedelta(hours=24):%Y-%m-%dT%H:%M:%S}"
                              f"&fin={d + timedelta(hours=24):%Y-%m-%dT%H:%M:%S}")
    avant, base = nb_alertes(), file(Q_OBS)["acquittes"]
    corps = enveloppe("observation.validated", {"capteurCode": CAPTEUR, "importId": 0,
                                                "observations": [o for o in serie if o["valide"]]}, "rejeu-validation")
    publier("observation.validated", corps)
    publier("observation.validated", corps)                      # deux fois le même message
    attendre_file(Q_OBS, base + 2)
    rejeu = dict(mesures_rejouees=len(serie), messages=2, alertes_avant=avant, alertes_apres=nb_alertes())
    print("rejeu :", rejeu)

    # un message arrivé par dead-lettering n'incrémente pas le compteur « publish » de la DLQ : on suit messages_ready
    dlq0 = file(Q_OBS + ".dlq")["prets"]
    t0 = time.perf_counter()
    publier("observation.validated", {"payload": "message invalide (validation)"})
    while file(Q_OBS + ".dlq")["prets"] <= dlq0:
        if time.perf_counter() - t0 > 60:
            raise SystemExit("message invalide absent de la DLQ")
        time.sleep(0.2)
    delai = round(time.perf_counter() - t0, 1)
    msgs = rabbit("POST", "/queues/%2F/" + Q_OBS + ".dlq/get",
                  {"count": 100, "ackmode": "ack_requeue_true", "encoding": "auto"})   # lecture sans retrait
    mort = next(m for m in msgs if "message invalide (validation)" in m["payload"])
    deces = (mort["properties"].get("headers") or {}).get("x-death", [{}])[0]
    dlq = dict(delai_avant_dlq_s=delai, messages_en_dlq=file(Q_OBS + ".dlq")["prets"],
               x_death=dict(raison=deces.get("reason"), file=deces.get("queue"), echange=deces.get("exchange")))
    print("message invalide :", dlq)

    step("7. Sécurité : jetons et rôles (passerelle)")
    res["securite"] = securite()
    print(json.dumps(res["securite"], indent=1, ensure_ascii=False))

    ech = rabbit("GET", "/exchanges/%2F/ecosense.events").get("message_stats", {})
    files = {q: file(q) for q in [Q_OBS, Q_PRED, Q_NOTIF, Q_OBS + ".dlq", Q_PRED + ".dlq"]}
    res["rabbitmq"] = dict(idempotence=rejeu, message_invalide=dlq,
                           ecosense_events=dict(publies=ech.get("publish_in", 0), routes=ech.get("publish_out", 0)),
                           files=files,
                           notification_q_alert_events=files[Q_NOTIF]["prets"],
                           alertes_total=nb_alertes())
    print(json.dumps(res["rabbitmq"], indent=1, ensure_ascii=False))

    res["jeton_validation"] = dict(client="ecosense-validation", duree_de_vie_s=JETON.duree_s,
                                   demandes=JETON.demandes, renouvellements=JETON.renouvellements,
                                   marge_renouvellement_s=JetonClient.MARGE_S)
    print("jeton ecosense-validation :", res["jeton_validation"])

    res["jeton_validation"]["audience"] = claims_jeton(JETON.valeur()).get("aud")
    code, capteurs = call("GET", f"{OBS}/api/capteurs")
    codes = sorted(c["code"] for c in capteurs) if code == 200 else []
    res["capteurs"] = dict(codes=codes, test_secu_absent="TEST-SECU" not in codes)     # base de validation propre
    print("capteurs :", res["capteurs"])

    step("8. Observabilité : Prometheus, Grafana, Zipkin")
    res["observabilite"] = observabilite(etat_plateforme())
    print(json.dumps(res["observabilite"], indent=1, ensure_ascii=False)[:3500])

    if os.getenv("ECOSENSE_SKIP_PANNE") != "1":
        step("9. Test de panne : arrêt d'ai-inference")
        res["panne"] = panne(fin)
        print(json.dumps(res["panne"], indent=1, ensure_ascii=False))
    res["platform_status_fin"] = etat_plateforme()

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(res, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"\nRésultats écrits dans {OUT.relative_to(ROOT)}")


def claims_jeton(jeton):
    p = jeton.split(".")[1]
    return json.loads(base64.urlsafe_b64decode(p + "=" * (-len(p) % 4)))


def observabilite(etat):
    """Cibles Prometheus, tableau de bord Grafana (6 panneaux alimentés), trace Zipkin complète."""
    if "prometheus" not in etat:
        return dict(actif=False, note="profil obs inactif : étape non vérifiée")
    time.sleep(15)                      # au moins un scrape (10 s) après les dernières requêtes
    out = dict(actif=True)

    cibles = http_json(PROMETHEUS + "/api/v1/targets")["data"]["activeTargets"]
    liste = [dict(job=t["labels"]["job"], instance=t["labels"]["instance"], etat=t["health"])
             for t in sorted(cibles, key=lambda t: (t["labels"]["job"], t["labels"]["instance"]))]
    out["prometheus"] = dict(cibles=liste, nb_cibles=len(liste), toutes_up=bool(liste) and all(c["etat"] == "up" for c in liste))

    def requete(expr):
        r = http_json(PROMETHEUS + "/api/v1/query?" + urllib.parse.urlencode({"query": expr}))["data"]["result"]
        return [(m["metric"], float(m["value"][1])) for m in r]

    out["metriques"] = dict(
        alertes_creees=sum(v for _, v in requete("sum(ecosense_alerts_total)")),
        alertes_par_type={m["type"]: v for m, v in requete("sum by (type) (ecosense_alerts_total)")},
        previsions_archivees={f'{m["modele"]}/{m["source"]}': v
                              for m, v in requete("sum by (modele, source) (ecosense_predictions_archived_total)")},
        observations_importees={m["statut"]: v for m, v in requete("sum by (statut) (ecosense_observations_imported_total)")},
        latence_modele_p95_ms={f'{m["route"]}': round(v * 1000, 2) for m, v in requete(
            "histogram_quantile(0.95, sum by (le, route) (increase(ecosense_model_latency_seconds_bucket[1h])))")
            if v == v},                  # NaN écarté (route sans observation)
        disjoncteurs={f'{m["name"]}': m["state"] for m, v in requete(
            'resilience4j_circuitbreaker_state{state=~"closed|open|half_open"} == 1')},
        files_rabbitmq={m["queue"]: v for m, v in requete("sum by (queue) (rabbitmq_detailed_queue_messages_ready)")})

    auth = "Basic " + base64.b64encode(
        f'{os.environ["GRAFANA_ADMIN_USER"]}:{os.environ["GRAFANA_ADMIN_PASSWORD"]}'.encode()).decode()
    d = http_json(GRAFANA + "/api/dashboards/uid/ecosense-plateforme", {"Authorization": auth})["dashboard"]
    ds = http_json(GRAFANA + "/api/datasources/uid/prometheus/health", {"Authorization": auth})
    panneaux = {}
    for pan in d["panels"]:        # chaque requête de panneau est rejouée dans Prometheus (fenêtres 1 min élargies à 1 h)
        n = 0
        for t in pan["targets"]:
            n += len(requete(t["expr"].replace("[1m]", "[1h]")))
        panneaux[pan["title"]] = n
    out["grafana"] = dict(tableau_de_bord=d["title"], source_prometheus=ds.get("status"),
                          panneaux_series=panneaux, nb_panneaux=len(panneaux),
                          tous_alimentes=all(v > 0 for v in panneaux.values()))

    attendus = {"api-gateway", "prediction-service", "observation-service", "ai-inference"}
    traces = http_json(ZIPKIN + "/api/v2/traces?" + urllib.parse.urlencode(
        {"serviceName": "prediction-service", "limit": 300, "lookback": 3600000}))
    trouvee = None
    for t in traces:
        if attendus <= {sp.get("localEndpoint", {}).get("serviceName") for sp in t}:
            trouvee = t
            break
    z = dict(traces_examinees=len(traces), trace_complete=trouvee is not None)
    if trouvee:
        z["trace_id"] = trouvee[0]["traceId"]
        z["spans"] = [dict(service=sp["localEndpoint"]["serviceName"], nom=sp.get("name"),
                           duree_ms=round(sp.get("duration", 0) / 1000, 1))
                      for sp in sorted(trouvee, key=lambda sp: sp.get("timestamp", 0))]
    amqp = http_json(ZIPKIN + "/api/v2/traces?" + urllib.parse.urlencode(
        {"serviceName": "environment-alert-service", "limit": 300, "lookback": 3600000}))
    z["trace_amqp_observation_vers_alertes"] = any(
        {"observation-service", "environment-alert-service"} <= {sp.get("localEndpoint", {}).get("serviceName") for sp in t}
        for t in amqp)
    out["zipkin"] = z
    out["conforme"] = out["prometheus"]["toutes_up"] and out["grafana"]["tous_alimentes"] and z["trace_complete"]
    return out


def panne(fin):
    """docker compose stop ai-inference : disjoncteur ouvert, 503 immédiat, import et consultation disponibles, reprise."""
    corps = lambda: {"capteurCode": CAPTEUR, "modele": "GRU", "fin": f"{fin:%Y-%m-%dT%H:%M:%S}"}

    def prevoir():
        t = time.perf_counter()
        code, rep = call("POST", f"{PRED}/api/predictions", corps(), timeout=60)
        detail = ""
        if code != 201 and isinstance(rep, str):
            try:
                detail = json.loads(rep).get("detail", "")
            except ValueError:
                detail = rep[:80]
        return code, round((time.perf_counter() - t) * 1000, 1), detail

    out = {}
    code, ms, _ = prevoir()
    out["avant_panne"] = dict(http=code, ms=ms, disjoncteur=etat_disjoncteur())

    t0 = time.perf_counter()
    c, sortie = docker("compose", "-p", PROJET, "stop", "ai-inference", timeout=120)
    out["arret"] = dict(commande=f"docker compose -p {PROJET} stop ai-inference", code=c,
                        duree_s=round(time.perf_counter() - t0, 1))
    if c != 0:
        out["erreur"] = sortie
        out["conforme"] = False
        return out

    appels, ouverture = [], None
    for k in range(1, 61):                       # jusqu'à l'ouverture du disjoncteur (fenêtre de 20, 50 %, 10 appels minimum)
        code, ms, detail = prevoir()
        appels.append(dict(n=k, http=code, ms=ms, detail=detail[:110]))
        if code == 503 and "disjoncteur" in detail:
            ouverture = k
            break
        time.sleep(0.2)
    out["ouverture"] = dict(appel_du_503_disjoncteur=ouverture, appels_en_echec_avant=(ouverture - 1) if ouverture else None,
                            premiers_appels=appels[:3], dernier_appels=appels[-3:], disjoncteur=etat_disjoncteur())

    immediats = [prevoir() for _ in range(20)]
    ms = [m for _, m, _ in immediats]
    out["circuit_ouvert"] = dict(appels=len(immediats), codes=sorted({c for c, _, _ in immediats}),
                                 mediane_ms=round(statistics.median(ms), 1), max_ms=max(ms),
                                 tous_503_sous_1s=all(c == 503 and m < 1000 for c, m, _ in immediats),
                                 detail=immediats[-1][2])

    body, h = multipart(CSV_DEMO)
    t = time.perf_counter()
    code, rep = call("POST", f"{OBS}/api/data/import?capteurCode={CAPTEUR}", body, h)
    imp = dict(http=code, duree_s=round(time.perf_counter() - t, 1))
    if code == 201:
        imp.update({k: rep[k] for k in ["nbLignes", "nbImportees", "nbDoublons"]})
    lectures = {}
    for nom, chemin in [("alertes", "/api/alerts?limite=1"), ("observations", f"/api/observations?capteurCode={CAPTEUR}&heures=3"),
                        ("previsions_archivees", f"/api/predictions?capteurCode={CAPTEUR}&limite=1"),
                        ("stats_alertes", "/api/alerts/stats")]:
        lectures[nom] = call("GET", OBS + chemin)[0]
    out["pendant_la_panne"] = dict(import_csv=imp, consultations=lectures,
                                   disponibles=imp["http"] == 201 and all(v == 200 for v in lectures.values()))

    t0 = time.perf_counter()
    c, sortie = docker("compose", "-p", PROJET, "start", "ai-inference", timeout=120)
    sequence, premiere = [], None
    while time.perf_counter() - t0 < 240:
        code, ms, detail = prevoir()
        sequence.append(dict(t_s=round(time.perf_counter() - t0), http=code, ms=ms))
        if code == 201:
            premiere = round(time.perf_counter() - t0, 1)
            break
        time.sleep(2)
    out["reprise"] = dict(redemarrage_code=c, premiere_prevision_201_apres_s=premiere, resume_sequence=
                          [f'{e["t_s"]} s : {e["http"]}' for e in sequence[:: max(1, len(sequence) // 12)]] +
                          ([f'{sequence[-1]["t_s"]} s : {sequence[-1]["http"]}'] if sequence else []),
                          disjoncteur=etat_disjoncteur(), plateforme=etat_plateforme())
    apres = [prevoir()[0] for _ in range(5)]
    out["reprise"]["cinq_previsions_suivantes"] = apres
    out["reprise"]["disjoncteur_apres"] = etat_disjoncteur()
    out["conforme"] = bool(ouverture and out["circuit_ouvert"]["tous_503_sous_1s"] and out["pendant_la_panne"]["disponibles"]
                           and premiere is not None and apres == [201] * 5)
    return out


def securite():
    """Codes HTTP de la passerelle selon le jeton : sans, invalide, SERVICE seul, operateur (PKCE), ADMIN."""
    from jeton_utilisateur import jeton as jeton_utilisateur        # scripts/jeton_utilisateur.py (PKCE)
    service = JetonClient("ecosense-services", os.environ["ECOSENSE_SERVICES_CLIENT_SECRET"]).valeur()
    operateur = jeton_utilisateur("operateur", os.environ.get("ECOSENSE_OPERATEUR_PASSWORD", "operateur"))["access_token"]
    vide = (b"", {"Content-Type": "text/csv"})
    cas = [
        ("sans jeton", "GET", "/api/alerts", None, None, 401),
        ("jeton invalide", "GET", "/api/alerts", None, "abc.def.ghi", 401),
        ("jeton SERVICE (ecosense-services)", "GET", "/api/alerts", None, service, 403),
        ("operateur", "GET", "/api/alerts?limite=1", None, operateur, 200),
        ("operateur", "GET", "/api/alerts/stats", None, operateur, 200),
        ("operateur", "GET", "/api/rules", None, operateur, 200),
        ("operateur", "POST", f"/api/data/import?capteurCode={CAPTEUR}", vide, operateur, 403),
        ("operateur", "GET", "/api/data/imports", None, operateur, 403),
        ("operateur", "POST", "/api/predictions/batch?debut=2016-01-01T00:00:00&fin=2016-01-01T01:00:00", None, operateur, 403),
        ("operateur", "PUT", "/api/rules/1", {"active": True}, operateur, 403),
        ("operateur", "POST", "/api/rules/reload", None, operateur, 403),
        ("ADMIN (ecosense-validation)", "GET", "/api/data/imports", None, "validation", 200),
        ("ADMIN (ecosense-validation)", "POST", "/api/alerts/evaluate", [], "validation", 403),
        ("sans jeton", "GET", "/api/platform/status", None, None, 200),
    ]
    out, ok = [], True
    for qui, methode, chemin, corps, j, attendu in cas:
        if isinstance(corps, tuple):
            code, _ = call(methode, GATEWAY + chemin, corps[0], corps[1], jeton=j)
        else:
            code, _ = call(methode, GATEWAY + chemin, corps, jeton=j)
        ok &= code == attendu
        out.append(dict(jeton=qui, requete=f"{methode} {chemin.split('?')[0]}", attendu=attendu, obtenu=code))
    return dict(conforme=ok, cas=out)


if __name__ == "__main__":
    main()
