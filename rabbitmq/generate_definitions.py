"""Génère rabbitmq/definitions.json (utilisateurs, permissions) chargé par RabbitMQ au démarrage.

Usage : python rabbitmq/generate_definitions.py
Les mots de passe de développement sont lus dans l'environnement (RABBITMQ_<UTILISATEUR>_PASSWORD, tirets -> _)
et valent « <utilisateur>-dev » par défaut ; ce sont les mêmes que dans docker-compose.yml.
Le fichier ne contient que des empreintes (SHA-256 salé, rabbit_password_hashing_sha256).
La topologie (échanges, files, liaisons) n'est PAS ici : elle est déclarée par Spring AMQP.
"""
import base64
import hashlib
import json
import os
from pathlib import Path

RESSOURCES_ALERTE = r"^(ecosense\.(events|dlx)|alert\..*|notification\.q)$"
USERS = {
    # utilisateur : (tags, configure, write, read)
    "ecosense-admin": ("administrator", ".*", ".*", ".*"),
    "observation-service": ("", r"^ecosense\.events$", r"^ecosense\.events$", "^$"),
    "prediction-service": ("", r"^ecosense\.events$", r"^ecosense\.events$", "^$"),
    "environment-alert-service": ("", RESSOURCES_ALERTE, RESSOURCES_ALERTE, RESSOURCES_ALERTE),
    "api-gateway": ("monitoring", None, None, None),   # état de la plateforme (API de management), sans accès AMQP
}


def empreinte(mot_de_passe: str, sel: bytes) -> str:
    return base64.b64encode(sel + hashlib.sha256(sel + mot_de_passe.encode()).digest()).decode()


def main():
    users, permissions = [], []
    for nom, (tags, conf, write, read) in USERS.items():
        mdp = os.getenv("RABBITMQ_" + nom.upper().replace("-", "_") + "_PASSWORD", nom + "-dev")
        sel = hashlib.sha256(("ecosense:" + nom).encode()).digest()[:4]   # sel déterministe : fichier reproductible
        users.append({"name": nom, "password_hash": empreinte(mdp, sel),
                      "hashing_algorithm": "rabbit_password_hashing_sha256", "tags": [tags] if tags else []})
        if conf is not None:
            permissions.append({"user": nom, "vhost": "/", "configure": conf, "write": write, "read": read})
    out = {"rabbit_version": "3.13.7", "users": users, "vhosts": [{"name": "/"}], "permissions": permissions}
    p = Path(__file__).with_name("definitions.json")
    p.write_text(json.dumps(out, indent=2) + "\n", encoding="utf-8")
    print("écrit", p)


if __name__ == "__main__":
    main()
