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
| `rabbitmq` | RabbitMQ 3.13 (management, prometheus) | Événements asynchrones entre services (échange `ecosense.events`) |
| `keycloak` | Keycloak 25.0 (OAuth2 / OpenID Connect) | Authentification du tableau de bord, jetons JWT des utilisateurs et des services, rôles |

Les lectures de service à service passent par **OpenFeign**, résolues par leur nom dans Eureka ; les notifications
passent par **RabbitMQ** (Spring AMQP). Ordre de démarrage : postgres, rabbitmq, keycloak → discovery-service →
config-server → services (et ai-inference) → api-gateway → frontend. Toutes les API exigent un jeton **Keycloak**
(voir [Sécurité](#sécurité)).

### Sécurité

Royaume `ecosense` (`keycloak/realm-ecosense.json`, importé au démarrage ; stockage `dev-file` : le fichier versionné
fait foi et il est réimporté à chaque recréation du conteneur). Jetons d'accès JWT RS256 de 5 min, rôles dans
`realm_access.roles` ; émetteur unique `http://localhost:8180/realms/ecosense` pour le navigateur comme pour les
conteneurs (`KC_HOSTNAME` + `KC_HOSTNAME_BACKCHANNEL_DYNAMIC`).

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

Contrôles : **api-gateway** est un resource server JWT (signature par JWKS, émetteur, expiration) : 401 sans jeton
ou jeton invalide, 403 si le rôle manque, `/api/platform/status` public ; le jeton validé est relayé aux services.
Chaque **service Spring** revérifie le jeton et applique la même matrice par `@PreAuthorize` (actuator health et
prometheus restent publics sur le réseau interne ; les consommateurs RabbitMQ ne sont pas concernés). **ai-inference**
vérifie le jeton (PyJWT + JWKS) et exige `SERVICE` (`AUTH_ENABLED=true` en docker) ; `/health` reste public.
`ecosense.security.enabled=false` désactive les contrôles des services Spring (tests existants, sans Keycloak).
Comptes de démonstration : `operateur` / `operateur` et `admin` / `admin` (valeurs du `.env`).

### Événements (RabbitMQ)

Enveloppe commune `EventEnvelope` : `eventId` (UUID), `type`, `version` (1), `occurredAt`, `source`, `traceId`
(`X-Correlation-Id` de la passerelle), `payload` ; JSON, messages persistants, publiés **après commit**.

| Type (clé de routage) | Émetteur | Payload | Consommateur |
|---|---|---|---|
| `observation.validated` | observation-service, après un import | `capteurCode`, `importId`, `observations` (≤ 500) | `alert.observations.q` : évaluation des règles |
| `prediction.created` | prediction-service, prévision à la demande | `previsionId`, `capteurCode`, `modele`, `dateEmission`, `latenceTotaleMs` | — |
| `prediction.batch.completed` | prediction-service, après un lot | `capteurCode`, `modele`, `debut`, `fin`, `nbPrevisions` | `alert.predictions.q` : réévaluation asynchrone (GRU) |
| `alert.raised`, `alert.acknowledged` | environment-alert-service | l'alerte (`AlerteDto`) | `notification.q` (futur service de notification) |

Topologie déclarée par Spring AMQP : échange topic `ecosense.events`, échange direct `ecosense.dlx` ; chaque file
consommée a sa `<file>.dlq`. Consommateurs : 3 tentatives (1 s puis 2 s), puis rejet vers la DLQ ; un message rejoué
ne recrée pas d'alerte (contrainte d'unicité `uk_alerte`). Un utilisateur RabbitMQ par service
(`rabbitmq/definitions.json`, généré par `rabbitmq/generate_definitions.py`).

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
cp .env.example .env        # puis remplacer les valeurs « change-me-… » (secrets PostgreSQL, RabbitMQ, Keycloak)
docker compose -p ecosense-s3 up -d --build
```

Tous les secrets sont dans `.env` (ignoré par git) ; `docker-compose.yml` n'en contient aucun et refuse de démarrer
si une variable manque. Les mots de passe RabbitMQ sont injectés au démarrage dans `rabbitmq/definitions.template.json`
(`rabbitmq/render-definitions.sh`), ceux des clients et comptes Keycloak dans `keycloak/realm-ecosense.json`.

| Service | URL |
|---|---|
| Tableau de bord | http://localhost:3000 (connexion Keycloak : `operateur` ou `admin`) |
| Keycloak | http://localhost:8180 (console d'administration : `KEYCLOAK_ADMIN` du `.env`) ; santé : port de management 9000 (réseau interne) |
| API (api-gateway) | http://localhost:8080/api/... |
| Annuaire Eureka | http://localhost:8761 |
| config-server | http://localhost:8888/{service}/{profil}, ex. `/prediction-service/docker` |
| PostgreSQL | localhost:5432 |
| RabbitMQ (management) | http://localhost:15672 (`ecosense-admin` / `RABBITMQ_ADMIN_PASSWORD` du `.env`) ; AMQP 5672 ; métriques Prometheus http://localhost:15692/metrics |

Les services métier et ai-inference ne publient plus de port vers l'hôte. Pour le débogage :
`cp docker-compose.override.yml.example docker-compose.override.yml` (ports 8081, 8082, 8083, 8000).
`mvn verify` à la racine construit et teste tous les modules Java (tests d'intégration RabbitMQ par Testcontainers,
ignorés si Docker est indisponible).

## Scénario de démonstration

1. Importer les mesures : `POST /api/data/import` avec `data/jena_test_avec_anomalies.csv`.
2. Demander une prévision : `POST /api/predictions` (modèle `gru` ou `transformer`).
3. Consulter les alertes déclenchées dans le tableau de bord.

## Validation de bout en bout

Sur une base vide (`docker compose -p ecosense-s3 down -v` puis `docker compose -p ecosense-s3 up --build -d`),
une fois les conteneurs healthy :

```bash
python scripts/validation_plateforme.py
```

Le script (bibliothèque standard uniquement) passe par la passerelle (http://localhost:8080) avec un jeton Keycloak
(client credentials `ecosense-validation`, renouvelé avant expiration), enchaîne import, prévisions en lot, détection
et mesure de latence, attend la consommation des messages RabbitMQ (API de management), vérifie idempotence et DLQ,
contrôle les codes 401/403/200 selon le jeton, puis écrit `docs/resultats_v3/validation_plateforme_securite.json`
(sprints précédents : `resultats_v3/validation_plateforme_rabbitmq.json`, `resultats_v2/validation_plateforme.json`
et `validation_plateforme_passerelle.json`). Résultats avec Keycloak (sprint 3.3) :

| Étape | Résultat |
|---|---|
| Santé (`/api/platform/status`, public) | 4 services, rabbitmq et keycloak UP |
| Import de `jena_test_avec_anomalies.csv` (jeton ADMIN) | 10 519 lignes importées sur 10 520, 75 incomplètes, 1 rejetée, en 7,5 s ; 21 messages `observation.validated` consommés 6,7 s après la réponse |
| Prévisions GRU en lot | 10 234 prévisions, 214 fenêtres ignorées, réponse en 28,2 s ; 336 alertes 11,4 s plus tard (réévaluation asynchrone, appels OpenFeign avec jeton `SERVICE`) |
| Détection | pics de température 10/10, pics d'humidité 5/5, pression figée 5/5 (délai 4 h) ; 331 `ECART_PREVISION` + 5 `CAPTEUR_FIGE` |
| Idempotence, DLQ, `notification.q` | 336 alertes avant et après rejeu ; message invalide en DLQ (`rejected`) ; 336 `alert.raised` |
| Sécurité (14 cas) | sans jeton ou jeton invalide : 401 ; jeton `SERVICE` seul : 403 ; operateur : 200 en lecture, 403 sur import, historique, lot, règles ; ADMIN : 200, mais 403 sur `/api/alerts/evaluate` |
| Latence `POST /api/predictions` (50 appels) | bout en bout : médiane 118 ms, p95 217 ms (deux vérifications du jeton : passerelle et service) ; modèle seul : médiane 3,7 ms |

Autres contrôles du sprint 3.3 : `curl` sans jeton sur `/api/alerts` → 401, jeton operateur sur `POST /api/data/import`
→ 403, jeton admin → 201 ; ai-inference `/predict` depuis un conteneur → 401 sans jeton, 200 avec un jeton `SERVICE` ;
tableau de bord dans Chrome headless (`node scripts/test_tableau_de_bord.mjs`) : connexion operateur puis admin, 4 onglets
sans erreur JavaScript ni réponse HTTP en erreur, boutons d'import, de lot et d'édition des règles visibles pour admin
seulement, rafraîchissement du jeton, déconnexion. Jeton d'un utilisateur en ligne de commande (flux PKCE, sans
navigateur) : `python scripts/jeton_utilisateur.py operateur <mot de passe>`.

Résultats avec RabbitMQ (sprint 3.2) :

| Étape | Résultat |
|---|---|
| Import de `jena_test_avec_anomalies.csv` | 10 519 lignes importées sur 10 520, 75 incomplètes, 1 rejetée ; 10 444 mesures valides publiées en 21 messages `observation.validated`, consommés 4,6 s après la réponse |
| Prévisions GRU en lot | 10 234 prévisions, 214 fenêtres ignorées ; réponse `reevaluationAlertes: {"mode": "asynchrone"}` sans attendre la réévaluation (5 alertes à la réponse), puis 336 alertes 8,8 s plus tard |
| Détection | pics de température 10/10, pics d'humidité 5/5, pression figée 5/5 (délai 4 h) ; 331 `ECART_PREVISION` + 5 `CAPTEUR_FIGE` |
| Idempotence | même message `observation.validated` (49 mesures) publié deux fois : 336 alertes avant et après |
| Message invalide | rejeté après 3 tentatives vers `alert.observations.q.dlq` (`x-death` : `rejected`) |
| `notification.q` | 336 événements `alert.raised` |

Les durées (lot : 46 s ; latence `POST /api/predictions` : médiane 215 ms, modèle seul 7,7 ms) ont été mesurées sur un
poste plus chargé qu'au sprint 3.1 (le modèle seul y était 2 fois plus rapide) : elles ne sont pas comparables d'un passage à l'autre.

Résultats via la passerelle, avant RabbitMQ (sprint 3.1) :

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

Toutes ces routes exigent `Authorization: Bearer <jeton Keycloak>` (droits : voir [Sécurité](#sécurité)).
Appels internes, refusés par la passerelle (403) : `POST /api/alerts/evaluate`, `POST /api/alerts/reevaluate`
(environment-alert-service, conservés pour un usage manuel ; le flux normal passe par RabbitMQ) et `POST /predict`,
`POST /predict/batch` (ai-inference). `GET /api/platform/status` (passerelle) : état des services et de rabbitmq.

## Structure

```
Ecosense-Smart/
├── notebooks/                  # comparaison des modèles (étape 1)
├── ai-inference/               # FastAPI + modèles (gru.keras, transformer.keras, preprocessing.json)
├── discovery-service/          # Eureka Server (8761)
├── config-server/              # Spring Cloud Config Server (8888)
├── config-repo/                # configuration externalisée (<service>.yml, <service>-docker.yml)
├── api-gateway/                # Spring Cloud Gateway (8080)
├── rabbitmq/                   # rabbitmq.conf, enabled_plugins, definitions.template.json (utilisateurs)
├── keycloak/                   # realm-ecosense.json (rôles, utilisateurs, clients OAuth2)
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
