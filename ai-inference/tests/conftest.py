"""Les tests tournent sans annuaire Eureka (surchargeable : EUREKA_ENABLED=true python -m pytest)."""
import os

os.environ.setdefault("EUREKA_ENABLED", "false")
