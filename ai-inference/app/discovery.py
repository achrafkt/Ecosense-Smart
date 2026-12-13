"""Enregistrement d'ai-inference dans l'annuaire Eureka (py-eureka-client), sous le nom ``ai-inference``.

prediction-service le résout ensuite par son nom (OpenFeign + Spring Cloud LoadBalancer).
L'enregistrement est lancé en tâche de fond au démarrage : un annuaire absent ou injoignable ne bloque
jamais le service (py-eureka-client retente à chaque battement de cœur).

Variables d'environnement :
  EUREKA_ENABLED        true (défaut) | false : désactive l'enregistrement (tests, exécution isolée)
  EUREKA_SERVER         http://localhost:8761/eureka/ (défaut)
  EUREKA_APP_NAME       ai-inference (défaut)
  EUREKA_INSTANCE_HOST  nom d'hôte annoncé aux autres services (défaut : nom de la machine)
  EUREKA_INSTANCE_PORT  8000 (défaut)
"""
import asyncio
import logging
import os
import socket

log = logging.getLogger("ai-inference.eureka")

REGISTER_TIMEOUT_S = 20


def enabled() -> bool:
    return os.getenv("EUREKA_ENABLED", "true").strip().lower() not in {"false", "0", "no", "off"}


async def register() -> bool:
    """Enregistre l'instance ; renvoie False (sans lever d'exception) si désactivé ou en cas d'échec."""
    if not enabled():
        log.info("Enregistrement Eureka désactivé (EUREKA_ENABLED=false)")
        return False
    server = os.getenv("EUREKA_SERVER", "http://localhost:8761/eureka/")
    host = os.getenv("EUREKA_INSTANCE_HOST") or socket.gethostname()
    port = int(os.getenv("EUREKA_INSTANCE_PORT", "8000"))
    try:
        from py_eureka_client import eureka_client
        await asyncio.wait_for(eureka_client.init_async(
            eureka_server=server,
            app_name=os.getenv("EUREKA_APP_NAME", "ai-inference"),
            instance_host=host,
            instance_port=port,
            health_check_url=f"http://{host}:{port}/health",
            status_page_url=f"http://{host}:{port}/docs",
            should_discover=False,
            renewal_interval_in_secs=10,
            duration_in_secs=30,
        ), timeout=REGISTER_TIMEOUT_S)
        log.info("ai-inference enregistré dans Eureka (%s) : %s:%d", server, host, port)
        return True
    except Exception as e:  # noqa: BLE001 - l'annuaire ne doit jamais empêcher le démarrage
        log.warning("Enregistrement Eureka impossible (%s) : %s - le service démarre sans annuaire", server, e)
        return False


async def deregister() -> None:
    if not enabled():
        return
    try:
        from py_eureka_client import eureka_client
        await asyncio.wait_for(eureka_client.stop_async(), timeout=5)
    except Exception as e:  # noqa: BLE001
        log.warning("Désinscription Eureka impossible : %s", e)
