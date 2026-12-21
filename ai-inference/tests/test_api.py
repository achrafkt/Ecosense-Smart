"""Tests de l'API : parité avec le notebook (parity_fixtures.json) et cas limites.

Exécution : depuis ai-inference/, `python -m pytest -q` (modèles dans models/ ou MODEL_DIR).
"""
import json
import os
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

ROOT = Path(__file__).resolve().parent.parent
MODEL_DIR = Path(os.getenv("MODEL_DIR", ROOT / "models"))
FIXTURES = next((p for p in [ROOT / "tests" / "parity_fixtures.json", MODEL_DIR / "parity_fixtures.json"] if p.exists()), None)

pytestmark = pytest.mark.skipif(not (MODEL_DIR / "preprocessing.json").exists(), reason="modèles absents")

COLS = {"p (mbar)": "pression", "T (degC)": "temperature", "rh (%)": "humidite", "VPmax (mbar)": "vpMax",
        "VPdef (mbar)": "vpDef", "sh (g/kg)": "humiditeSpecifique", "rho (g/m**3)": "densiteAir",
        "wv (m/s)": "vitesseVent", "Wx": "ventX", "Wy": "ventY"}


@pytest.fixture(scope="module")
def client():
    from app.main import app
    with TestClient(app) as c:
        yield c


def to_obs(rows):
    return [{"horodatage": r["timestamp"], **{COLS[k]: v for k, v in r.items() if k in COLS}} for r in rows]


def fixtures():
    if FIXTURES is None:
        pytest.skip("parity_fixtures.json absent")
    return json.loads(FIXTURES.read_text())


def test_health(client):
    h = client.get("/health").json()
    assert h["status"] == "UP" and "gru" in h["models"] and h["window"] == 72


def test_parite_avec_le_notebook(client):
    for fx in fixtures():
        r = client.post("/predict", json={"model": "gru", "observations": to_obs(fx["input"])})
        assert r.status_code == 200, r.text
        got = {(p["variable"], p["horizon_h"]): p["value"] for p in r.json()["predictions"]}
        for e in fx["expected"]:
            assert abs(got[(e["variable"], e["horizon_h"])] - e["value"]) < 1e-3
        assert len(r.json()["predictions"]) == 20
        assert all("variable_code" in p for p in r.json()["predictions"])


def test_batch_identique_a_predict(client):
    fx = fixtures()[0]
    obs = to_obs(fx["input"])
    b = client.post("/predict/batch", json={"model": "gru", "observations": obs}).json()
    assert b["forecasts_count"] == 1
    single = client.post("/predict", json={"model": "gru", "observations": obs}).json()["predictions"]
    for x, y in zip(b["forecasts"][0]["predictions"], single):
        assert abs(x["value"] - y["value"]) < 1e-3


def test_transformer_disponible(client):
    obs = to_obs(fixtures()[0]["input"])
    assert client.post("/predict", json={"model": "transformer", "observations": obs}).status_code == 200


def test_historique_insuffisant_422(client):
    obs = to_obs(fixtures()[0]["input"])[:50]
    r = client.post("/predict", json={"model": "gru", "observations": obs})
    assert r.status_code == 422 and "insufficient history" in r.json()["detail"]


def test_unite_invalide_422(client):
    obs = to_obs(fixtures()[0]["input"])
    for o in obs:
        o["temperature"] = o["temperature"] + 273.15
    assert client.post("/predict", json={"model": "gru", "observations": obs}).status_code == 422


def test_heure_manquante_422_et_ignoree_en_lot(client):
    obs = to_obs(fixtures()[0]["input"])
    del obs[10]
    assert client.post("/predict", json={"model": "gru", "observations": obs}).status_code == 422
    b = client.post("/predict/batch", json={"model": "gru", "observations": obs}).json()
    assert b["forecasts_count"] == 0 and b["skipped"] >= 1


def test_modele_inconnu_422(client):
    obs = to_obs(fixtures()[0]["input"])
    assert client.post("/predict", json={"model": "lstm", "observations": obs}).status_code == 422


def test_metriques_prometheus(client_api=None):
    """GET /metrics : requêtes HTTP et histogramme ecosense_model_latency_seconds, sans jeton."""
    from fastapi.testclient import TestClient
    from app.main import app
    with TestClient(app) as c:
        corps = {"model": "gru", "observations": to_obs(fixtures()[0]["input"])}
        assert c.post("/predict", json=corps).status_code == 200
        texte = c.get("/metrics").text
    assert 'ecosense_model_latency_seconds_count{model="gru",route="predict"}' in texte
    assert "ecosense_model_latency_seconds_bucket" in texte
    assert 'http_requests_total{handler="/predict"' in texte or "http_request_duration_seconds" in texte
