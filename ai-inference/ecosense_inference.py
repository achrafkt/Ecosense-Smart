"""EcoSense Smart — chargement des modèles et prévision (pour le service ai-inference).

Fichiers attendus dans MODEL_DIR : gru.keras, transformer.keras, preprocessing.json
Versions : Keras 3 / TensorFlow >= 2.16 (comme Colab).

Usage :
    p = EcoSensePredictor("models", model="gru")      # ou "transformer"
    p.predict(df)   # df : >= 72 dernières mesures HORAIRES, index = timestamps
    -> {"T (degC)": {1: 8.4, 3: 9.1, ...}, "p (mbar)": {...}, ...}

Colonnes requises dans df (unités physiques, moyennes horaires) :
    p (mbar), T (degC), rh (%), VPmax (mbar), VPdef (mbar), sh (g/kg),
    rho (g/m**3), wv (m/s), et soit wd (deg), soit Wx et Wy.
"""
import json
from pathlib import Path

import numpy as np
import pandas as pd
import keras
from keras import layers


@keras.saving.register_keras_serializable(package="ecosense")
class PositionalEmbedding(layers.Layer):
    """Couche personnalisée du Transformer : doit être définie avant load_model."""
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


class EcoSensePredictor:
    def __init__(self, model_dir=".", model="gru"):
        model_dir = Path(model_dir)
        cfg = json.loads((model_dir / "preprocessing.json").read_text(encoding="utf-8"))
        self.window, self.horizons = cfg["window"], cfg["horizons"]
        self.inputs, self.targets = cfg["inputs"], cfg["targets"]
        self.mean = np.array([cfg["mean"][c] for c in self.inputs], dtype="float32")
        self.std = np.array([cfg["std"][c] for c in self.inputs], dtype="float32")
        self.delta_std = np.array(cfg["delta_std"], dtype="float32")        # (n_horizons, n_targets)
        self.tgt_idx = [self.inputs.index(c) for c in self.targets]
        self.model = keras.models.load_model(model_dir / f"{model}.keras")
        self.model_name = model

    def _features(self, df):
        df = df.sort_index().copy()
        df["wv (m/s)"] = df["wv (m/s)"].clip(lower=0)                       # -9999 = capteur en erreur
        if "Wx" not in df or "Wy" not in df:
            rad = np.deg2rad(df["wd (deg)"])
            df["Wx"], df["Wy"] = df["wv (m/s)"] * np.cos(rad), df["wv (m/s)"] * np.sin(rad)
        idx = pd.DatetimeIndex(df.index)
        h, dow, doy = idx.hour.values, idx.dayofweek.values, idx.dayofyear.values
        for name, period, val in [("day", 24, h), ("week", 168, dow * 24 + h), ("year", 365.25, doy)]:
            df[f"{name}_sin"] = np.sin(2 * np.pi * val / period)
            df[f"{name}_cos"] = np.cos(2 * np.pi * val / period)

        missing = [c for c in self.inputs if c not in df]
        if missing:
            raise ValueError(f"Colonnes manquantes : {missing}")
        X = df[self.inputs].to_numpy("float32")[-self.window:]
        if len(X) < self.window:
            raise ValueError(f"{self.window} pas horaires requis, {len(X)} reçus")
        if np.isnan(X).any():
            raise ValueError("Valeurs manquantes dans la fenêtre")
        return (X - self.mean) / self.std

    def predict(self, df):
        Xn = self._features(df)                                              # (window, n_inputs) normalisé
        out = np.asarray(self.model(Xn[None], training=False))
        out = out.reshape(len(self.horizons), len(self.targets))
        last = Xn[-1, self.tgt_idx]
        y_norm = out * self.delta_std + last                                 # écart prédit + valeur actuelle
        y = y_norm * self.std[self.tgt_idx] + self.mean[self.tgt_idx]       # retour aux unités physiques
        return {t: {h: round(float(y[i, j]), 3) for i, h in enumerate(self.horizons)}
                for j, t in enumerate(self.targets)}


if __name__ == "__main__":
    # Test rapide : 72 h synthétiques autour des moyennes du train
    import sys
    d = sys.argv[1] if len(sys.argv) > 1 else "."
    cfg = json.loads((Path(d) / "preprocessing.json").read_text(encoding="utf-8"))
    t = pd.date_range("2016-06-01", periods=72, freq="h")
    base = {c: cfg["mean"][c] for c in ["p (mbar)", "T (degC)", "rh (%)", "VPmax (mbar)", "VPdef (mbar)",
                                         "sh (g/kg)", "rho (g/m**3)", "wv (m/s)"]}
    df = pd.DataFrame(base, index=t)
    df["T (degC)"] += 5 * np.sin(2 * np.pi * (t.hour - 9) / 24)
    df["wd (deg)"] = 220.0
    for m in ("gru", "transformer"):
        print(m, EcoSensePredictor(d, m).predict(df))
