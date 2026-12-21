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
| 3.4 | Résilience, observabilité, livraison v2.0 | Terminé (tag `v2.0`) | `__HASH__` | `docs/resultats_v3/validation_plateforme_finale.json` |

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

## 3.4 — Résilience, observabilité, livraison (terminé)

Branches (toutes fusionnées dans `sprint3`) : `feature/corrections-3-3`, `feature/resilience`, `feature/metriques`,
`feature/tracage`, `feature/observabilite`.

- **Corrections du 3.3** : Chart.js 4.4.1 local (`frontend/vendor/`), audience JWT `ecosense-api` exigée par la
  passerelle, les services et ai-inference.
- **Résilience** : disjoncteur `aiInference` (20 appels, 50 %, 30 s ouvert, 3 en half-open, 503 ProblemDetail immédiat),
  retry sur les GET seulement, règle ECART omise + WARN, `/actuator/health` et `/actuator/circuitbreakers`.
- **Métriques** : `/actuator/prometheus`, timer `ecosense.prediction.latency`, compteurs `ecosense.alerts.created`,
  `ecosense.predictions.archived` et `ecosense.observations.imported`, ai-inference `/metrics`, actuator de la
  passerelle sur le port interne 8090.
- **Traçage** : Brave + Zipkin, W3C sur HTTP, Feign et AMQP, traceId/spanId dans les logs, span ai-inference.
- **Profil compose `obs`** : Prometheus 9090, Grafana 3001 (tableau de bord à 6 panneaux), Zipkin 9411 ;
  `/api/platform/status` et le tableau de bord les affichent.
- **Livraison** : `LICENSE.txt`, diagramme `docs/conception/01_architecture_globale.png`, README réécrit,
  scripts Chrome en fr-FR, captures dans `docs/captures/` (15 images).

Validation finale (21 décembre 2026, base vide, `validation_plateforme_finale.json`, conforme) : import 10 519/10 520,
10 234 prévisions, 336 alertes, détections 10/10, 5/5, 5/5, 14 contrôles de sécurité conformes, latence client
médiane 120 ms / p95 192 ms (200 appels après 20 de chauffe), 7 cibles Prometheus UP, 6 panneaux Grafana alimentés,
trace Zipkin complète, test de panne conforme (503 en 31 ms en médiane circuit ouvert, import et consultation
disponibles, 201 de nouveau 32 s après le redémarrage). Tests : `mvn -q clean verify` = 91 tests, pytest = 26 ;
`scripts/test_tableau_de_bord.mjs` conforme pour operateur et admin.

Corrections apportées pendant la passe finale : formulaire de connexion RabbitMQ attendu correctement dans
`captures_plateforme.mjs` ; en-tête `Accept-Language` réduit à `fr-FR` dans `lib_chrome.mjs` (Grafana plante sur
`fr-FR,fr;q=0.9` : « Invalid language tag »).

### Écarts et limites

- Port 15692 de RabbitMQ non publié (métriques internes), actuator de la passerelle sur le port interne 8090.
- `docker-compose.yml` exige les variables Grafana même sans le profil `obs`.
- Latence mesurée sur un poste de développement non dédié (autres applications ouvertes) ; à lire comme un ordre de grandeur.
- Pendant une panne d'ai-inference, les 10 premiers appels échouent en ~2 s (délai de connexion) avant l'ouverture du disjoncteur.
- Grafana et Zipkin restent en interface anglaise (Grafana ne gère pas bien l'en-tête de langue composé).
