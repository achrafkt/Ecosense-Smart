# prediction-service

Microservice Spring Boot d'EcoSense Smart : orchestre les prévisions (lecture des 72 dernières heures dans observation-service, appel d'ai-inference) et les archive par variable et horizon.

- Java 17, Spring Boot 3.3, Spring Data JPA, PostgreSQL · Port **8082** · Swagger : http://localhost:8082/swagger-ui.html

## Routes

| Méthode | Route | Rôle |
|---|---|---|
| POST | `/api/predictions` | `{capteurCode?, modele?: GRU \| TRANSFORMER, fin?}` → prévision des 20 valeurs, latence modèle et latence de bout en bout |
| GET | `/api/predictions/{id}` | Une prévision avec ses 20 valeurs |
| GET | `/api/predictions?capteurCode=&modele=&limite=50` | Dernières prévisions |
| GET | `/api/predictions/values?capteurCode=&modele=GRU&horizon=1&debut=&fin=` | Valeurs prévues dont l'instant cible est dans [debut, fin] (utilisé par environment-alert-service) |
| POST | `/api/predictions/batch?capteurCode=&modele=GRU&debut=&fin=&reevaluer=true` | Une prévision par heure d'émission de [debut, fin], puis réévaluation des alertes (démonstration) |

Une prévision est unique par (capteur, modèle, heure d'émission) : la recalculer la remplace.

Codes d'erreur : **422** historique insuffisant ou données refusées par le modèle, **404** capteur inconnu, **503** observation-service ou ai-inference injoignable.

## Lancer en local

```bash
docker exec -it ecosense-db psql -U ecosense -c "CREATE DATABASE pred_db;"
mvn spring-boot:run
```

Variables : `DB_URL`, `DB_USER`, `DB_PASSWORD`, `OBSERVATION_SERVICE_URL` (8081), `AI_INFERENCE_URL` (8000), `ALERT_SERVICE_URL` (8083), `CORS_ORIGINS`.
