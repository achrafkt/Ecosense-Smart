"""Dessine docs/conception/01_architecture_globale.png (architecture d'EcoSense Smart v2.0).

Usage : python scripts/dessiner_architecture.py     (matplotlib)
"""
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.patches import FancyArrowPatch, FancyBboxPatch

SORTIE = Path(__file__).resolve().parent.parent / "docs" / "conception" / "01_architecture_globale.png"
VERT, VERT_C = "#0b7a3b", "#e3f3e8"
BLEU, BLEU_C = "#1f5fa8", "#e4eefa"
ORANGE, ORANGE_C = "#c26a00", "#fdf0dc"
VIOLET, VIOLET_C = "#6b3fa0", "#efe8f7"
GRIS, GRIS_C = "#555555", "#f1f1f1"

fig, ax = plt.subplots(figsize=(16, 10), dpi=130)
ax.set_xlim(0, 160)
ax.set_ylim(0, 106)
ax.axis("off")


def boite(x, y, w, h, titre, sous="", couleur=VERT, fond=VERT_C, taille=10.5):
    ax.add_patch(FancyBboxPatch((x, y), w, h, boxstyle="round,pad=0.25,rounding_size=1.2", fc=fond, ec=couleur, lw=1.6))
    ax.text(x + w / 2, y + h / 2 + (1.9 if sous else 0), titre, ha="center", va="center", fontsize=taille,
            fontweight="bold", color=couleur)
    if sous:
        ax.text(x + w / 2, y + h / 2 - 1.6, sous, ha="center", va="center", fontsize=8, color="#333333",
                linespacing=1.35)


def zone(x, y, w, h, titre, couleur, droite=False):
    ax.add_patch(FancyBboxPatch((x, y), w, h, boxstyle="round,pad=0.2,rounding_size=1.5", fc="none", ec=couleur, lw=1.2,
                                ls=(0, (5, 3))))
    ax.text(x + w - 1.5 if droite else x + 1.5, y + h - 1.7, titre, fontsize=9, color=couleur, fontweight="bold",
            va="center", ha="right" if droite else "left")


def fleche(a, b, texte="", couleur="#333333", style="-|>", ls="-", rad=0.0, dx=0, dy=0, taille=7.5, ha="center"):
    ax.add_patch(FancyArrowPatch(a, b, arrowstyle=style, mutation_scale=12, lw=1.3, color=couleur, ls=ls,
                                 connectionstyle=f"arc3,rad={rad}"))
    if texte:
        ax.text((a[0] + b[0]) / 2 + dx, (a[1] + b[1]) / 2 + dy, texte, fontsize=taille, color=couleur, ha=ha,
                va="center", linespacing=1.25, bbox=dict(fc="white", ec="none", pad=0.8, alpha=0.95))


ax.text(80, 103, "EcoSense Smart v2.0 — architecture globale", ha="center", fontsize=16, fontweight="bold",
        color="#222222")
ax.text(80, 99.6, "microservices Spring Boot · Spring Cloud · RabbitMQ · Keycloak · IA (GRU / Transformer) · observabilité",
        ha="center", fontsize=9.5, color="#555555")

# ligne 1 : navigateur, frontend, keycloak
boite(4, 84, 24, 9, "Navigateur", "keycloak-js (PKCE)\njeton Bearer sur chaque appel", GRIS, GRIS_C)
boite(36, 84, 24, 9, "frontend", "nginx :3000\nChart.js et keycloak-js locaux", VERT, VERT_C)
boite(68, 84, 40, 9, "keycloak", "OAuth2 / OIDC :8180 · royaume ecosense\nrôles OPERATEUR, ADMIN, SERVICE · aud=ecosense-api",
      VIOLET, VIOLET_C, 11)
fleche((28.3, 88.5), (35.7, 88.5), "")
fleche((16, 93.5), (88, 93.5), "connexion : Authorization Code + PKCE", VIOLET, rad=-0.13, dy=3.4)

# passerelle et infrastructure
boite(26, 69, 40, 9.5, "api-gateway", "Spring Cloud Gateway :8080 · JWT (JWKS) · CORS\nX-Correlation-Id · routes lb://",
      BLEU, BLEU_C, 11.5)
fleche((48, 83.8), (48, 78.8), "/api/** + Bearer", dx=11)
zone(74, 63, 42, 17, "infrastructure Spring Cloud", BLEU)
boite(77, 66.5, 17, 8, "discovery-service", "Eureka :8761", BLEU, BLEU_C, 9)
boite(96, 66.5, 17, 8, "config-server", "config natif :8888", BLEU, BLEU_C, 9)

# services metier
zone(4, 44, 96, 19, "services métier", VERT, droite=True)
boite(7, 47, 28, 10.5, "observation-service", "import CSV · contrôle des plages\nmesures, capteurs", VERT, VERT_C)
boite(38, 47, 28, 10.5, "prediction-service", "prévisions archivées\ndisjoncteur aiInference", VERT, VERT_C)
boite(69, 47, 28, 10.5, "environment-alert-service", "4 types de règles\nécart mesure / prévision", VERT, VERT_C, 10)
fleche((38, 69), (21, 58.2), "")
fleche((48, 69), (52, 58.2), "")
fleche((58, 69), (83, 58.2), "")
fleche((35.3, 52), (37.7, 52), "", style="<|-|>")
fleche((66.3, 52), (68.7, 52), "", style="<|-|>")

# bus RabbitMQ
ax.add_patch(FancyBboxPatch((22, 32.6), 78, 2.8, boxstyle="round,pad=0.1,rounding_size=1.0", fc=ORANGE, ec=ORANGE, lw=1))
ax.text(61, 34.0, "RabbitMQ 3.13 — échange topic ecosense.events · DLQ ecosense.dlx", ha="center",
        va="center", fontsize=8.3, color="white", fontweight="bold")
fleche((30, 43.8), (30, 35.7), "observation.validated", ORANGE, dx=-6.5, dy=0.2)
fleche((52, 43.8), (52, 35.7), "prediction.batch.completed", ORANGE, dx=10.5, dy=0.2)
fleche((83, 43.8), (83, 35.7), "alert.raised / acknowledged\n(publie et consomme)", ORANGE, style="<|-|>", dx=-0.0, dy=0.2)

# IA et donnees
boite(37, 14, 30, 10, "ai-inference", "FastAPI :8000 · GRU + Transformer\nJWT (rôle SERVICE) · /metrics", ORANGE, ORANGE_C)
fleche((52, 32.3), (52, 24.4), "POST /predict (OpenFeign)\ndisjoncteur aiInference", ORANGE, dx=14.5, dy=0.0)
boite(4, 14, 26, 10, "PostgreSQL 16", "obs_db · pred_db · alert_db", GRIS, GRIS_C)
fleche((14, 46.8), (14, 24.4), "JPA", GRIS, style="<|-|>", dx=3, dy=0)

# observabilite
zone(118, 12, 40, 48, "observabilité (profil compose « obs »)", VIOLET)
boite(121, 46, 34, 8, "Zipkin :9411", "traces W3C : HTTP, Feign, AMQP", VIOLET, VIOLET_C, 10)
boite(121, 30, 34, 9, "Prometheus :9090", "services, passerelle (:8090), ai-inference,\nrabbitmq:15692 · scrape 10 s", VIOLET, VIOLET_C, 10)
boite(121, 16, 34, 8, "Grafana :3001", "6 panneaux provisionnés", VIOLET, VIOLET_C, 10)
fleche((100.3, 52), (120.7, 50.5), "spans", VIOLET, ls=(0, (1, 3)), dy=1.8, taille=7.2)
fleche((100.3, 49), (120.7, 36), "scrape", VIOLET, ls=(0, (4, 3)), dx=-2, dy=3.0, taille=7.2)
fleche((138, 29.7), (138, 24.4), "PromQL", VIOLET, dx=5.5)

# legende
ax.text(4, 9.5, "──▶  appel synchrone HTTP (jeton Bearer)     - - ▶  messages AMQP / métriques     ·····▶  traces",
        fontsize=8.5, color="#444444")
ax.text(4, 6.2, "Appels de service à service : OpenFeign avec jeton client credentials (SERVICE) ; lectures GET rejouées 2 fois (backoff exponentiel).", fontsize=7.8, color="#666666")
ax.text(4, 3.4, "Seuls le tableau de bord (3000), la passerelle (8080), Keycloak (8180), Eureka (8761), config-server (8888), "
        "RabbitMQ (5672, 15672), PostgreSQL (5432) et le profil obs sont publiés vers l'hôte ;", fontsize=7.8, color="#666666")
ax.text(4, 0.8, "les services métier et ai-inference ne sont joignables que sur le réseau compose, via la passerelle.",
        fontsize=7.8, color="#666666")
plt.savefig(SORTIE, bbox_inches="tight", facecolor="white")
print("écrit", SORTIE)
