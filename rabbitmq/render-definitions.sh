#!/bin/bash
# Produit les définitions RabbitMQ (utilisateurs, permissions) à partir de definitions.template.json et des mots de
# passe passés par l'environnement (fichier .env, via docker compose), puis lance RabbitMQ.
# Le fichier produit reste dans le conteneur (/tmp) : aucun mot de passe n'est écrit dans le dépôt.
set -euo pipefail
src=/etc/rabbitmq/definitions.template.json
dst=/tmp/ecosense-definitions.json
contenu=$(cat "$src")
for var in RABBITMQ_ADMIN_PASSWORD RABBITMQ_OBSERVATION_PASSWORD RABBITMQ_PREDICTION_PASSWORD \
           RABBITMQ_ALERT_PASSWORD RABBITMQ_GATEWAY_PASSWORD; do
  val="${!var:-}"
  if [[ ! "$val" =~ ^[A-Za-z0-9._~-]{8,}$ ]]; then
    echo "render-definitions: $var absente ou invalide (8 caractères au moins, parmi A-Z a-z 0-9 . _ ~ -)" >&2
    exit 1
  fi
  contenu=${contenu//"\${$var}"/$val}
done
umask 077
printf '%s\n' "$contenu" > "$dst"
if [ "$(id -u)" = 0 ]; then chown rabbitmq:rabbitmq "$dst"; fi
exec docker-entrypoint.sh rabbitmq-server
