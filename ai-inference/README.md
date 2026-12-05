# ai-inference

Service FastAPI d'EcoSense Smart : sert le **GRU** (modèle retenu) et le **Transformer compact** exportés par le notebook v2, avec exactement le même prétraitement (module `ecosense_inference.py`).

- Python 3.11, TensorFlow/Keras 3, FastAPI · Port **8000** · Swagger : http://localhost:8000/docs

## Fichiers attendus dans `models/` (sortie `results/models/` du notebook v2)

`gru.keras`, `transformer.keras`, `preprocessing.json`, et pour les tests `parity_fixtures.json` (à copier aussi dans `tests/`).

## Routes

| Méthode | Route | Rôle |
|---|---|---|
| POST | `/predict` | `{model: "gru" \| "transformer", observations: [72+ mesures horaires]}` → 20 valeurs (4 variables × 5 horizons) + latences |
| POST | `/predict/batch` | même entrée + `debut`, `fin` → une prévision par heure d'émission (démonstration, calcul en lot) |
| GET | `/health` | état et modèles chargés |
| GET | `/models` | configuration exportée par le notebook (versions, graine, configurations) |

Les observations ont le format d'observation-service : `horodatage` (fin de l'heure), `pression`, `temperature`, `humidite`, `vpMax`, `vpDef`, `humiditeSpecifique`, `densiteAir`, `vitesseVent`, `ventX`, `ventY`.

Erreurs **422** : historique insuffisant, heures non consécutives, valeur hors plage physique (erreur d'unité), valeurs manquantes au-delà de 3 h, modèle inconnu. En lot, les fenêtres concernées sont ignorées et comptées dans `skipped`.

## Lancer et tester

```bash
python -m venv .venv && .venv\Scripts\activate        # Windows
pip install -r requirements.txt
python -m pytest -q                                    # parité avec le notebook + cas limites
python -m uvicorn app.main:app --port 8000
```

Le test de parité vérifie que l'API reproduit les prédictions du notebook (écart < 10⁻³ en unités physiques).
