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
| `discovery-service` | Spring Cloud Netflix Eureka | Annuaire : les services (dont ai-inference) s'y enregistrent |
| `config-server` | Spring Cloud Config (native) | Configuration externalisée, servie depuis `config-repo/` |
| `api-gateway` | Spring Cloud Gateway | Point d'entrée unique `/api/**`, routage `lb://` via Eureka, CORS, `X-Correlation-Id` |

Les appels de service à service passent par **OpenFeign**, résolus par leur nom dans Eureka. Ordre de
démarrage : postgres → discovery-service → config-server → services (et ai-inference) → api-gateway → frontend.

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
docker compose up -d --build
```

| Service | URL |
|---|---|
| Tableau de bord | http://localhost:3000 |
| API (api-gateway) | http://localhost:8080/api/... |
| Annuaire Eureka | http://localhost:8761 |
| config-server | http://localhost:8888/{service}/{profil}, ex. `/prediction-service/docker` |
| PostgreSQL | localhost:5432 |

Les services métier et ai-inference ne publient plus de port vers l'hôte. Pour le débogage :
`cp docker-compose.override.yml.example docker-compose.override.yml` (ports 8081, 8082, 8083, 8000).
`mvn verify` à la racine construit et teste tous les modules Java.

## Scénario de démonstration

1. Importer les mesures : `POST /api/data/import` avec `data/jena_test_avec_anomalies.csv`.
2. Demander une prévision : `POST /api/predictions` (modèle `gru` ou `transformer`).
3. Consulter les alertes déclenchées dans le tableau de bord.

## Validation de bout en bout

Sur une base vide (`docker compose down -v` puis `docker compose up --build -d`), une fois les conteneurs healthy :

```bash
python scripts/validation_plateforme.py
```

Le script (bibliothèque standard uniquement) passe par la passerelle (http://localhost:8080), enchaîne import, prévisions en lot, détection et mesure de latence, puis écrit `docs/resultats_v2/validation_plateforme_passerelle.json` (résultats avant passerelle : `validation_plateforme.json`). Résultats via la passerelle :

| Étape | Résultat |
|---|---|
| Import de `jena_test_avec_anomalies.csv` | 10 519 lignes importées sur 10 520, 75 incomplètes, 1 rejetée (température en kelvins hors plage physique), en 7,7 s |
| Prévisions GRU en lot (oct. 2015 – déc. 2016) | 10 234 prévisions, 214 fenêtres ignorées (heures manquantes), en 33,2 s ; 331 alertes créées à la réévaluation |
| Pics de température injectés | 10/10 détectés |
| Pics d'humidité injectés | 5/5 détectés |
| Pression figée (capteur bloqué) | 5/5 détectées, délai de 4 h |
| Alertes par type | 331 `ECART_PREVISION`, 5 `CAPTEUR_FIGE` (336 au total) |
| Alertes hors anomalies injectées | 313 sur 10 519 h, soit 29,8 pour 1 000 h |
| Latence `POST /api/predictions` (50 appels, CPU) | bout en bout : médiane 93 ms, p95 140 ms ; modèle seul : médiane 3,4 ms, p95 5,8 ms |

## Contrats REST

Exposés par api-gateway (port 8080) :

| Méthode | Route | Service |
|---|---|---|
| POST | `/api/data/import` | observation-service |
| GET | `/api/observations`, `/api/observations/{id}`, `/api/capteurs` | observation-service |
| POST | `/api/predictions`, `/api/predictions/batch` | prediction-service |
| GET | `/api/predictions/{id}`, `/api/predictions/values` | prediction-service |
| GET, PUT | `/api/alerts/**`, `/api/rules/**` | environment-alert-service |

Appels internes, non exposés par la passerelle (404) : `POST /api/alerts/evaluate`, `POST /api/alerts/reevaluate`
(environment-alert-service) et `POST /predict`, `POST /predict/batch` (ai-inference).

## Structure

```
Ecosense-Smart/
├── notebooks/                  # comparaison des modèles (étape 1)
├── ai-inference/               # FastAPI + modèles (gru.keras, transformer.keras, preprocessing.json)
├── discovery-service/          # Eureka Server (8761)
├── config-server/              # Spring Cloud Config Server (8888)
├── config-repo/                # configuration externalisée (<service>.yml, <service>-docker.yml)
├── api-gateway/                # Spring Cloud Gateway (8080)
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
