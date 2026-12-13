"""Enregistrement Eureka : désactivable, et jamais bloquant pour le démarrage."""
import asyncio
import time

from app import discovery


def test_desactive(monkeypatch):
    monkeypatch.setenv("EUREKA_ENABLED", "false")
    assert discovery.enabled() is False
    assert asyncio.run(discovery.register()) is False


def test_annuaire_injoignable_sans_exception(monkeypatch):
    monkeypatch.setenv("EUREKA_ENABLED", "true")
    monkeypatch.setenv("EUREKA_SERVER", "http://127.0.0.1:9/eureka/")   # port fermé
    monkeypatch.setenv("EUREKA_INSTANCE_HOST", "localhost")
    monkeypatch.setattr(discovery, "REGISTER_TIMEOUT_S", 10)

    async def scenario():
        ok = await discovery.register()
        await discovery.deregister()
        return ok

    t0 = time.perf_counter()
    asyncio.run(scenario())                       # ne lève pas, quel que soit le résultat
    assert time.perf_counter() - t0 < 30


def test_service_demarre_meme_si_eureka_injoignable(monkeypatch):
    import pytest
    from test_api import MODEL_DIR
    if not (MODEL_DIR / "preprocessing.json").exists():
        pytest.skip("modèles absents")
    from fastapi.testclient import TestClient
    monkeypatch.setenv("EUREKA_ENABLED", "true")
    monkeypatch.setenv("EUREKA_SERVER", "http://127.0.0.1:9/eureka/")
    monkeypatch.setenv("EUREKA_INSTANCE_HOST", "localhost")
    from app.main import app
    with TestClient(app) as c:
        assert c.get("/health").json()["status"] == "UP"
