# =====================================================================
# EcoSense Smart — export des données pour observation-service
# À coller dans une NOUVELLE cellule du notebook EcoSense_Etape1_Comparaison.ipynb,
# après avoir exécuté les cellules jusqu'à « 4. Découpage chronologique »
# (inutile de réentraîner les modèles : ~1 min).
# Produit :
#   jena_test_hourly.csv          -> mesures horaires réelles de la période de test
#   jena_test_avec_anomalies.csv  -> même fichier + 20 anomalies simulées (pour la démo)
# =====================================================================
import numpy as np

COLS = ["p (mbar)", "T (degC)", "rh (%)", "VPmax (mbar)", "VPdef (mbar)",
        "sh (g/kg)", "rho (g/m**3)", "wv (m/s)", "Wx", "Wy"]

test = parts["test"][COLS].copy()
test.index.name = "timestamp"
test = test.round(3)
test.to_csv("jena_test_hourly.csv")

# Anomalies simulées : décalages nettement au-dessus des seuils d'alerte (3 x RMSE)
rng = np.random.default_rng(42)
anom = test.copy()
anom["anomalie"] = 0
anom["variable_anomalie"] = ""
OFFSETS = {"T (degC)": +12.0, "p (mbar)": -25.0, "rh (%)": -40.0, "wv (m/s)": +12.0}
rows = rng.choice(np.arange(200, len(anom)), size=20, replace=False)   # après 72 h d'historique
for i in rows:
    col = rng.choice(list(OFFSETS))
    j = anom.columns.get_loc(col)
    anom.iloc[i, j] = max(anom.iloc[i, j] + OFFSETS[col], 0.0) if col in ("rh (%)", "wv (m/s)") else anom.iloc[i, j] + OFFSETS[col]
    anom.iloc[i, anom.columns.get_loc("anomalie")] = 1
    anom.iloc[i, anom.columns.get_loc("variable_anomalie")] = col
anom.to_csv("jena_test_avec_anomalies.csv")

print(len(test), "lignes |", test.index.min(), "->", test.index.max())
print("Anomalies injectées :", int(anom["anomalie"].sum()))
print(anom[anom.anomalie == 1][["variable_anomalie"]].head())

# Téléchargement direct depuis Colab
from google.colab import files
files.download("jena_test_hourly.csv")
files.download("jena_test_avec_anomalies.csv")
