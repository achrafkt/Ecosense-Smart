"""Vérification des jetons (AUTH_ENABLED=true) : JWKS servi localement, jetons RS256 signés dans le test.

401 sans jeton / jeton invalide, expiré, mal signé, d'un autre émetteur ou sans l'audience ecosense-api ; 403 sans le rôle SERVICE ;
200 avec un jeton SERVICE ; /health toujours public.
"""
import json
import threading
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

import jwt
import pytest
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi.testclient import TestClient

from app import security
from tests.test_api import fixtures, to_obs

ISSUER = "http://localhost:8180/realms/ecosense"
CLE = rsa.generate_private_key(public_exponent=65537, key_size=2048)
AUTRE_CLE = rsa.generate_private_key(public_exponent=65537, key_size=2048)


def _jwks():
    jwk = json.loads(jwt.algorithms.RSAAlgorithm.to_jwk(CLE.public_key()))
    jwk.update(kid="kc-1", use="sig", alg="RS256")
    return json.dumps({"keys": [jwk]}).encode()


class _Jwks(BaseHTTPRequestHandler):
    def do_GET(self):
        corps = _jwks()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(corps)))
        self.end_headers()
        self.wfile.write(corps)

    def log_message(self, *args):
        pass


@pytest.fixture(scope="module")
def serveur_jwks():
    srv = HTTPServer(("127.0.0.1", 0), _Jwks)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{srv.server_port}/certs"
    srv.shutdown()


@pytest.fixture(scope="module")
def client(serveur_jwks):
    mp = pytest.MonkeyPatch()
    mp.setenv("AUTH_ENABLED", "true")
    mp.setenv("KEYCLOAK_JWKS_URL", serveur_jwks)
    mp.setenv("KEYCLOAK_ISSUER", ISSUER)
    security._client_jwks.cache_clear()
    from app.main import app
    with TestClient(app) as c:
        yield c
    mp.undo()
    security._client_jwks.cache_clear()


def jeton(roles=("SERVICE",), emetteur=ISSUER, expire_dans=300, cle=CLE, kid="kc-1", aud=("ecosense-api", "account")):
    maintenant = int(time.time())
    claims = {"iss": emetteur, "sub": "service-account-ecosense-services", "azp": "ecosense-services",
              "iat": maintenant, "exp": maintenant + expire_dans, "realm_access": {"roles": list(roles)}}
    if aud is not None:
        claims["aud"] = list(aud)
    return jwt.encode(claims, cle, algorithm="RS256", headers={"kid": kid})


def entete(j):
    return {"Authorization": f"Bearer {j}"}


@pytest.fixture(scope="module")
def corps():
    return {"model": "gru", "observations": to_obs(fixtures()[0]["input"])}


def test_health_public(client):
    assert client.get("/health").status_code == 200


def test_sans_jeton_401(client, corps):
    r = client.post("/predict", json=corps)
    assert r.status_code == 401
    assert r.headers["WWW-Authenticate"].startswith("Bearer")
    assert client.post("/predict/batch", json=corps).status_code == 401
    assert client.get("/models").status_code == 401


def test_jeton_service_200(client, corps):
    r = client.post("/predict", json=corps, headers=entete(jeton()))
    assert r.status_code == 200, r.text
    assert len(r.json()["predictions"]) == 20
    assert client.get("/models", headers=entete(jeton())).status_code == 200


def test_role_insuffisant_403(client, corps):
    for roles in [("OPERATEUR",), ("ADMIN", "OPERATEUR"), ()]:
        r = client.post("/predict", json=corps, headers=entete(jeton(roles=roles)))
        assert r.status_code == 403, roles
        assert r.json()["detail"] == "rôle SERVICE requis"


@pytest.mark.parametrize("cas, j", [
    ("émetteur des conteneurs", lambda: jeton(emetteur="http://keycloak:8080/realms/ecosense")),
    ("expiré", lambda: jeton(expire_dans=-120)),
    ("mal signé", lambda: jeton(cle=AUTRE_CLE)),
    ("clé inconnue", lambda: jeton(kid="autre")),
    ("pas un JWT", lambda: "abc.def.ghi"),
    ("sans audience", lambda: jeton(aud=None)),
    ("autre audience", lambda: jeton(aud=("account",))),
])
def test_jeton_invalide_401(client, corps, cas, j):
    assert client.post("/predict", json=corps, headers=entete(j())).status_code == 401, cas
