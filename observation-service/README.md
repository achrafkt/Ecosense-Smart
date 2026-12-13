# observation-service

Microservice Spring Boot d'EcoSense Smart : import, validation et exposition des mesures horaires multi-capteurs.

- Java 17, Spring Boot 3.3, Spring Data JPA, PostgreSQL
- Port : **8081** · Swagger : http://localhost:8081/swagger-ui.html · Santé : `/actuator/health`

## Routes

| Méthode | Route | Rôle |
|---|---|---|
| POST | `/api/data/import` | Import d'un CSV (`file`, paramètre `capteurCode`, défaut `JENA-01`) → bilan |
| GET | `/api/data/imports` | Historique des imports |
| GET | `/api/observations/{id}` | Une mesure |
| GET | `/api/observations?capteurCode=JENA-01&heures=72` | Les 72 dernières heures (fenêtre du modèle) |
| GET | `/api/observations?capteurCode=JENA-01&heures=72&fin=2016-06-01T12:00:00` | Les 72 heures se terminant à `fin` |
| GET | `/api/observations?capteurCode=JENA-01&debut=...&fin=...` | Toutes les mesures d'un intervalle (graphiques) |
| GET | `/api/capteurs` | Liste des capteurs |

## Règles de validation

| Cas | Traitement |
|---|---|
| Valeurs complètes et dans les plages physiques | stockée, `valide = true`, publiée sur RabbitMQ (`observation.validated`) après commit |
| Vent négatif (−9999 = panne) | vent, Wx et Wy mis à `null` |
| Valeur manquante | stockée avec `valide = false` (le modèle comble au plus 3 h par report de la dernière valeur) |
| Valeur hors plage (ex. température en kelvin) ou horodatage illisible | rejetée, signalée dans le bilan |
| Horodatage déjà présent pour le capteur | ignorée (doublon) |

Plages : identiques à `physical_ranges` de `preprocessing.json`.
**Horodatage = fin de l'heure** : la moyenne de 13 h à 14 h est datée 14:00, comme dans le notebook v2 et `ai-inference`.

Colonnes acceptées : noms Jena (`p (mbar)`, `T (degC)`, `rh (%)`, `VPmax (mbar)`, `VPdef (mbar)`, `sh (g/kg)`, `rho (g/m**3)`, `wv (m/s)`, `Wx`, `Wy` ou `wd (deg)`) ou noms en camelCase (`pression`, `temperature`, ...). Séparateur `,` ou `;`.

## Lancer en local

```bash
# PostgreSQL (une seule fois)
docker run -d --name ecosense-db -e POSTGRES_USER=ecosense -e POSTGRES_PASSWORD=ecosense -e POSTGRES_DB=obs_db -p 5432:5432 postgres:16

mvn spring-boot:run
```

Variables d'environnement : `DB_URL`, `DB_USER`, `DB_PASSWORD`, `SPRING_RABBITMQ_USERNAME` / `SPRING_RABBITMQ_PASSWORD`, `ALERT_NOTIFY` (`false` : aucune publication), `CORS_ORIGINS` ; le reste vient de `config-repo/observation-service*.yml`.

Après chaque import, les mesures valides sont publiées sur l'échange `ecosense.events` (clé `observation.validated`, au plus 500 mesures par message, enveloppe `EventEnvelope` : `eventId`, `type`, `version`, `occurredAt`, `source`, `traceId`, `payload {capteurCode, importId, observations}`), une fois l'import validé en base. environment-alert-service les consomme (`alert.observations.q`).

## Tester

```bash
mvn test

curl -F "file=@jena_test_hourly.csv" "http://localhost:8081/api/data/import?capteurCode=JENA-01"
curl "http://localhost:8081/api/observations?capteurCode=JENA-01&heures=72"
```
