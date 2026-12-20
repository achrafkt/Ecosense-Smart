"""Vérification des jetons Keycloak (JWT RS256) pour ai-inference.

Si AUTH_ENABLED=true (docker compose), /predict, /predict/batch et /models exigent un jeton d'accès :
  - signature vérifiée avec les clés publiques du royaume (JWKS, KEYCLOAK_JWKS_URL, mises en cache 5 min) ;
  - émetteur attendu : KEYCLOAK_ISSUER (http://localhost:8180/realms/ecosense, le même pour tous les clients) ;
  - audience attendue : KEYCLOAK_AUDIENCE (ecosense-api, ajoutée par un mapper d'audience à chaque client du royaume) ;
  - expiration vérifiée (tolérance de 30 s) ;
  - rôle de royaume SERVICE dans realm_access.roles (jeton client credentials de prediction-service).
Réponses : 401 sans jeton ou jeton invalide, 403 si le rôle manque, 503 si les clés sont introuvables.
/health reste public (healthcheck docker, état dans Eureka). AUTH_ENABLED=false (défaut, pytest) : aucune vérification.
"""
import logging
import os
from functools import lru_cache
from typing import Optional

import jwt
from fastapi import Depends, HTTPException, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

log = logging.getLogger("ai-inference.security")

ROLE_REQUIS = "SERVICE"
_bearer = HTTPBearer(auto_error=False)


def auth_activee() -> bool:
    return os.getenv("AUTH_ENABLED", "false").strip().lower() == "true"


def _emetteur() -> str:
    return os.getenv("KEYCLOAK_ISSUER", "http://localhost:8180/realms/ecosense")


def _audience() -> str:
    return os.getenv("KEYCLOAK_AUDIENCE", "ecosense-api")


def _jwks_url() -> str:
    return os.getenv("KEYCLOAK_JWKS_URL", "http://keycloak:8080/realms/ecosense/protocol/openid-connect/certs")


@lru_cache(maxsize=4)
def _client_jwks(url: str) -> jwt.PyJWKClient:
    # clés en cache : un seul appel à Keycloak toutes les 5 min, ou quand un kid inconnu apparaît (rotation)
    return jwt.PyJWKClient(url, cache_jwk_set=True, lifespan=300, timeout=5)


def _refus(code: int, detail: str) -> HTTPException:
    # en-tête ASCII (le détail, en français, est dans le corps JSON)
    entetes = {"WWW-Authenticate": 'Bearer error="invalid_token"'} if code == 401 else None
    return HTTPException(status_code=code, detail=detail, headers=entetes)


def verifier_jeton(jeton: str) -> dict:
    """Claims du jeton s'il est valide et porte le rôle SERVICE ; HTTPException sinon."""
    try:
        cle = _client_jwks(_jwks_url()).get_signing_key_from_jwt(jeton).key
    except jwt.PyJWKClientConnectionError as e:
        log.warning("JWKS injoignable (%s) : %s", _jwks_url(), e)
        raise _refus(status.HTTP_503_SERVICE_UNAVAILABLE, "clés de vérification indisponibles") from None
    except (jwt.PyJWKClientError, jwt.InvalidTokenError):
        raise _refus(status.HTTP_401_UNAUTHORIZED, "jeton illisible ou clé inconnue") from None
    try:
        claims = jwt.decode(jeton, cle, algorithms=["RS256"], issuer=_emetteur(), audience=_audience(), leeway=30,
                            options={"require": ["exp", "iat", "iss", "aud"]})
    except jwt.ExpiredSignatureError:
        raise _refus(status.HTTP_401_UNAUTHORIZED, "jeton expiré") from None
    except jwt.InvalidIssuerError:
        raise _refus(status.HTTP_401_UNAUTHORIZED, "émetteur inattendu") from None
    except (jwt.InvalidAudienceError, jwt.MissingRequiredClaimError):
        raise _refus(status.HTTP_401_UNAUTHORIZED, "audience absente ou inattendue") from None
    except jwt.InvalidTokenError:
        raise _refus(status.HTTP_401_UNAUTHORIZED, "jeton invalide") from None
    roles = (claims.get("realm_access") or {}).get("roles") or []
    if ROLE_REQUIS not in roles:
        raise _refus(status.HTTP_403_FORBIDDEN, f"rôle {ROLE_REQUIS} requis")
    return claims


def exiger_service(identifiants: Optional[HTTPAuthorizationCredentials] = Depends(_bearer)) -> Optional[dict]:
    """Dépendance FastAPI des routes protégées."""
    if not auth_activee():
        return None
    if identifiants is None or identifiants.scheme.lower() != "bearer":
        raise _refus(status.HTTP_401_UNAUTHORIZED, "jeton manquant")
    return verifier_jeton(identifiants.credentials)
