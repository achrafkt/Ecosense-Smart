"""Traçage : l'en-tête W3C traceparent est repris et un span enfant part vers Zipkin (serveur local simulé)."""
import json
import threading
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

import pytest
from fastapi.testclient import TestClient

from app import tracing
from tests.test_api import fixtures, to_obs

TRACE = "4bf92f3577b34da6a3ce929d0e0e4736"
PARENT = "00f067aa0ba902b7"


def test_lire_traceparent():
    assert tracing.lire_traceparent(f"00-{TRACE}-{PARENT}-01") == (TRACE, PARENT, True)
    assert tracing.lire_traceparent(f"00-{TRACE}-{PARENT}-00") == (TRACE, PARENT, False)
    for faux in [None, "", "abc", f"00-{'0' * 32}-{PARENT}-01", f"00-{TRACE}-{'0' * 16}-01", f"01-{TRACE}-{PARENT}-01"]:
        assert tracing.lire_traceparent(faux) is None


@pytest.fixture()
def zipkin(monkeypatch):
    recus = []

    class H(BaseHTTPRequestHandler):
        def do_POST(self):
            recus.extend(json.loads(self.rfile.read(int(self.headers["Content-Length"]))))
            self.send_response(202)
            self.send_header("Content-Length", "0")
            self.end_headers()

        def log_message(self, *a):
            pass

    srv = HTTPServer(("127.0.0.1", 0), H)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    monkeypatch.setenv("ZIPKIN_ENDPOINT", f"http://127.0.0.1:{srv.server_port}/api/v2/spans")
    yield recus
    srv.shutdown()


def attendre(recus, n=1, delai=5):
    t0 = time.time()
    while len(recus) < n and time.time() - t0 < delai:
        time.sleep(0.05)


def test_span_enfant_envoye_a_zipkin(zipkin):
    from app.main import app
    corps = {"model": "gru", "observations": to_obs(fixtures()[0]["input"])}
    with TestClient(app) as c:
        r = c.post("/predict", json=corps, headers={"traceparent": f"00-{TRACE}-{PARENT}-01"})
        assert r.status_code == 200
        # sans traceparent (healthcheck) : pas de span
        assert c.get("/health").status_code == 200
    attendre(zipkin)
    assert len(zipkin) == 1
    span = zipkin[0]
    assert span["traceId"] == TRACE and span["parentId"] == PARENT and len(span["id"]) == 16
    assert span["kind"] == "SERVER" and span["localEndpoint"]["serviceName"] == "ai-inference"
    assert span["name"] == "post /predict" and span["tags"]["http.status_code"] == "200"
    assert span["duration"] > 0


def test_non_echantillonne_ou_sans_endpoint_aucun_span(zipkin, monkeypatch):
    from app.main import app
    with TestClient(app) as c:
        c.get("/models", headers={"traceparent": f"00-{TRACE}-{PARENT}-00"})
    time.sleep(0.8)
    assert zipkin == []
