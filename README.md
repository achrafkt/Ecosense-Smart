<div align="center">

<img src="docs/conception/source_LaTeX/img/logo_projet.png" alt="Logo EcoSense Smart" width="480">

# EcoSense Smart

**Plateforme microservices de prévision environnementale multivariée (GRU) et de détection d'anomalies.**

[![Java 17](https://img.shields.io/badge/Java-17-007396?logo=openjdk&logoColor=white)](https://openjdk.org/projects/jdk/17/)
[![Spring Boot 3.3](https://img.shields.io/badge/Spring%20Boot-3.3-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Spring Cloud 2023.0](https://img.shields.io/badge/Spring%20Cloud-2023.0-6DB33F?logo=spring&logoColor=white)](https://spring.io/projects/spring-cloud)
[![Python 3](https://img.shields.io/badge/Python-3-3776AB?logo=python&logoColor=white)](https://www.python.org/)
[![FastAPI](https://img.shields.io/badge/FastAPI-009688?logo=fastapi&logoColor=white)](https://fastapi.tiangolo.com/)
[![TensorFlow/Keras](https://img.shields.io/badge/TensorFlow-Keras-FF6F00?logo=tensorflow&logoColor=white)](https://keras.io/)
[![PostgreSQL 16](https://img.shields.io/badge/PostgreSQL-16-4169E1?logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![RabbitMQ 3.13](https://img.shields.io/badge/RabbitMQ-3.13-FF6600?logo=rabbitmq&logoColor=white)](https://www.rabbitmq.com/)
[![Keycloak 25](https://img.shields.io/badge/Keycloak-25-4D4D4D?logo=keycloak&logoColor=white)](https://www.keycloak.org/)
[![Docker Compose](https://img.shields.io/badge/Docker-Compose-2496ED?logo=docker&logoColor=white)](docker-compose.yml)
[![Licence MIT](https://img.shields.io/badge/licence-MIT-green)](LICENSE.txt)
[![Version v2.0](https://img.shields.io/badge/version-v2.0-blue)](https://github.com/achrafkt/Ecosense-Smart/releases/tag/v2.0)
[![Tests](https://img.shields.io/badge/tests-91%20Java%20%2B%2026%20Python-brightgreen)](#validation)

[Démarrage](#demarrage) · [Architecture](#architecture) · [Captures](#captures) · [Deep Learning](#deep-learning) · [API](#api) · [Résultats](#resultats)

</div>

---

<a id="apercu"></a>
## 🌿 Aperçu en 30 secondes

- **Importe** des mesures météo multi-capteurs (CSV), contrôle les plages physiques et les valeurs manquantes.
- **Prévoit** température, pression, humidité et vent à 1, 3, 6, 12 et 24 h avec un **GRU** (comparé à un Transformer, XGBoost, Ridge et deux références naïves).
- **Détecte** les anomalies (pics, capteur figé, écart mesure/prévision) et génère des **alertes** avec règles configurables.
- **Communique** par événements **RabbitMQ** (retry, DLQ, idempotence) et par **OpenFeign** découvert via Eureka.
- **Sécurise** tout par **Keycloak** (OAuth2/OIDC, PKCE, JWT, rôles OPERATEUR / ADMIN / SERVICE).
- **Observe** la plateforme : disjoncteur Resilience4j, métriques Prometheus, tableau de bord Grafana, traces Zipkin.

<img src="docs/captures/admin-previsions.png" alt="Tableau de bord, onglet Prévisions (admin)" width="100%">

<a id="sommaire"></a>
### Sommaire

1. [Résultats clés](#resultats)
2. [Architecture](#architecture)
3. [Fonctionnement](#fonctionnement)
4. [Captures d'écran](#captures)
5. [Deep Learning](#deep-learning)
6. [Démarrage rapide](#demarrage)
7. [Accès](#acces)
8. [API](#api)
9. [Sécurité, résilience, observabilité](#securite)
10. [Validation et tests](#validation)
11. [Structure du dépôt](#structure)
12. [Feuille de route](#feuille-de-route)
13. [Documentation](#documentation)
14. [Auteurs et licence](#auteurs)

---

<a id="resultats"></a>
## 📊 Résultats clés

| | Indicateur | Valeur |
|---|---|---|
| 🧠 **Deep Learning** | nRMSE de test du GRU | **0,4929** |
| | Gain vs persistance / vs meilleur naïf | **−31 %** / **−24 %** |
| | 5 graines (GRU) | 0,4919 ± 0,0007 |
| | Taille du modèle · inférence (médiane, plateforme) | 279 Ko · 4 ms |
| 🏗️ **Plateforme** | Import de `jena_test_avec_anomalies.csv` | **10 519 / 10 520** lignes |
| | Prévisions GRU en lot | **10 234** en 32 s |
| | Alertes générées | **336** |
| | Détection des anomalies injectées | pics de température **10/10** · pics d'humidité **5/5** · pression figée **5/5** |
| | Latence `POST /api/predictions` (200 appels, CPU) | médiane **120 ms** · p95 **192 ms** |
| | Contrôles d'accès 401 / 403 / 200 | **14** conformes |
| | Panne d'ai-inference | **503 en 31 ms** (médiane) après ouverture du disjoncteur |

<sub>Source : [validation_plateforme_finale.json](docs/resultats_v3/validation_plateforme_finale.json) (21 décembre 2026, base vide) et [resultats_globaux.csv](docs/resultats_v2/resultats_globaux.csv). Latence mesurée sur un poste non dédié : ordre de grandeur.</sub>

---

<a id="architecture"></a>
## 🏛️ Architecture

![Architecture globale](docs/conception/01_architecture_globale.png)

```mermaid
flowchart LR
    NAV["Navigateur<br/>tableau de bord"] --> GW["API Gateway<br/>8080"]
    NAV -. "connexion PKCE" .-> KC["Keycloak<br/>8180"]
    GW --> OBS["observation-service"]
    GW --> PRED["prediction-service"]
    GW --> ALR["environment-alert-service"]
    PRED --> AI["ai-inference<br/>FastAPI + GRU"]
    PRED -- "OpenFeign" --> OBS
    ALR -- "OpenFeign" --> PRED
    OBS --> DB1[("obs_db")]
    PRED --> DB2[("pred_db")]
    ALR --> DB3[("alert_db")]
    OBS -- "evenements" --> MQ{{"RabbitMQ"}}
    PRED -- "evenements" --> MQ
    MQ --> ALR
    ALR -- "evenements" --> MQ
    EU["Eureka<br/>8761"] -.- GW
    CFG["Config Server<br/>8888"] -.- PRED
    PRED -. "metriques et traces" .-> MON["Prometheus, Grafana, Zipkin"]
```

| Composant | Rôle | Technologie | Port |
|---|---|---|---|
| `frontend` | Tableau de bord (mesures, prévisions, alertes, règles) | nginx, JavaScript, Chart.js | 3000 |
| `api-gateway` | Point d'entrée unique `/api/**`, JWT, routage, CORS, `X-Correlation-Id` | Spring Cloud Gateway | 8080 |
| `observation-service` | Import et exposition des mesures, contrôle des plages | Spring Boot | interne |
| `prediction-service` | Appel du modèle (disjoncteur), archivage des prévisions | Spring Boot, Resilience4j | interne |
| `environment-alert-service` | Règles d'alerte, historique, acquittement | Spring Boot | interne |
| `ai-inference` | Prévision multivariée GRU / Transformer | Python, FastAPI, TensorFlow | interne |
| `discovery-service` | Annuaire des services | Eureka | 8761 |
| `config-server` | Configuration externalisée (`config-repo/`) | Spring Cloud Config | 8888 |
| `rabbitmq` | Événements asynchrones, DLQ | RabbitMQ 3.13 | 5672 · 15672 |
| `keycloak` | Authentification, JWT, rôles | Keycloak 25 | 8180 |
| `postgres` | Une base par service | PostgreSQL 16 | 5432 |
| `prometheus` · `grafana` · `zipkin` | Métriques, tableau de bord, traces (profil `obs`) | Prometheus, Grafana, Zipkin | 9090 · 3001 · 9411 |

---

<a id="fonctionnement"></a>
## ⚙️ Fonctionnement

### Prévision à la demande

```mermaid
sequenceDiagram
    actor U as Navigateur
    participant G as API Gateway
    participant P as prediction-service
    participant O as observation-service
    participant A as ai-inference
    participant D as pred_db
    participant Q as RabbitMQ
    U->>G: POST /api/predictions avec jeton JWT
    G->>G: verification JWT et role
    G->>P: requete relayee avec le jeton
    P->>O: GET observations des 72 dernieres heures
    O-->>P: 72 observations
    P->>A: POST /predict fenetre 72 h
    A-->>P: 20 valeurs prevues
    P->>D: archivage de la prevision
    P->>Q: publie prediction.created
    P-->>G: 201 Created
    G-->>U: 201 Created
```

### Flux d'événements

```mermaid
flowchart LR
    OBS["observation-service"] -- "observation.validated" --> EX{{"ecosense.events<br/>echange topic"}}
    PRED["prediction-service"] -- "prediction.batch.completed" --> EX
    EX --> Q1["alert.observations.q"]
    EX --> Q2["alert.predictions.q"]
    Q1 --> ALR["environment-alert-service"]
    Q2 --> ALR
    ALR -- "alert.raised<br/>alert.acknowledged" --> EX
    EX --> NQ["notification.q"]
    ALR -. "echec apres 3 tentatives" .-> DLQ["file .dlq<br/>echange ecosense.dlx"]
```

| Clé de routage | Producteur | Consommateur | Contenu |
|---|---|---|---|
| `observation.validated` | observation-service (après import) | `alert.observations.q` → alertes | `capteurCode`, `importId`, `observations` (≤ 500) |
| `prediction.created` | prediction-service (à la demande) | — | `previsionId`, `capteurCode`, `modele`, `latenceTotaleMs` |
| `prediction.batch.completed` | prediction-service (après un lot) | `alert.predictions.q` → réévaluation | `capteurCode`, `modele`, `debut`, `fin`, `nbPrevisions` |
| `alert.raised` · `alert.acknowledged` | environment-alert-service | `notification.q` (10 000 messages max) | l'alerte (`AlerteDto`) |

Enveloppe commune : `eventId`, `type`, `version`, `occurredAt`, `source`, `traceId`, `payload` ; messages persistants publiés **après commit**.

---

<a id="captures"></a>
## 🖼️ Captures d'écran

<table>
  <tr>
    <td width="50%"><img src="docs/captures/admin-mesures.png" alt="Mesures" width="100%"><br><sub><b>Tableau de bord : Mesures</b> (admin)</sub></td>
    <td width="50%"><img src="docs/captures/admin-previsions.png" alt="Prévisions" width="100%"><br><sub><b>Tableau de bord : Prévisions</b> (admin)</sub></td>
  </tr>
  <tr>
    <td><img src="docs/captures/admin-alertes.png" alt="Alertes" width="100%"><br><sub><b>Tableau de bord : Alertes</b> (admin)</sub></td>
    <td><img src="docs/captures/admin-regles.png" alt="Règles" width="100%"><br><sub><b>Tableau de bord : Règles</b> (admin)</sub></td>
  </tr>
  <tr>
    <td><img src="docs/captures/operateur-previsions.png" alt="Vue opérateur" width="100%"><br><sub><b>Vue opérateur</b> : droits restreints, boutons d'administration masqués</sub></td>
    <td><img src="docs/captures/keycloak-connexion.png" alt="Connexion Keycloak" width="100%"><br><sub><b>Connexion Keycloak</b> (OAuth2 / OIDC, PKCE)</sub></td>
  </tr>
  <tr>
    <td><img src="docs/captures/eureka.png" alt="Eureka" width="100%"><br><sub><b>Eureka</b> : services enregistrés</sub></td>
    <td><img src="docs/captures/rabbitmq-echanges.png" alt="RabbitMQ échanges" width="100%"><br><sub><b>RabbitMQ</b> : échanges</sub></td>
  </tr>
  <tr>
    <td><img src="docs/captures/rabbitmq-files.png" alt="RabbitMQ files" width="100%"><br><sub><b>RabbitMQ</b> : files et DLQ</sub></td>
    <td><img src="docs/captures/grafana-tableau-de-bord.png" alt="Grafana" width="100%"><br><sub><b>Grafana</b> : tableau de bord de la plateforme</sub></td>
  </tr>
  <tr>
    <td><img src="docs/captures/zipkin-trace.png" alt="Trace Zipkin" width="100%"><br><sub><b>Zipkin</b> : trace passerelle → prediction → observation → ai-inference</sub></td>
    <td><img src="docs/captures/swagger-prediction-service.png" alt="Swagger" width="100%"><br><sub><b>Swagger UI</b> : prediction-service</sub></td>
  </tr>
</table>

---

<a id="deep-learning"></a>
## 🧠 Deep Learning, en bref

| | |
|---|---|
| **Problème** | fenêtre de **72 h × 16 variables** → **4 cibles × 5 horizons = 20 sorties** (T, p, rh, wv à 1, 3, 6, 12, 24 h) |
| **Données** | Jena Climate 2009–2016 (420 551 mesures à 10 min, 70 128 heures) |
| **Protocole causal** | moyenne horaire en fin d'heure · report de la dernière valeur limité à 3 h · découpage chronologique 70 / 15 / 15 |

| Modèle | nRMSE validation | nRMSE test |
|---|---|---|
| Persistance | 0,7326 | 0,7167 |
| Saisonnière 24 h | 0,8006 | 0,8226 |
| Meilleur naïf | 0,6448 | 0,6497 |
| Ridge | 0,4952 | 0,5015 |
| XGBoost | 0,4917 | 0,4996 |
| Transformer | 0,4924 | 0,4990 |
| **GRU (retenu)** | **0,4831** | **0,4929** |

Le GRU bat le Transformer, XGBoost et Ridge avec une probabilité de 99 % ou plus (bootstrap par blocs, [bootstrap.csv](docs/resultats_v2/bootstrap.csv)).

<table>
  <tr>
    <td width="50%"><img src="docs/resultats_v2/figures/02_mae_by_horizon.png" alt="MAE par horizon" width="100%"><br><sub><b>MAE par horizon</b></sub></td>
    <td width="50%"><img src="docs/resultats_v2/figures/03_learning_curves.png" alt="Courbes d'apprentissage" width="100%"><br><sub><b>Courbes d'apprentissage</b></sub></td>
  </tr>
  <tr>
    <td><img src="docs/resultats_v2/figures/05_bootstrap.png" alt="Bootstrap" width="100%"><br><sub><b>Bootstrap par blocs</b> : écarts entre modèles</sub></td>
    <td><img src="docs/resultats_v2/figures/10_anomaly_recall.png" alt="Détection d'anomalies" width="100%"><br><sub><b>Détection d'anomalies</b> : rappel par règle</sub></td>
  </tr>
</table>

📓 Notebook reproductible : [notebooks/EcoSense_Notebook_v2.ipynb](notebooks/EcoSense_Notebook_v2.ipynb) · 📄 Article : [EcoSense_Smart_Article.pdf](docs/article/EcoSense_Smart_Article.pdf)

---

<a id="demarrage"></a>
## 🚀 Démarrage rapide

**Prérequis** : Docker Desktop (Docker Compose inclus) et **8 à 16 Go de RAM** (16 Go recommandés avec le profil `obs`). Le premier lancement prend quelques minutes (TensorFlow, chargement des modèles).

```bash
git clone https://github.com/achrafkt/Ecosense-Smart.git
cd Ecosense-Smart
cp .env.example .env                                   # secrets locaux (ignoré par git)
docker compose -p ecosense-s3 up -d --build            # plateforme
docker compose -p ecosense-s3 --profile obs up -d --build   # option : + Prometheus, Grafana, Zipkin
```

<details>
<summary>Commandes avancées</summary>

```bash
# Repartir d'une base vide (supprime uniquement les volumes du projet ecosense-s3)
docker compose -p ecosense-s3 --profile obs down -v

# Publier les ports des services métier (Swagger UI : 8081, 8082, 8083 ; ai-inference : 8000)
cp docker-compose.override.yml.example docker-compose.override.yml
docker compose -p ecosense-s3 up -d

# Jeton d'un utilisateur en ligne de commande (flux PKCE, sans navigateur)
python scripts/jeton_utilisateur.py operateur <mot de passe>
```

`docker-compose.yml` ne contient aucun secret et refuse de démarrer si une variable du `.env` manque.

</details>

### Scénario de démo en 5 étapes

| # | Étape | Où |
|---|---|---|
| 1 | Se connecter en **admin** | http://localhost:3000 |
| 2 | Importer `data/jena_test_avec_anomalies.csv` (capteur `JENA-01`) | onglet **Mesures** |
| 3 | **Prévoir**, **Comparer** GRU / Transformer, puis calculer un **Lot** | onglet **Prévisions** |
| 4 | Consulter les alertes générées et les règles | onglets **Alertes** et **Règles** |
| 5 | Suivre métriques et traces | Grafana (3001) et Zipkin (9411), profil `obs` |

---

<a id="acces"></a>
## 🔗 Accès

| Service | URL | Identifiants |
|---|---|---|
| Tableau de bord | http://localhost:3000 | `admin` / `admin` · `operateur` / `operateur` |
| API Gateway | http://localhost:8080 | jeton Keycloak (`/api/platform/status` public) |
| Eureka | http://localhost:8761 | aucun |
| Keycloak | http://localhost:8180 | `KEYCLOAK_ADMIN` du `.env` |
| RabbitMQ | http://localhost:15672 | `ecosense-admin` / mot de passe du `.env` |
| Prometheus *(obs)* | http://localhost:9090 | aucun |
| Grafana *(obs)* | http://localhost:3001 | `GRAFANA_ADMIN_USER` du `.env` |
| Zipkin *(obs)* | http://localhost:9411 | aucun |
| Config Server | http://localhost:8888/prediction-service/docker | aucun |

> Les mots de passe d'infrastructure (PostgreSQL, RabbitMQ, Keycloak, Grafana) sont dans le fichier `.env`, créé depuis `.env.example`. Les comptes `admin` et `operateur` du tableau de bord sont des comptes de démonstration.

---

<a id="api"></a>
## 🔌 API

Toutes les routes passent par la passerelle (`http://localhost:8080`) avec `Authorization: Bearer <jeton>`.

| Méthode | Route | Rôle requis | Description |
|---|---|---|---|
| POST | `/api/predictions` | OPERATEUR | Prévision à la demande (201) |
| POST | `/api/predictions/batch` | ADMIN | Prévisions en lot sur une période |
| GET | `/api/alerts` | OPERATEUR | Liste des alertes |
| PUT | `/api/alerts/{id}/ack` | OPERATEUR | Acquitter une alerte |
| POST | `/api/data/import` | ADMIN | Importer un CSV de mesures |
| GET | `/api/platform/status` | public | État des services et de l'infrastructure |

<details>
<summary>Liste complète des routes</summary>

| Méthode | Route | Rôle requis | Description |
|---|---|---|---|
| POST | `/api/data/import` | ADMIN | Import de mesures |
| GET | `/api/data/imports` | ADMIN | Historique des imports |
| GET | `/api/observations`, `/api/observations/{id}` | OPERATEUR | Mesures |
| GET | `/api/capteurs` | OPERATEUR | Capteurs |
| POST | `/api/predictions` | OPERATEUR | Prévision à la demande |
| POST | `/api/predictions/batch` | ADMIN | Prévisions en lot |
| GET | `/api/predictions`, `/api/predictions/{id}` | OPERATEUR | Prévisions archivées |
| GET | `/api/predictions/values` | OPERATEUR | Valeurs prévues par variable et horizon |
| GET | `/api/alerts`, `/api/alerts/stats` | OPERATEUR | Alertes et statistiques |
| PUT | `/api/alerts/{id}/ack` | OPERATEUR | Acquittement |
| GET | `/api/rules` | OPERATEUR | Règles d'alerte |
| PUT | `/api/rules/{id}` | ADMIN | Modifier une règle |
| POST | `/api/rules/reload` | ADMIN | Recharger les règles |
| GET | `/api/platform/status` | public | État de la plateforme |

Appels internes, refusés par la passerelle (403) : `POST /api/alerts/evaluate`, `POST /api/alerts/reevaluate`, `POST /predict`, `POST /predict/batch`.
Erreurs au format `ProblemDetail` (RFC 9457) : 404 capteur inconnu, 422 entrée refusée par le modèle, **503** dépendance indisponible ou disjoncteur ouvert.

</details>

**Swagger UI** (après activation du fichier `docker-compose.override.yml`, voir [commandes avancées](#demarrage)) :
[observation-service](http://localhost:8081/swagger-ui.html) · [prediction-service](http://localhost:8082/swagger-ui.html) · [environment-alert-service](http://localhost:8083/swagger-ui.html)

---

<a id="securite"></a>
## 🛡️ Sécurité, résilience, observabilité

### Sécurité

- **Keycloak 25** : OAuth2 / OIDC, Authorization Code + **PKCE S256** pour le tableau de bord, client credentials pour les services.
- **JWT RS256** (5 min, audience `ecosense-api`) vérifié **à la passerelle et dans chaque service** (Spring et ai-inference).
- 401 sans jeton, 403 si le rôle manque ; aucune ressource externe chargée par le navigateur.

| Rôle | Droits |
|---|---|
| `OPERATEUR` | Lecture (mesures, prévisions, alertes, règles), prévision à la demande, acquittement |
| `ADMIN` | Tout `OPERATEUR` + import, lot, modification des règles |
| `SERVICE` | Appels de service à service (OpenFeign, évaluation des alertes, ai-inference) |

### Résilience

- **Resilience4j** : disjoncteur `aiInference` (20 appels, seuil 50 %, 30 s ouvert) → **503 immédiat** quand le modèle est indisponible.
- **Retry** (2 tentatives, backoff exponentiel) sur les **GET** uniquement, jamais sur les POST.
- **Mode dégradé** : sans prévisions, les alertes appliquent les autres règles et journalisent `règle ECART omise`.
- **DLQ** après 3 tentatives et **idempotence** par contrainte d'unicité (`uk_alerte`) : un message rejoué ne recrée pas d'alerte.

### Observabilité

- **Métriques métier** : `ecosense.prediction.latency`, `ecosense.alerts.created`, `ecosense.observations.imported`.
- **Grafana** : tableau de bord de 6 panneaux (latence p50/p95, modèle, prévisions, alertes, files RabbitMQ, disjoncteurs).
- **Traçage W3C** (`traceparent`) sur HTTP et AMQP, 100 % d'échantillonnage, `traceId` dans chaque ligne de journal.

---

<a id="validation"></a>
## ✅ Validation et tests

```bash
mvn -q clean verify                                    # 91 tests Java (Testcontainers RabbitMQ si Docker est disponible)
cd ai-inference && python -m pytest -q                 # 26 tests Python
python scripts/validation_plateforme.py                # validation de bout en bout (stack complète, profil obs)
```

Le script `validation_plateforme.py` passe par la passerelle avec un jeton Keycloak : import, lot, détection, latence, idempotence et DLQ, contrôles 401/403, observabilité et **test de panne**.

| Sprint | Résultats |
|---|---|
| v2 (3.1) | [validation_plateforme_passerelle.json](docs/resultats_v2/validation_plateforme_passerelle.json) · [validation_plateforme.json](docs/resultats_v2/validation_plateforme.json) |
| v3 (3.2 à 3.4) | [rabbitmq](docs/resultats_v3/validation_plateforme_rabbitmq.json) · [sécurité](docs/resultats_v3/validation_plateforme_securite.json) · [**finale**](docs/resultats_v3/validation_plateforme_finale.json) |

---

<a id="structure"></a>
## 📁 Structure du dépôt

<details>
<summary>Afficher l'arborescence</summary>

```
Ecosense-Smart/
├── ai-inference/               # FastAPI + modèles (gru.keras, transformer.keras), sécurité, métriques, traçage
├── api-gateway/                # Spring Cloud Gateway (8080), JWT, état de la plateforme
├── discovery-service/          # Eureka (8761)
├── config-server/              # Spring Cloud Config (8888)
├── config-repo/                # configuration externalisée
├── observation-service/        # import et exposition des mesures
├── prediction-service/         # prévisions, disjoncteur aiInference
├── environment-alert-service/  # règles et alertes
├── frontend/                   # tableau de bord (nginx, keycloak-js et Chart.js locaux)
├── keycloak/                   # royaume ecosense (rôles, utilisateurs, clients)
├── rabbitmq/                   # configuration et définitions
├── observability/              # Prometheus et Grafana (profil obs)
├── notebooks/                  # notebooks de comparaison des modèles (v1 et v2)
├── scripts/                    # validation, tests Chrome, captures, jeton utilisateur
├── data/                       # extraits Jena (dont jena_test_avec_anomalies.csv)
├── docs/                       # article, conception, captures, figures, résultats, feuille de route
├── docker-compose.yml          # plateforme + profil obs
├── .env.example                # modèle des secrets
└── LICENSE.txt                 # MIT
```

</details>

---

<a id="feuille-de-route"></a>
## 🗺️ Feuille de route

| Sprint | Contenu | Statut |
|---|---|---|
| 1 | Conception (rapport, diagrammes), notebook de comparaison des modèles, article (`v1.0-minimal`) | ✅ Terminé |
| 2 | Notebook v2 (protocole causal, graines, bootstrap), ai-inference, trois services Spring, tableau de bord, docker-compose | ✅ Terminé |
| 3.1 | Eureka, Config Server, API Gateway, OpenFeign | ✅ Terminé |
| 3.2 | RabbitMQ : événements, retry, DLQ, idempotence | ✅ Terminé |
| 3.3 | Sécurité : Keycloak, OAuth2/OIDC, JWT, rôles | ✅ Terminé |
| 3.4 | Résilience, observabilité, livraison **v2.0** | ✅ Terminé |

**Perspectives** : motif outbox, service de notification, détection de dérive, multi-stations, TLS.

---

<a id="documentation"></a>
## 📚 Documentation

| Document | Lien |
|---|---|
| Rapport de conception | [EcoSense_Rapport_Conception.pdf](docs/conception/EcoSense_Rapport_Conception.pdf) |
| Diagrammes UML | [docs/conception/diagrammes/](docs/conception/diagrammes) |
| Notebook v2 | [EcoSense_Notebook_v2.ipynb](notebooks/EcoSense_Notebook_v2.ipynb) |
| Article | [EcoSense_Smart_Article.pdf](docs/article/EcoSense_Smart_Article.pdf) |
| Feuille de route du sprint 3 | [ROADMAP_SPRINT3.md](docs/ROADMAP_SPRINT3.md) |

---

<a id="auteurs"></a>
## 👥 Auteurs, licence et remerciements

**Nouamane AABI** · **Achraf KARATI** — EMSI Marrakech, module *Microservices JEE & Deep Learning* (sujet 1.6, SAI-4).

Licence [MIT](LICENSE.txt).

**Remerciements** : données [Jena Climate](https://www.bgc-jena.mpg.de/wetter/), Max Planck Institute for Biogeochemistry.
