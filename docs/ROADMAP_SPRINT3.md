# Feuille de route — Sprint 3

Règles de travail communes à toutes les étapes :

- une branche `feature/*` par partie, fusionnée dans `sprint3` quand ses tests sont verts, puis `sprint3` → `main` à la fin de l'étape ;
- projet Docker `ecosense-s3` ; pour repartir d'une base vide, on supprime uniquement les volumes de `ecosense-s3` ;
- résultats de validation dans `docs/resultats_v3/`, sans écraser les fichiers existants ;
- `/api/platform/status` reste fonctionnel à chaque étape.

| Étape | Sujet | Statut | Commit sur `main` | Résultats |
|---|---|---|---|---|
| 3.1 | Eureka, Config Server, API Gateway, OpenFeign | Terminé | `9fa589b` | `docs/resultats_v2/validation_plateforme_passerelle.json` |
| 3.2 | RabbitMQ : événements asynchrones, retry et DLQ, idempotence | Terminé | `53f561a` | `docs/resultats_v3/validation_plateforme_rabbitmq.json` |
| 3.3 | Sécurité : Keycloak, OAuth2/OIDC, JWT, rôles | Terminé | `9449395` | `docs/resultats_v3/validation_plateforme_securite.json` |
| 3.4 | Résilience, observabilité, livraison v2.0 | En cours (pause) | — | `docs/resultats_v3/validation_plateforme_finale.json` (à produire) |

## 3.1 — Eureka, Config Server, API Gateway, OpenFeign (terminé)

- `discovery-service` (Eureka, 8761) : tous les services s'y enregistrent, ai-inference compris.
- `config-server` (Spring Cloud Config, mode natif, 8888), configuration dans `config-repo/`.
- `api-gateway` (Spring Cloud Gateway, 8080) : point d'entrée unique `/api/**`, routage `lb://`, CORS, `X-Correlation-Id`, `/api/platform/status`.
- Lectures de service à service par OpenFeign ; les services métier ne publient plus de port vers l'hôte.
- Validation : import 10 519/10 520, 10 234 prévisions, 336 alertes, détections 10/10, 5/5, 5/5.

## 3.2 — RabbitMQ (terminé)

- RabbitMQ 3.13 (management, prometheus), un utilisateur par service, healthcheck.
- Événements `observation.validated`, `prediction.created`, `prediction.batch.completed`, `alert.raised`, `alert.acknowledged` sur l'échange topic `ecosense.events`, publiés après commit.
- Consommateurs avec 3 tentatives puis DLQ (`ecosense.dlx`), idempotence par la contrainte `uk_alerte`.
- `/api/platform/status` et le tableau de bord affichent l'état de RabbitMQ.
- Validation : mêmes résultats qu'en 3.1, plus idempotence, DLQ et 336 événements dans `notification.q`.

## 3.3 — Sécurité (terminé)

0. Corrections du sprint 3.2 : `notification.q` bornée (`x-max-length=10000`, `x-overflow=drop-head`) ; tous les secrets dans `.env` (ignoré par git) avec un `.env.example` versionné.
1. Keycloak 25.0 (`start-dev --import-realm`, port hôte 8180, `KC_HOSTNAME=http://localhost:8180`, `KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true`), healthcheck `/health/ready` sur le port de management 9000.
2. Royaume `ecosense` importé au démarrage : rôles OPERATEUR, ADMIN (composite incluant OPERATEUR), SERVICE ; utilisateurs `operateur` et `admin` ; clients `ecosense-dashboard` (public, PKCE S256), `ecosense-services` et `ecosense-validation` (confidentiels, client credentials) ; jeton d'accès de 5 min.
3. api-gateway en resource server JWT, TokenRelay, 401 sans jeton, 403 si le rôle manque, `/api/platform/status` public, matrice des droits OPERATEUR / ADMIN.
4. Chaque service Spring en resource server, `@PreAuthorize` selon la même matrice ; `/api/alerts/evaluate` et `/reevaluate` exigent SERVICE ; actuator health et prometheus publics.
5. Feign de service à service : jeton client credentials (`ecosense-services`) mis en cache.
6. ai-inference : vérification du JWT (PyJWT + JWKS), rôle SERVICE exigé si `AUTH_ENABLED=true`.
7. Frontend : keycloak-js servi localement, connexion obligatoire, Bearer sur chaque appel, rafraîchissement du jeton, utilisateur, rôle et déconnexion dans l'en-tête, boutons d'administration masqués pour OPERATEUR.
8. `ecosense.security.enabled` (true par défaut) pour faire tourner les tests existants sans Keycloak.
9. `validation_plateforme.py` : jeton client credentials (`ecosense-validation`), renouvelé avant expiration.

Réalisé (branches `feature/secrets-env`, `feature/keycloak`, `feature/security-gateway`, `feature/security-services`,
`feature/feign-oauth2`, `feature/security-ai-inference`, `feature/security-frontend`, `feature/validation-securite`) :

- Keycloak stocké en `dev-file` : le royaume versionné fait foi et il est réimporté à chaque recréation du conteneur.
- Validation : import 10 519/10 520, 10 234 prévisions, 336 alertes, détections 10/10, 5/5, 5/5 ; 14 contrôles
  401/403/200 conformes ; `mvn -q clean verify` : 80 tests ; pytest ai-inference : 20 tests ; test Chrome headless
  (`scripts/test_tableau_de_bord.mjs`) conforme pour operateur et admin.
- Écarts : le filtre `TokenRelay` de Spring Cloud Gateway ne traite que les sessions `oauth2Login` ; le relais du jeton
  porteur est fait par `JwtRelayFilter`. Les lectures internes (`/api/observations`, `/api/predictions/values`)
  acceptent aussi `SERVICE` (jeton des appels OpenFeign).

## 3.4 — Résilience, observabilité, livraison (en cours, mis en pause)

État au moment de la pause. Branche courante : `feature/observabilite` (commit WIP, non fusionnée dans `sprint3`).
Rien n'est poussé. Conteneurs arrêtés (`docker compose -p ecosense-s3 --profile obs stop`, volumes conservés : la base
contient encore les données de la répétition de validation, à vider par `down -v` avant la passe finale).

### Fait et fusionné dans `sprint3` (tests verts : `mvn -q verify` à la racine = 88 tests, pytest = 26)

- `feature/corrections-3-3` : Chart.js 4.4.1 local (`frontend/vendor/`), audience JWT `ecosense-api` exigée par la
  passerelle, les services et ai-inference (mapper d'audience dans le royaume). Vérifié : les trois clients portent `aud`.
- `feature/resilience` : disjoncteur `aiInference` (20 appels, 50 %, 30 s, 3 en half-open, 503 ProblemDetail immédiat),
  retry sur les GET seulement, règle ECART omise + WARN, `/actuator/health` et `/actuator/circuitbreakers`.
- `feature/metriques` : `/actuator/prometheus`, timer `ecosense.prediction.latency`, compteurs `ecosense.alerts.created`
  et `ecosense.observations.imported`, ai-inference `/metrics` + `ecosense_model_latency_seconds`, actuator de la
  passerelle sur le port interne 8090.
- `feature/tracage` : Brave + Zipkin, W3C sur HTTP/Feign/AMQP, traceId/spanId dans les logs, span ai-inference.

### Fait, commité en WIP sur `feature/observabilite` (non fusionné)

- Profil compose `obs` (Prometheus 9090, Grafana 3001 avec tableau de bord à 6 panneaux, Zipkin 9411), `.env.example`
  (variables Grafana), port 15692 de RabbitMQ non publié.
- `/api/platform/status` : prometheus, grafana, zipkin si leur hôte est résolu ; pastilles du tableau de bord.
- `LICENSE.txt`, diagramme `docs/conception/01_architecture_globale.png` (`scripts/dessiner_architecture.py`),
  README réécrit (placeholder `__VALIDATION_FINALE__` à remplacer par les résultats finaux).
- `validation_plateforme.py` étendu : 200 appels après 20 de chauffe, observabilité, test de panne, écrit
  `validation_plateforme_finale.json`. Scripts Chrome en fr-FR (`lib_chrome.mjs`, `test_tableau_de_bord.mjs`,
  `captures_plateforme.mjs`), page de connexion Keycloak en français.
- Répétition de validation faite (non définitive) : 10 519/10 520, 10 234 prévisions, 336 alertes, 10/10, 5/5, 5/5,
  14 contrôles de sécurité conformes, 7 cibles Prometheus UP, trace Zipkin complète, test de panne conforme
  (circuit ouvert après 10 échecs, 503 en ~50 ms, import et consultation disponibles, 201 de nouveau 63 s après le redémarrage).

### Problèmes trouvés par la répétition (corrigés dans le code, à revérifier après reconstruction)

- Métriques métier absentes de Prometheus : le suffixe `_created` est retiré par le client Prometheus
  (`ecosense.alerts.created` → `ecosense_alerts_total`) et l'unité `lignes` s'ajoutait au compteur d'import. Corrigé :
  compteur renommé `ecosense.predictions.archived`, unité retirée, requêtes du tableau de bord et du script alignées.
  Les panneaux « Prévisions par minute » et « Alertes par type » n'ont jamais été vus alimentés : à vérifier.
- Latence : 6 appels sur 200 écartés (422, fenêtres de 72 h incomplètes) ; le script boucle maintenant jusqu'à 200 appels
  réussis. Valeurs de la répétition (médiane 235 ms, p95 343 ms, modèle 9,9 ms) mesurées sur un poste chargé : à refaire.
- `NaN` dans le JSON (route sans observation) : écarté.
- Santé de la passerelle lue par `docker exec` (actuator sur le port 8090 non publié).
- Spans internes de Spring Security désactivés (`management.observations.enable.spring.security=false`) : ajouté dans les
  quatre `application.yml`, reconstruction des images lancée au moment de la pause (non vérifiée).

### Reste à faire

1. Tests : `mvn -q clean verify` et pytest après les derniers changements (renommage de métrique, config observations).
2. Reconstruire (`down -v`, `up -d --build` avec `--profile obs`), vérifier Prometheus (7 cibles UP), Grafana (6 panneaux
   alimentés), Zipkin.
3. Tester `scripts/test_tableau_de_bord.mjs docs/captures` (fr-FR, onglet Prévisions rempli) et
   `scripts/captures_plateforme.mjs` : jamais exécutés.
4. Passe finale de `scripts/validation_plateforme.py` sur base vide, poste le moins chargé possible ; vérifier
   `validation_plateforme_finale.json` (supprimer la version de répétition avant).
5. Captures : tableau de bord (admin 4 onglets, operateur Règles), Keycloak, Eureka, RabbitMQ, Grafana, Zipkin, Swagger.
6. README : remplacer `__VALIDATION_FINALE__` ; `.gitignore`/commit de `docs/captures/`.
7. Fusionner `feature/observabilite` puis `feature/validation-finale` dans `sprint3`, `sprint3` → `main`, tag `v2.0`,
   renseigner le commit dans le tableau ci-dessus, pousser main, sprint3, branches et tag (sur demande).

### Écarts à signaler dans le rapport

Port 15692 de RabbitMQ non publié (métriques internes), actuator de la passerelle sur le port interne 8090,
`docker-compose.yml` exige les variables Grafana même sans le profil `obs`.
