# EcoSense Smart

Plateforme d'analyse intelligente de mesures environnementales : prévision multivariée à court terme (1 à 24 h) de la
température, de la pression, de l'humidité et du vent, et détection d'alertes à partir de l'écart entre mesure et
prévision. Architecture en microservices (Spring Boot, Spring Cloud, RabbitMQ, Keycloak) autour de deux modèles de
deep learning (GRU retenu, Transformer), avec résilience, métriques et traçage distribué.

Projet du module **Microservices JEE & Deep Learning** — EMSI Marrakech, sujet 1.6 (SAI-4).
Auteurs : **Nouamane AABI**, **Achraf KARATI**. Licence : [MIT](LICENSE.txt). Version : **2.0**.

## Sommaire

[Architecture](#architecture) · [Prérequis et démarrage](#prérequis-et-démarrage) · [Comptes et URL](#comptes-de-démonstration-et-url) ·
[API](#api-rest) · [Événements](#événements-rabbitmq) · [Sécurité et rôles](#sécurité-et-rôles) ·
[Résilience, métriques, traçage](#résilience-métriques-et-traçage) · [Modèles](#modèles) · [Validation](#validation-de-bout-en-bout) ·
[Tests](#tests) · [Structure du dépôt](#structure-du-dépôt) · [Licence](#licence)

## Architecture

![Architecture globale](docs/conception/01_architecture_globale.png)

| Service | Technologie | Rôle |
|---|---|---|
| `observation-service` | Spring Boot | Import et exposition des mesures multi-capteurs, contrôle des plages et des valeurs manquantes |
| `prediction-service` | Spring Boot | Appel du service d'inférence (disjoncteur), archivage des prévisions par variable et horizon |
| `environment-alert-service` | Spring Boot | Règles d'alerte (seuils fixes, écart mesure/prévision, capteur figé), historique des alertes |
| `ai-inference` | Python, FastAPI | Chargement du GRU et du Transformer, prévision multivariée et latence |
| `frontend` | nginx, JavaScript, Chart.js | Tableau de bord : capteurs, tendances, prévisions, alertes, règles |
| `api-gateway` | Spring Cloud Gateway | Point d'entrée unique `/api/**`, JWT, routage `lb://`, CORS, `X-Correlation-Id`, `/api/platform/status` |
| `discovery-service` | Spring Cloud Netflix Eureka | Annuaire : les services (dont ai-inference) s'y enregistrent |
| `config-server` | Spring Cloud Config (natif) | Configuration externalisée, servie depuis `config-repo/` |
| `rabbitmq` | RabbitMQ 3.13 | Événements asynchrones entre services (échange `ecosense.events`, DLQ) |
| `keycloak` | Keycloak 25.0 (OAuth2 / OIDC) | Authentification, jetons JWT des utilisateurs et des services, rôles |
| `postgres` | PostgreSQL 16 | Persistance (une base par service) |
| `prometheus`, `grafana`, `zipkin` | profil compose `obs` | Métriques, tableau de bord, traces |

Les lectures de service à service passent par **OpenFeign** (résolues dans Eureka, jeton client credentials), les
notifications par **RabbitMQ** (Spring AMQP). Ordre de démarrage : postgres, rabbitmq, keycloak → discovery-service →
config-server → services (et ai-inference) → api-gateway → frontend.

## Prérequis et démarrage

Docker et Docker Compose (16 Go de mémoire recommandés avec le profil `obs`).

```bash
git clone https://github.com/achrafkt/Ecosense-Smart.git
cd Ecosense-Smart
cp .env.example .env                 # puis remplacer les valeurs « change-me-… » (PostgreSQL, RabbitMQ, Keycloak, Grafana)
docker compose up -d --build         # plateforme (13 conteneurs)
docker compose --profile obs up -d   # + Prometheus, Grafana, Zipkin
```

Pour le projet du sprint 3 : `docker compose -p ecosense-s3 up -d --build` (et `-p ecosense-s3 --profile obs`).
Repartir d'une base vide : `docker compose -p ecosense-s3 --profile obs down -v` (supprime uniquement les volumes du projet).

Tous les secrets sont dans `.env` (ignoré par git) ; `docker-compose.yml` n'en contient aucun et refuse de démarrer si
une variable manque. Les mots de passe RabbitMQ sont injectés au démarrage dans `rabbitmq/definitions.template.json`
(`rabbitmq/render-definitions.sh`), ceux des clients et comptes Keycloak dans `keycloak/realm-ecosense.json`.

Premier lancement : le démarrage complet prend quelques minutes (téléchargement de TensorFlow pour ai-inference,
chargement des modèles). Scénario de démonstration :

1. se connecter sur http://localhost:3000 (`admin` / `admin`) ;
2. onglet **Mesures** : importer `data/jena_test_avec_anomalies.csv` (capteur `JENA-01`) ;
3. onglet **Prévisions** : « Prévoir », « Comparer GRU / Transformer », puis le calcul en lot (réévaluation asynchrone des alertes) ;
4. onglets **Alertes** et **Règles** ; Grafana (http://localhost:3001) et Zipkin (http://localhost:9411) pour le suivi.

## Comptes de démonstration et URL

| Service | URL | Accès |
|---|---|---|
| Tableau de bord | http://localhost:3000 | `operateur` / `operateur` (lecture, prévision, acquittement) ; `admin` / `admin` (tout) |
| API (api-gateway) | http://localhost:8080/api/... | jeton Keycloak `Authorization: Bearer …` ; `GET /api/platform/status` public |
| Annuaire Eureka | http://localhost:8761 | sans authentification |
| Keycloak | http://localhost:8180 | console : `KEYCLOAK_ADMIN` / `KEYCLOAK_ADMIN_PASSWORD` du `.env` (royaume `ecosense`) |
| config-server | http://localhost:8888/{service}/{profil} | ex. `/prediction-service/docker` |
| RabbitMQ (management) | http://localhost:15672 | `ecosense-admin` / `RABBITMQ_ADMIN_PASSWORD` du `.env` ; AMQP 5672 |
| Prometheus *(profil obs)* | http://localhost:9090 | sans authentification |
| Grafana *(profil obs)* | http://localhost:3001 | `GRAFANA_ADMIN_USER` / `GRAFANA_ADMIN_PASSWORD` du `.env` ; tableau de bord « EcoSense Smart — plateforme » |
| Zipkin *(profil obs)* | http://localhost:9411 | sans authentification |
| PostgreSQL | localhost:5432 | `POSTGRES_USER` / `POSTGRES_PASSWORD` du `.env` |
| Swagger UI de chaque service | http://localhost:8081/swagger-ui.html (observation), :8082 (prediction), :8083 (alertes) | voir ci-dessous |

Les comptes `operateur` et `admin` ont les mots de passe du `.env` (`ECOSENSE_OPERATEUR_PASSWORD`, `ECOSENSE_ADMIN_PASSWORD`).

Les services métier et ai-inference ne publient aucun port vers l'hôte (ni leurs points de métriques) : pour afficher
leur Swagger UI ou les appeler directement, `cp docker-compose.override.yml.example docker-compose.override.yml` puis
`docker compose up -d` (ports 8081, 8082, 8083, 8000 ; Swagger : `/swagger-ui.html`, OpenAPI : `/v3/api-docs`).
Sans toucher à la plateforme, un relais éphémère suffit :
`docker run --rm -d --network ecosense-s3_default -p 18082:8082 alpine/socat tcp-listen:8082,fork,reuseaddr tcp-connect:prediction-service:8082`.

## API REST

Exposées par api-gateway (port 8080) ; toutes exigent `Authorization: Bearer <jeton Keycloak>` (droits : voir [Sécurité](#sécurité-et-rôles)).

| Méthode | Route | Service |
|---|---|---|
| POST | `/api/data/import` | observation-service |
| GET | `/api/observations`, `/api/observations/{id}`, `/api/capteurs` | observation-service |
| POST | `/api/predictions`, `/api/predictions/batch` | prediction-service |
| GET | `/api/predictions`, `/api/predictions/{id}`, `/api/predictions/values` | prediction-service |
| GET, PUT | `/api/alerts/**`, `/api/rules/**` | environment-alert-service |
| GET | `/api/platform/status` | passerelle (public) : services, rabbitmq, keycloak et, si le profil `obs` est actif, prometheus, grafana, zipkin |

Appels internes, refusés par la passerelle (403) : `POST /api/alerts/evaluate`, `POST /api/alerts/reevaluate`
(conservés pour un usage manuel ; le flux normal passe par RabbitMQ) et `POST /predict`, `POST /predict/batch`
(ai-inference). Erreurs au format `ProblemDetail` (RFC 9457) : 404 capteur inconnu, 422 entrée refusée par le modèle,
**503** dépendance indisponible ou disjoncteur ouvert.

## Événements (RabbitMQ)

Enveloppe commune `EventEnvelope` : `eventId` (UUID), `type`, `version` (1), `occurredAt`, `source`, `traceId`
(`X-Correlation-Id` de la passerelle), `payload` ; JSON, messages persistants, publiés **après commit**.

| Type (clé de routage) | Émetteur | Payload | Consommateur |
|---|---|---|---|
| `observation.validated` | observation-service, après un import | `capteurCode`, `importId`, `observations` (≤ 500) | `alert.observations.q` : évaluation des règles |
| `prediction.created` | prediction-service, prévision à la demande | `previsionId`, `capteurCode`, `modele`, `dateEmission`, `latenceTotaleMs` | — |
| `prediction.batch.completed` | prediction-service, après un lot | `capteurCode`, `modele`, `debut`, `fin`, `nbPrevisions` | `alert.predictions.q` : réévaluation asynchrone (GRU) |
| `alert.raised`, `alert.acknowledged` | environment-alert-service | l'alerte (`AlerteDto`) | `notification.q` (futur service de notification ; bornée à 10 000 messages, `drop-head`) |

Topologie déclarée par Spring AMQP : échange topic `ecosense.events`, échange direct `ecosense.dlx` ; chaque file
consommée a sa `<file>.dlq`. Consommateurs : 3 tentatives (1 s puis 2 s), puis rejet vers la DLQ ; un message rejoué
ne recrée pas d'alerte (contrainte d'unicité `uk_alerte`). Un utilisateur RabbitMQ par service
(`rabbitmq/definitions.json`, généré par `rabbitmq/generate_definitions.py`).

## Sécurité et rôles

Royaume `ecosense` (`keycloak/realm-ecosense.json`, importé au démarrage ; stockage `dev-file` : le fichier versionné
fait foi et il est réimporté à chaque recréation du conteneur). Jetons d'accès JWT RS256 de 5 min, rôles dans
`realm_access.roles`, **audience `ecosense-api`** ajoutée à chaque jeton par un mapper d'audience ; émetteur unique
`http://localhost:8180/realms/ecosense` pour le navigateur comme pour les conteneurs (`KC_HOSTNAME` +
`KC_HOSTNAME_BACKCHANNEL_DYNAMIC`). Page de connexion en français.

| Rôle | Droits |
|---|---|
| `OPERATEUR` | GET mesures, capteurs, prévisions, valeurs, alertes, stats, règles ; `POST /api/predictions` ; `PUT /api/alerts/{id}/ack` |
| `ADMIN` (composite, inclut `OPERATEUR`) | en plus : `POST /api/data/import`, `GET /api/data/imports`, `POST /api/predictions/batch`, `PUT /api/rules/{id}`, `POST /api/rules/reload` |
| `SERVICE` | appels de service à service : lectures internes (`/api/observations`, `/api/predictions/values`), `POST /api/alerts/evaluate` et `/reevaluate`, ai-inference |

| Client | Type | Usage |
|---|---|---|
| `ecosense-dashboard` | public, Authorization Code + PKCE S256 | tableau de bord (keycloak-js 25.0.6 servi par nginx) ; redirection `http://localhost:3000/*` |
| `ecosense-services` | confidentiel, client credentials (rôle `SERVICE`) | appels OpenFeign (intercepteur, jeton en cache jusqu'à 60 s de son expiration) |
| `ecosense-validation` | confidentiel, client credentials (`ADMIN`, `SERVICE`) | `scripts/validation_plateforme.py` |

Contrôles : **api-gateway** est un resource server JWT (signature par JWKS, émetteur, **audience**, expiration) : 401
sans jeton ou jeton invalide, 403 si le rôle manque, `/api/platform/status` public ; le jeton validé est relayé aux
services. Chaque **service Spring** revérifie le jeton (même émetteur et même audience) et applique la même matrice par
`@PreAuthorize`. **ai-inference** vérifie le jeton (PyJWT + JWKS, émetteur, audience) et exige `SERVICE`
(`AUTH_ENABLED=true` en docker) ; `/health` reste public. `ecosense.security.enabled=false` désactive les contrôles des
services Spring (tests existants, sans Keycloak). Aucune ressource externe n'est chargée par le navigateur (keycloak-js
et Chart.js sont servis localement par nginx).

Les points de métriques (`/actuator/prometheus`, `/metrics`, `rabbitmq:15692`) sont **sans jeton mais internes** : aucun
port n'est publié vers l'hôte (l'actuator de la passerelle écoute sur le port de management 8090, non publié).
Jeton d'un utilisateur en ligne de commande (flux PKCE, sans navigateur) :
`python scripts/jeton_utilisateur.py operateur <mot de passe>`.

## Résilience, métriques et traçage

**Resilience4j.** Appels de prediction-service vers ai-inference : disjoncteur `aiInference` (fenêtre de 20 appels,
seuil de 50 %, 30 s ouvert, 3 appels en half-open). Disjoncteur ouvert ou ai-inference arrêté : **503 `ProblemDetail`
immédiat** ; un 422 du modèle n'est pas une panne. Nouvelles tentatives (2, backoff exponentiel 500 ms puis 1 s)
uniquement sur les **GET** (observations, valeurs prévues), jamais sur les POST. Si les prévisions sont indisponibles,
environment-alert-service applique les trois autres règles et journalise `WARN règle ECART omise`. État exposé par
`/actuator/health` et `/actuator/circuitbreakers` (réseau interne).

**Métriques (Prometheus).** `/actuator/prometheus` sur les quatre applications Spring (étiquette `application`),
`/metrics` sur ai-inference (prometheus-fastapi-instrumentator). Métriques métier : timer `ecosense.prediction.latency`
(`modele`, `source`), compteur `ecosense.alerts.created` (`type`, `severite`, `variable`), compteur
`ecosense.observations.imported` (`statut`), histogramme `ecosense_model_latency_seconds` (ai-inference). Prometheus
(profil `obs`) collecte les services, la passerelle (`api-gateway:8090`), ai-inference et `rabbitmq:15692` (dont la
profondeur de chaque file). Grafana provisionne la source de données et le tableau de bord « EcoSense Smart — plateforme » :
latence p50/p95 par route, latence du modèle, prévisions par minute, alertes par type, profondeur des files
RabbitMQ, état des disjoncteurs.

**Traçage (Zipkin).** Micrometer Tracing (Brave), échantillonnage 100 %, propagation W3C (`traceparent`) sur HTTP
(passerelle, OpenFeign) et sur AMQP (`observation-enabled` sur le template et le listener) ; `traceId` et `spanId` dans
chaque ligne de journal. ai-inference reprend `traceparent` et envoie son propre span à Zipkin
(`ai-inference/app/tracing.py`) : une prévision donne une trace passerelle → prediction-service → observation-service →
ai-inference.

## Modèles

Comparaison de quatre modèles sur Jena Climate (2009–2016, pas horaire), découpage chronologique 70/15/15 :

| Modèle | RMSE normalisé (test) | Gain vs naïf | Taille | Latence (1 éch.) |
|---|---|---|---|---|
| **GRU (retenu)** | **0,490** | **24,5 %** | 279 Ko | 2,2 ms |
| Transformer compact | 0,500 | 23,0 % | 262 Ko | 2,0 ms |
| XGBoost | 0,501 | 22,9 % | 33,9 Mo | 2,3 ms |
| Naïf (persistance / saisonnier 24 h) | 0,649 | — | — | 0,03 ms |

Le notebook complet et reproductible est dans `notebooks/`.

## Validation de bout en bout

Sur une base vide, stack complète avec le profil `obs`, une fois les conteneurs healthy :

```bash
docker compose -p ecosense-s3 --profile obs down -v
docker compose -p ecosense-s3 --profile obs up -d --build
python scripts/validation_plateforme.py            # bibliothèque standard uniquement
```

Le script passe par la passerelle (http://localhost:8080) avec un jeton Keycloak (client credentials
`ecosense-validation`, renouvelé avant expiration), enchaîne import, prévisions en lot, détection, latence de bout en
bout (200 appels après 20 appels de chauffe), idempotence et DLQ, contrôles 401/403/200, observabilité (cibles
Prometheus, panneaux Grafana, trace Zipkin) et **test de panne** (arrêt d'ai-inference), puis écrit
`docs/resultats_v3/validation_plateforme_finale.json`.

Résultats de la passe finale (21 décembre 2026, base vide, `validation_plateforme_finale.json`, `conforme: true`) :

| Contrôle | Résultat |
|---|---|
| Import de `jena_test_avec_anomalies.csv` | 10 519 lignes importées sur 10 520 (1 rejetée : kelvin ; 75 incomplètes), 9,1 s |
| Prévisions GRU en lot | 10 234 prévisions (214 fenêtres ignorées), 32 s, réévaluation des alertes asynchrone |
| Alertes | 336 (331 écart de prévision, 5 capteur figé), 29,8 pour 1 000 h hors anomalies injectées |
| Détection des anomalies injectées | pics de température 10/10, pics d'humidité 5/5, pression figée 5/5 (détectée en 4 h), kelvin rejeté |
| Latence de bout en bout `POST /api/predictions` | médiane 120 ms, p95 192 ms sur 200 appels réussis après 20 de chauffe (CPU, 6 appels 422 écartés) ; modèle : médiane 4,0 ms, p95 6,4 ms |
| Sécurité | 14 contrôles 401 / 403 / 200 conformes |
| RabbitMQ | idempotence (336 alertes avant et après rejeu), message invalide en DLQ après 3 tentatives (9,5 s) |
| Observabilité | 7 cibles Prometheus UP, 6 panneaux Grafana alimentés, trace Zipkin complète passerelle → prediction → observation → ai-inference |
| Panne d'ai-inference | 10 échecs (~2 s chacun) puis disjoncteur ouvert : 503 en 31 ms en médiane (max 53 ms) sur 20 appels ; import et consultations toujours en 200/201 ; premier 201 32 s après le redémarrage, disjoncteur refermé |

La latence a été mesurée sur un poste de développement non dédié (autres applications ouvertes) : à lire comme un ordre de grandeur.

Résultats des sprints précédents, conservés : `docs/resultats_v3/validation_plateforme_securite.json` (3.3),
`validation_plateforme_rabbitmq.json` (3.2), `docs/resultats_v2/validation_plateforme_passerelle.json` (3.1) et
`validation_plateforme.json`. Captures d'écran (français) : `docs/captures/`.

## Tests

```bash
mvn -q clean verify                                   # tous les modules Java (Testcontainers RabbitMQ si Docker est disponible)
cd ai-inference && python -m pytest -q                # inférence, sécurité (JWT, audience), traçage, métriques
node scripts/test_tableau_de_bord.mjs docs/captures   # tableau de bord dans Chrome headless (fr-FR) : operateur puis admin
node scripts/captures_plateforme.mjs                  # captures Keycloak, Eureka, RabbitMQ, Grafana, Zipkin, Swagger
```

## Structure du dépôt

```
Ecosense-Smart/
├── notebooks/                  # comparaison des modèles (étape 1)
├── ai-inference/               # FastAPI + modèles (gru.keras, transformer.keras, preprocessing.json), sécurité, métriques, traçage
├── discovery-service/          # Eureka Server (8761)
├── config-server/              # Spring Cloud Config Server (8888)
├── config-repo/                # configuration externalisée (<service>.yml, <service>-docker.yml)
├── api-gateway/                # Spring Cloud Gateway (8080), JWT, état de la plateforme
├── observation-service/        # Spring Boot
├── prediction-service/         # Spring Boot (disjoncteur aiInference)
├── environment-alert-service/  # Spring Boot (alert_thresholds.json)
├── frontend/                   # tableau de bord (nginx, keycloak-js et Chart.js locaux dans vendor/)
├── keycloak/                   # realm-ecosense.json (rôles, utilisateurs, clients OAuth2, audience)
├── rabbitmq/                   # rabbitmq.conf, enabled_plugins, definitions.template.json
├── observability/              # prometheus.yml, provisionnement et tableau de bord Grafana (profil obs)
├── scripts/                    # validation_plateforme.py, tests Chrome, captures, jeton_utilisateur.py
├── data/                       # extraits de test (Jena)
├── docs/                       # article, conception (architecture, diagrammes), résultats, captures, feuille de route
├── docker-compose.yml          # plateforme + profil obs
├── .env.example                # modèle des secrets
└── LICENSE.txt                 # MIT
```

## Licence

[MIT](LICENSE.txt) — © 2026 Achraf Karati.

Données : Jena Climate — Max Planck Institute for Biogeochemistry (https://www.bgc-jena.mpg.de/wetter/) ;
UCI Air Quality (https://archive.ics.uci.edu/dataset/360/air+quality). Les jeux de données complets ne sont pas
versionnés ; le notebook les télécharge automatiquement.
