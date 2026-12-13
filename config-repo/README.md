# config-repo — configuration externalisée (Spring Cloud Config, profil native)

Servi par `config-server` (port 8888) : `GET /{service}/{profil}`, par exemple
`curl http://localhost:8888/prediction-service/docker`.

| Fichier | Contenu |
|---|---|
| `<service>.yml` | valeurs par défaut (exécution locale) |
| `<service>-docker.yml` | surcharges du profil `docker` (activé par `SPRING_PROFILES_ACTIVE=docker` dans docker-compose) |

Les secrets (identifiants PostgreSQL) **ne sont pas ici** : ils restent des variables d'environnement
(`DB_USER`, `DB_PASSWORD`). Les espaces réservés `${VAR:défaut}` sont résolus par le service client :
une variable d'environnement (ex. `ECART_MODE`, `ECOSENSE_BATCH_MAXHOURS`) reste donc prioritaire.

Les adresses des services ne sont plus configurées : les clients OpenFeign les résolvent par leur nom
dans Eureka (`observation-service`, `prediction-service`, `environment-alert-service`, `ai-inference`).
Délais des clients (`spring.cloud.openfeign.client.config.<contextId>`) : connexion 2 s ;
lecture 10 s par défaut (dont `POST /predict`), 120 s pour `POST /predict/batch` et les séries longues.
