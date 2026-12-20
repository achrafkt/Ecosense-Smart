"""Les tests tournent sans annuaire Eureka ni vérification des jetons (surchargeables : EUREKA_ENABLED=true,
AUTH_ENABLED=true) ; tests/test_security.py active la vérification avec un JWKS local."""
import os

os.environ.setdefault("EUREKA_ENABLED", "false")
os.environ.setdefault("AUTH_ENABLED", "false")
