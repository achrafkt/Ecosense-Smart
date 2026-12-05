# environment-alert-service

Microservice Spring Boot d'EcoSense Smart : règles d'alerte, détection d'anomalies et historique des alertes.

- Java 17, Spring Boot 3.3, Spring Data JPA, PostgreSQL
- Port : **8083** · Swagger : http://localhost:8083/swagger-ui.html · Santé : `/actuator/health`

## Règles

Chargées au premier démarrage depuis `config/alert_thresholds.json` (exporté par le notebook v2, seuils calibrés sur la **validation**), puis modifiables par l'API.

| Type | Condition | Sévérité |
|---|---|---|
| `PLAGE_PHYSIQUE` | valeur hors plage physique | CRITIQUE |
| `DEPASSEMENT_SEUIL` | valeur hors seuils fixes (T < −15 °C ou > 35 °C, vent > 15 m/s) | AVERTISSEMENT |
| `ECART_PREVISION` | résidu mesure − prévision à 1 h hors [q0,5 % ; q99,5 %] de validation (`ECART_MODE=QUANTILES`, défaut) ou \|résidu\| > 3 × RMSE de validation (`ECART_MODE=K_RMSE`) | AVERTISSEMENT, CRITIQUE si le dépassement excède la largeur de l'intervalle |
| `CAPTEUR_FIGE` | 6 valeurs horaires consécutives identiques | AVERTISSEMENT (une alerte par épisode) |

Une alerte est unique par (capteur, horodatage, variable, type) : réévaluer ne crée pas de doublon.

## Routes

| Méthode | Route | Rôle |
|---|---|---|
| POST | `/api/alerts/evaluate` | Évalue une liste de mesures (appelé par observation-service) |
| POST | `/api/alerts/reevaluate?capteurCode=&debut=&fin=` | Relit mesures et prévisions d'un intervalle et l'évalue |
| GET | `/api/alerts?statut=&capteurCode=&variable=&type=&debut=&fin=&limite=200` | Liste filtrée |
| GET | `/api/alerts/{id}` | Une alerte |
| PUT | `/api/alerts/{id}/ack` | Acquittement |
| GET | `/api/alerts/stats` | Comptages (tableau de bord) |
| GET | `/api/rules` · PUT `/api/rules/{id}` · POST `/api/rules/reload` | Consultation, modification, rechargement des règles |

## Dépendances

- **observation-service** : `GET /api/observations?capteurCode=&debut=&fin=` (contexte du capteur figé, réévaluation).
- **prediction-service** : `GET /api/predictions/values?capteurCode=&debut=&fin=&horizon=1` → `[{previsionId, cible, variable, horizon, valeur}]`, avec `variable` ∈ `TEMPERATURE`, `PRESSION`, `HUMIDITE`, `VENT`. Si le service est absent, seules les règles sans prévision s'appliquent.

## Lancer en local

```bash
docker exec -it ecosense-db psql -U ecosense -c "CREATE DATABASE alert_db;"
mvn spring-boot:run
```

Variables : `DB_URL`, `DB_USER`, `DB_PASSWORD`, `OBSERVATION_SERVICE_URL`, `PREDICTION_SERVICE_URL`, `THRESHOLDS_PATH`, `ECART_MODE`, `CORS_ORIGINS`.

Après avoir remplacé `config/alert_thresholds.json` par la version du notebook v2 : `curl -X POST http://localhost:8083/api/rules/reload`.
