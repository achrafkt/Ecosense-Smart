"""EcoSense Smart - ai-inference : service FastAPI de prévision multivariée.

Charge le GRU et le Transformer exportés par le notebook v2 et applique exactement leur prétraitement
(module ecosense_inference). Entrées : mesures horaires d'observation-service (horodatage = fin de l'heure).

Routes :
  POST /predict        une prévision à partir des 72 dernières heures
  POST /predict/batch  une prévision par heure d'émission sur une série (calcul en lot, démonstration)
  GET  /health         état du service et modèles chargés
  GET  /models         configuration exportée par le notebook

Au démarrage, s'enregistre dans Eureka sous le nom ai-inference (app/discovery.py, EUREKA_ENABLED=false pour désactiver).
Traçage : reprend l'en-tête W3C traceparent et envoie un span à Zipkin (app/tracing.py, ZIPKIN_ENDPOINT).
Métriques (Prometheus) : GET /metrics, public mais réseau interne seulement (le port 8000 n'est pas publié) :
requêtes HTTP (prometheus-fastapi-instrumentator) et histogramme ecosense_model_latency_seconds (temps d'inférence).
Sécurité (app/security.py, AUTH_ENABLED=true en docker) : jeton Keycloak avec le rôle SERVICE exigé sur /predict,
/predict/batch et /models ; /health reste public.
"""
import asyncio
import os
import sys
import time
from contextlib import asynccontextmanager
from datetime import datetime
from pathlib import Path
from typing import List, Literal, Optional

import numpy as np
import pandas as pd
from fastapi import Depends, FastAPI, HTTPException
from numpy.lib.stride_tricks import sliding_window_view
from prometheus_client import Histogram
from prometheus_fastapi_instrumentator import Instrumentator
from pydantic import BaseModel, ConfigDict

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
from ecosense_inference import EcoSensePredictor, InputError, calendar_features  # noqa: E402

from app import discovery, tracing  # noqa: E402
from app.security import exiger_service  # noqa: E402

MODEL_DIR = Path(os.getenv("MODEL_DIR", Path(__file__).resolve().parent.parent / "models"))

# Champs d'observation-service -> colonnes du modèle
COLUMNS = {"pression": "p (mbar)", "temperature": "T (degC)", "humidite": "rh (%)", "vpMax": "VPmax (mbar)",
           "vpDef": "VPdef (mbar)", "humiditeSpecifique": "sh (g/kg)", "densiteAir": "rho (g/m**3)",
           "vitesseVent": "wv (m/s)", "ventX": "Wx", "ventY": "Wy"}
CODES = {"T (degC)": "TEMPERATURE", "p (mbar)": "PRESSION", "rh (%)": "HUMIDITE", "wv (m/s)": "VENT"}

PREDICTORS: dict = {}


@asynccontextmanager
async def lifespan(app: FastAPI):
    import json
    cfg = json.loads((MODEL_DIR / "preprocessing.json").read_text(encoding="utf-8"))
    for name in cfg["models"]:
        PREDICTORS[name] = EcoSensePredictor(MODEL_DIR, name)
    # annuaire Eureka : en tâche de fond, une fois les modèles chargés ; un échec n'empêche pas le démarrage
    inscription = asyncio.create_task(discovery.register())
    yield
    if not inscription.done():
        inscription.cancel()
    await discovery.deregister()
    PREDICTORS.clear()


app = FastAPI(title="EcoSense Smart - ai-inference", version="2.0", lifespan=lifespan)

# traçage distribué : span enfant de l'en-tête traceparent, envoyé à Zipkin si ZIPKIN_ENDPOINT est défini (app/tracing.py)
app.middleware("http")(tracing.middleware)

# requêtes HTTP (ecosense_http_*) et /metrics ; /metrics et /health sont exclus des mesures
Instrumentator(excluded_handlers=["/metrics", "/health"], should_group_status_codes=False,
               ).instrument(app).expose(app, endpoint="/metrics", include_in_schema=False)

# temps d'inférence du modèle seul (hors lecture des mesures et réseau), par modèle et route
MODEL_LATENCY = Histogram("ecosense_model_latency_seconds", "Temps d'inférence du modèle (secondes)",
                          ["model", "route"],
                          buckets=(0.001, 0.0025, 0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10, 30, 60))


class Observation(BaseModel):
    model_config = ConfigDict(extra="ignore")
    horodatage: datetime
    pression: Optional[float] = None
    temperature: Optional[float] = None
    humidite: Optional[float] = None
    vpMax: Optional[float] = None
    vpDef: Optional[float] = None
    humiditeSpecifique: Optional[float] = None
    densiteAir: Optional[float] = None
    vitesseVent: Optional[float] = None
    ventX: Optional[float] = None
    ventY: Optional[float] = None


class PredictRequest(BaseModel):
    model: Literal["gru", "transformer"] = "gru"
    observations: List[Observation]


class BatchRequest(PredictRequest):
    debut: Optional[datetime] = None   # première heure d'émission (incluse)
    fin: Optional[datetime] = None     # dernière heure d'émission (incluse)


def predictor(name: str) -> EcoSensePredictor:
    if name not in PREDICTORS:
        raise HTTPException(status_code=404, detail=f"modèle inconnu : {name}")
    return PREDICTORS[name]


def to_frame(observations: List[Observation]) -> pd.DataFrame:
    if not observations:
        raise InputError("aucune observation fournie")
    df = pd.DataFrame([o.model_dump() for o in observations]).rename(columns=COLUMNS)
    df["horodatage"] = pd.to_datetime(df["horodatage"]).dt.tz_localize(None)
    df = df.set_index("horodatage").sort_index()
    if df.index.has_duplicates:
        raise InputError("horodatages dupliqués")
    return df.astype("float64")


def entries(issued_at: pd.Timestamp, y: np.ndarray, p: EcoSensePredictor):
    return [dict(variable=c, variable_code=CODES[c], horizon_h=h,
                 target_time=(issued_at + pd.Timedelta(hours=h)).isoformat(), value=round(float(y[i, j]), 4))
            for i, h in enumerate(p.horizons) for j, c in enumerate(p.targets)]


@app.get("/health")
def health():
    any_p = next(iter(PREDICTORS.values()), None)
    return dict(status="UP" if PREDICTORS else "DOWN", models=list(PREDICTORS),
                window=any_p.window if any_p else None, horizons=any_p.horizons if any_p else None,
                preprocessing_version=any_p.cfg.get("version") if any_p else None)


@app.get("/models", dependencies=[Depends(exiger_service)])
def models():
    p = next(iter(PREDICTORS.values()))
    keys = ["version", "window", "horizons", "inputs", "targets", "timestamp_convention", "imputation",
            "physical_ranges", "configs", "seed", "environment"]
    return {k: p.cfg.get(k) for k in keys}


@app.post("/predict", dependencies=[Depends(exiger_service)])
def predict(req: PredictRequest):
    p = predictor(req.model)
    try:
        t0 = time.perf_counter()
        out = p.predict(to_frame(req.observations))
        MODEL_LATENCY.labels(model=req.model, route="predict").observe(time.perf_counter() - t0)
    except InputError as e:
        raise HTTPException(status_code=422, detail=str(e))
    for e in out["predictions"]:
        e["variable_code"] = CODES[e["variable"]]
    return out


@app.post("/predict/batch", dependencies=[Depends(exiger_service)])
def predict_batch(req: BatchRequest):
    """Une prévision par heure d'émission t de [debut, fin] dont la fenêtre ]t-72 h, t] est exploitable.

    Mêmes règles que /predict : heures consécutives, plages physiques, vent négatif = manquant,
    report causal de la dernière valeur sur 3 h au plus. Une fenêtre qui ne les respecte pas est ignorée.
    """
    p = predictor(req.model)
    t0 = time.perf_counter()
    try:
        df = to_frame(req.observations)
    except InputError as e:
        raise HTTPException(status_code=422, detail=str(e))
    W = p.window
    idx = pd.date_range(df.index[0], df.index[-1], freq="h")
    absent = ~idx.isin(df.index)
    full = df.reindex(idx)
    if "wv (m/s)" in full:
        full.loc[full["wv (m/s)"] < 0, "wv (m/s)"] = np.nan
    missing = [c for c in p.physical if c not in full]
    if missing:
        raise HTTPException(status_code=422, detail=f"colonnes manquantes : {missing}")
    x = full[p.physical]
    bad = np.zeros(len(x), bool)
    for c, r in p.ranges.items():
        if c in x:
            bad |= ((x[c] < r["min"]) | (x[c] > r["max"])).to_numpy()
    x = x.ffill(limit=p.max_gap)
    feats = pd.concat([x, calendar_features(x.index)], axis=1)[p.inputs]
    A = ((feats.to_numpy("float32") - p.mean) / p.std).astype("float32")
    n = len(A) - W + 1
    if n <= 0:
        raise HTTPException(status_code=422, detail=f"historique insuffisant : {W} heures requises, {len(A)} fournies")

    X = sliding_window_view(A, W, axis=0).transpose(0, 2, 1)                       # (n, W, F)
    issued = idx[W - 1:]
    ok = ~np.isnan(X).any((1, 2))
    ok &= ~sliding_window_view(absent | bad, W)[:n].any(1)
    if req.debut is not None:
        ok &= issued >= pd.Timestamp(req.debut).tz_localize(None)
    if req.fin is not None:
        ok &= issued <= pd.Timestamp(req.fin).tz_localize(None)
    Xk = np.ascontiguousarray(X[ok])
    t1 = time.perf_counter()
    forecasts = []
    if len(Xk):
        out = np.asarray(p.model.predict(Xk, batch_size=1024, verbose=0)).reshape(-1, len(p.horizons), len(p.targets))
        tgt = p.tgt_idx
        z = out * p.delta_std + Xk[:, -1, tgt][:, None, :]
        y = z * p.std[tgt] + p.mean[tgt]
        forecasts = [dict(issued_at=t.isoformat(), predictions=entries(t, y[k], p))
                     for k, t in enumerate(issued[ok])]
    t2 = time.perf_counter()
    MODEL_LATENCY.labels(model=req.model, route="predict_batch").observe(t2 - t1)
    return dict(model=req.model, windows=int(n), forecasts_count=len(forecasts), skipped=int(n - ok.sum()),
                latency_ms=dict(model=round((t2 - t1) * 1e3, 1), total=round((t2 - t0) * 1e3, 1)),
                forecasts=forecasts)
