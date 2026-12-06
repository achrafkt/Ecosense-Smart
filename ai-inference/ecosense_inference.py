"""EcoSense Smart - inference module v2 (used by the ai-inference FastAPI service).

Reproduces exactly the preprocessing of notebook v2:
  - hourly observations, timestamp = END of the hour (mean over (t-1h, t])
  - wind speed < 0 (e.g. -9999 sensor code) -> missing
  - causal imputation: forward-fill, at most `max_gap_h` hours, inside the 72-h window
  - 16 inputs = 10 physical measurements + 6 calendar features
  - output = standardized deviation from persistence, converted back to physical units

v2.1 : le modèle est exécuté dans un graphe TensorFlow compilé (tf.function, signature fixe 1 x 72 x 16)
au lieu du mode eager : ~4 ms au lieu de 150-700 ms par prévision sur CPU, résultats identiques.

Usage:
    p = EcoSensePredictor("models", model="gru")       # or "transformer"
    result = p.predict(df)        # df: >= 72 hourly rows, DatetimeIndex (end of hour)

Expected columns (physical units): p (mbar), T (degC), rh (%), VPmax (mbar),
VPdef (mbar), sh (g/kg), rho (g/m**3), wv (m/s) and either Wx, Wy or wd (deg).
Errors (InputError) are raised for: insufficient history, irregular time step,
values outside physical ranges, missing values that remain after imputation.
"""
import json
import time
from pathlib import Path

import numpy as np
import pandas as pd
import keras
import tensorflow as tf
from keras import layers


class InputError(ValueError):
    """Invalid request data (to be mapped to HTTP 422 by the API)."""


@keras.saving.register_keras_serializable(package="ecosense")
class PositionalEmbedding(layers.Layer):
    """Learned position embedding of the compact Transformer (must exist before load_model)."""

    def __init__(self, length, d_model, **kw):
        super().__init__(**kw)
        self.length, self.d_model = length, d_model
        self.pos = layers.Embedding(length, d_model)

    def build(self, input_shape):
        self.pos.build((self.length,))

    def call(self, x):
        return x + self.pos(keras.ops.arange(self.length))

    def get_config(self):
        return {**super().get_config(), "length": self.length, "d_model": self.d_model}


def calendar_features(index):
    h = index.hour.values
    dow = index.dayofweek.values
    doy = index.dayofyear.values
    out = {}
    for name, period, val in [("day", 24, h), ("week", 168, dow * 24 + h), ("year", 365.25, doy)]:
        out[f"{name}_sin"] = np.sin(2 * np.pi * val / period)
        out[f"{name}_cos"] = np.cos(2 * np.pi * val / period)
    return pd.DataFrame(out, index=index)


class EcoSensePredictor:
    def __init__(self, model_dir=".", model="gru"):
        model_dir = Path(model_dir)
        cfg = json.loads((model_dir / "preprocessing.json").read_text(encoding="utf-8"))
        self.cfg = cfg
        self.window, self.horizons = cfg["window"], cfg["horizons"]
        self.inputs, self.physical = cfg["inputs"], cfg["physical_inputs"]
        self.targets = cfg["targets"]
        self.mean = np.array([cfg["mean"][c] for c in self.inputs], dtype="float32")
        self.std = np.array([cfg["std"][c] for c in self.inputs], dtype="float32")
        self.delta_std = np.array(cfg["delta_std"], dtype="float32")          # (n_horizons, n_targets)
        self.tgt_idx = [self.inputs.index(c) for c in self.targets]
        self.max_gap = cfg["imputation"]["max_gap_h"]
        self.ranges = cfg["physical_ranges"]
        if model not in cfg["models"]:
            raise ValueError(f"unknown model {model!r}, expected one of {list(cfg['models'])}")
        self.model_name = model
        self.model = keras.models.load_model(model_dir / cfg["models"][model])
        spec = tf.TensorSpec((1, self.window, len(self.inputs)), tf.float32)
        self._serve = tf.function(self._forward, input_signature=[spec])     # graphe compilé une seule fois
        self._serve(tf.zeros((1, self.window, len(self.inputs))))           # warm-up (traçage)

    @tf.autograph.experimental.do_not_convert
    def _forward(self, x):
        return self.model(x, training=False)

    def _run(self, xn):
        out = self._serve(tf.convert_to_tensor(xn[None], dtype=tf.float32))
        return np.asarray(out).reshape(len(self.horizons), len(self.targets))

    # ------------------------------------------------------------------ preprocessing
    def preprocess(self, df):
        df = df.copy()
        if "timestamp" in df.columns:
            df = df.set_index("timestamp")
        df.index = pd.to_datetime(df.index)
        df = df.sort_index()
        if len(df) < self.window:
            raise InputError(f"insufficient history: {self.window} hourly rows required, {len(df)} given")
        df = df.iloc[-self.window:]
        steps = df.index.to_series().diff().dropna()
        if not (steps == pd.Timedelta(hours=1)).all():
            raise InputError("irregular time step: the last 72 rows must be consecutive hours")

        if "wv (m/s)" in df:
            df.loc[df["wv (m/s)"] < 0, "wv (m/s)"] = np.nan              # -9999 = sensor failure
        if "Wx" not in df or "Wy" not in df:
            if "wd (deg)" not in df:
                raise InputError("missing columns: Wx and Wy, or wd (deg)")
            rad = np.deg2rad(df["wd (deg)"])
            df["Wx"], df["Wy"] = df["wv (m/s)"] * np.cos(rad), df["wv (m/s)"] * np.sin(rad)

        missing = [c for c in self.physical if c not in df]
        if missing:
            raise InputError(f"missing columns: {missing}")
        x = df[self.physical].astype("float64")
        bad = {c: int(((x[c] < r["min"]) | (x[c] > r["max"])).sum())
               for c, r in self.ranges.items() if c in x}
        bad = {c: n for c, n in bad.items() if n}
        if bad:
            raise InputError(f"values outside physical ranges (check units): {bad}")

        x = x.ffill(limit=self.max_gap)                                       # causal imputation only
        if x.isna().any().any():
            cols = x.columns[x.isna().any()].tolist()
            raise InputError(f"missing values remain after {self.max_gap}-h forward fill: {cols}")

        feats = pd.concat([x, calendar_features(x.index)], axis=1)[self.inputs]
        xn = ((feats.to_numpy("float32") - self.mean) / self.std).astype("float32")
        return xn, df.index[-1]

    # ------------------------------------------------------------------ inference
    def predict_normalized(self, df):
        xn, _ = self.preprocess(df)
        return self._run(xn) * self.delta_std + xn[-1, self.tgt_idx]                   # (n_horizons, n_targets)

    def predict(self, df):
        t0 = time.perf_counter()
        xn, issued_at = self.preprocess(df)
        t1 = time.perf_counter()
        out = self._run(xn)
        t2 = time.perf_counter()
        z = out * self.delta_std + xn[-1, self.tgt_idx]
        y = z * self.std[self.tgt_idx] + self.mean[self.tgt_idx]
        preds = [dict(variable=c, horizon_h=h,
                      target_time=(issued_at + pd.Timedelta(hours=h)).isoformat(),
                      value=round(float(y[i, j]), 4))
                 for i, h in enumerate(self.horizons) for j, c in enumerate(self.targets)]
        return dict(model=self.model_name, issued_at=issued_at.isoformat(), predictions=preds,
                    latency_ms=dict(preprocess=round((t1 - t0) * 1e3, 3), model=round((t2 - t1) * 1e3, 3),
                                    total=round((time.perf_counter() - t0) * 1e3, 3)))
