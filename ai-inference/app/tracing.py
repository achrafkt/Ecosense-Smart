"""Traçage distribué minimal pour ai-inference (sans dépendance) : reprend la trace W3C d'un appel et envoie un span à Zipkin.

Les services Spring (passerelle, prediction-service...) propagent l'en-tête `traceparent` (W3C Trace Context,
Micrometer Tracing + Brave). Pour chaque requête qui en porte un et que l'appelant échantillonne (drapeau 01), le
middleware crée un span SERVER enfant (même traceId, parentId = span de l'appelant, nouvel identifiant) et l'envoie au
format JSON v2 de Zipkin (POST ZIPKIN_ENDPOINT, ex. http://zipkin:9411/api/v2/spans) depuis un fil d'arrière-plan : une
panne de Zipkin n'a jamais d'effet sur une prévision. Les requêtes sans `traceparent` (healthcheck, métriques) ne sont
pas tracées. ZIPKIN_ENDPOINT absent : traçage désactivé (le traceId est tout de même journalisé).
"""
import json
import logging
import os
import queue
import re
import secrets
import threading
import time
import urllib.request

log = logging.getLogger("ai-inference.trace")

# 00-<traceId : 32 hex>-<spanId parent : 16 hex>-<drapeaux : 2 hex>
_TRACEPARENT = re.compile(r"^00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})$")
SERVICE = os.getenv("TRACING_SERVICE_NAME", "ai-inference")

_file: "queue.Queue[dict]" = queue.Queue(maxsize=1000)
_fil = None
_verrou = threading.Lock()


def endpoint() -> str:
    return os.getenv("ZIPKIN_ENDPOINT", "").strip()


def lire_traceparent(valeur):
    """(traceId, spanId parent, échantillonné) ou None si l'en-tête est absent ou invalide."""
    m = _TRACEPARENT.match((valeur or "").strip().lower())
    if not m or m.group(1) == "0" * 32 or m.group(2) == "0" * 16:
        return None
    return m.group(1), m.group(2), bool(int(m.group(3), 16) & 1)


def nouveau_span(trace_id, parent_id, methode, chemin, debut_us, duree_us, statut):
    return {"traceId": trace_id, "parentId": parent_id, "id": secrets.token_hex(8), "kind": "SERVER",
            "name": f"{methode.lower()} {chemin}", "timestamp": debut_us, "duration": max(1, duree_us),
            "localEndpoint": {"serviceName": SERVICE},
            "tags": {"http.method": methode, "http.path": chemin, "http.status_code": str(statut)}}


def _envoyer_en_boucle():
    while True:
        lot = [_file.get()]
        try:
            while len(lot) < 100:
                lot.append(_file.get(timeout=0.5))
        except queue.Empty:
            pass
        url = endpoint()
        if not url:
            continue
        try:
            req = urllib.request.Request(url, json.dumps(lot).encode(), {"Content-Type": "application/json"})
            urllib.request.urlopen(req, timeout=2).close()
        except Exception as e:  # noqa: BLE001 - Zipkin indisponible : spans perdus, journalisé en DEBUG seulement
            log.debug("envoi des spans à Zipkin impossible (%s) : %d perdus", e, len(lot))


def _demarrer():
    global _fil
    with _verrou:
        if _fil is None:
            _fil = threading.Thread(target=_envoyer_en_boucle, name="zipkin-reporter", daemon=True)
            _fil.start()


def enregistrer(span: dict):
    if not endpoint():
        return
    _demarrer()
    try:
        _file.put_nowait(span)
    except queue.Full:
        pass


async def middleware(request, call_next):
    """Middleware HTTP FastAPI (@app.middleware("http"))."""
    ctx = lire_traceparent(request.headers.get("traceparent"))
    if ctx is None:
        return await call_next(request)
    trace_id, parent_id, echantillonne = ctx
    debut = time.time()
    statut = 500
    try:
        reponse = await call_next(request)
        statut = reponse.status_code
        return reponse
    finally:
        span = nouveau_span(trace_id, parent_id, request.method, request.url.path, int(debut * 1e6),
                            int((time.time() - debut) * 1e6), statut)
        log.info("[%s,%s,%s] %s %s -> %s en %.1f ms", SERVICE, trace_id, span["id"], request.method, request.url.path,
                 statut, (time.time() - debut) * 1e3)
        if echantillonne:
            enregistrer(span)
