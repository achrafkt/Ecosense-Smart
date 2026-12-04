# EcoSense Smart

Plateforme d'analyse intelligente de mesures environnementales : prévision multivariée à court terme (1 à 24 h) de la température, de la pression, de l'humidité et du vent, et détection d'alertes à partir de l'écart entre mesure et prévision.

Projet du module **Microservices JEE & Deep Learning** — EMSI Marrakech, sujet 1.6 (SAI-4).
Auteurs : **Nouamane AABI**, **Achraf KARATI**.

## Architecture

| Service | Technologie | Rôle |
|---|---|---|
| `observation-service` | Spring Boot | Import et exposition des mesures multi-capteurs, contrôle des plages et des valeurs manquantes |
| `prediction-service` | Spring Boot | Appel du service d'inférence, archivage des prévisions par variable et horizon |
| `environment-alert-service` | Spring Boot | Règles d'alerte (seuils fixes, écart mesure/prévision), historique des alertes |
| `ai-inference` | Python, FastAPI | Chargement du GRU et du Transformer, prévision multivariée et latence |
| `frontend` | — | Tableau de bord : capteurs, tendances, prévisions, alertes |
| `postgres` | PostgreSQL | Persistance |

## Modèles

Comparaison de quatre modèles sur Jena Climate (2009–2016, pas horaire), découpage chronologique 70/15/15 :

| Modèle | RMSE normalisé (test) | Gain vs naïf | Taille | Latence (1 éch.) |
|---|---|---|---|---|
| **GRU (retenu)** | **0,490** | **24,5 %** | 279 Ko | 2,2 ms |
| Transformer compact | 0,500 | 23,0 % | 262 Ko | 2,0 ms |
| XGBoost | 0,501 | 22,9 % | 33,9 Mo | 2,3 ms |
| Naïf (persistance / saisonnier 24 h) | 0,649 | — | — | 0,03 ms |

Le notebook complet et reproductible est dans `notebooks/`.

## Lancer le projet

Prérequis : Docker et Docker Compose.

```bash
git clone https://github.com/achrafkt/Ecosense-Smart.git
cd Ecosense-Smart
docker compose up --build
```

| Service | URL |
|---|---|
| Tableau de bord | http://localhost:3000 |
| observation-service | http://localhost:8081 |
| prediction-service | http://localhost:8082 |
| environment-alert-service | http://localhost:8083 |
| ai-inference (Swagger) | http://localhost:8000/docs |

> Adapter les ports à ceux de `docker-compose.yml`.

## Scénario de démonstration

1. Importer les mesures : `POST /api/data/import` avec `data/jena_test_avec_anomalies.csv`.
2. Demander une prévision : `POST /api/predictions` (modèle `gru` ou `transformer`).
3. Consulter les alertes déclenchées dans le tableau de bord.

## Contrats REST

| Méthode | Route | Service |
|---|---|---|
| POST | `/api/data/import` | observation-service |
| GET | `/api/observations/{id}` | observation-service |
| POST | `/api/predictions` | prediction-service |
| GET | `/api/predictions/{id}` | prediction-service |
| POST | `/predict` | ai-inference |

## Structure

```
Ecosense-Smart/
├── notebooks/                  # comparaison des modèles (étape 1)
├── ai-inference/               # FastAPI + modèles (gru.keras, transformer.keras, preprocessing.json)
├── observation-service/        # Spring Boot
├── prediction-service/         # Spring Boot
├── environment-alert-service/  # Spring Boot (alert_thresholds.json)
├── frontend/                   # tableau de bord
├── data/                       # extraits de test (Jena)
├── docs/                       # article, conception, réalisation
└── docker-compose.yml
```

## Données

- Jena Climate — Max Planck Institute for Biogeochemistry : https://www.bgc-jena.mpg.de/wetter/
- UCI Air Quality : https://archive.ics.uci.edu/dataset/360/air+quality

Les jeux de données complets ne sont pas versionnés ; le notebook les télécharge automatiquement.
