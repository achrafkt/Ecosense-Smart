"""EcoSense Smart - jeton d'accès d'un utilisateur du tableau de bord, sans navigateur (tests en ligne de commande).

Usage : python scripts/jeton_utilisateur.py <utilisateur> <mot de passe>   ->   affiche le jeton d'accès

Le client ecosense-dashboard est public et n'accepte que le flux Authorization Code avec PKCE (S256) : le mot de
passe n'est jamais envoyé au point de jeton. Le script joue le rôle du navigateur : il ouvre la page de connexion
Keycloak, poste le formulaire, récupère le code sur l'URI de redirection (sans la suivre) puis l'échange avec le
code_verifier. Bibliothèque standard uniquement.
"""
import base64
import hashlib
import html
import http.cookiejar
import json
import os
import re
import secrets
import sys
import urllib.error
import urllib.parse
import urllib.request

KEYCLOAK = os.getenv("KEYCLOAK_URL", "http://localhost:8180")
REALM = KEYCLOAK + "/realms/ecosense/protocol/openid-connect"
CLIENT_ID = "ecosense-dashboard"
REDIRECT_URI = "http://localhost:3000/"


class _ArretRedirection(urllib.request.HTTPRedirectHandler):
    """Arrête sur la redirection vers le tableau de bord : le code est dans l'en-tête Location."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if newurl.startswith(REDIRECT_URI):
            raise _CodeRecu(newurl)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


class _CodeRecu(Exception):
    def __init__(self, url):
        self.url = url


def jeton(utilisateur: str, mot_de_passe: str, pkce: bool = True) -> dict:
    """Réponse du point de jeton (access_token, refresh_token, expires_in...) ; pkce=False pour vérifier le refus."""
    verifier = base64.urlsafe_b64encode(secrets.token_bytes(32)).rstrip(b"=").decode()
    challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).rstrip(b"=").decode()
    etat = secrets.token_urlsafe(16)
    params = {"client_id": CLIENT_ID, "redirect_uri": REDIRECT_URI, "response_type": "code", "scope": "openid",
              "state": etat}
    if pkce:
        params.update(code_challenge=challenge, code_challenge_method="S256")
    navigateur = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()),
                                             _ArretRedirection())
    try:
        with navigateur.open(REALM + "/auth?" + urllib.parse.urlencode(params), timeout=15) as r:
            page = r.read().decode()
    except _CodeRecu as c:                       # Keycloak renvoie l'erreur sur l'URI de redirection
        erreur = urllib.parse.parse_qs(urllib.parse.urlparse(c.url).query)
        raise RuntimeError(f"demande refusée : {erreur.get('error', ['?'])[0]} - "
                           f"{erreur.get('error_description', [''])[0]}") from None
    m = re.search(r'<form[^>]*id="kc-form-login"[^>]*action="([^"]+)"', page)
    if not m:
        raise RuntimeError("formulaire de connexion introuvable (PKCE exigé ?) : "
                           + re.sub(r"\s+", " ", re.sub("<[^>]+>", " ", page))[:200])
    formulaire = urllib.parse.urlencode({"username": utilisateur, "password": mot_de_passe}).encode()
    try:
        navigateur.open(html.unescape(m.group(1)), formulaire, timeout=15).read()
        raise RuntimeError("connexion refusée (identifiants invalides ?)")
    except _CodeRecu as c:
        retour = urllib.parse.parse_qs(urllib.parse.urlparse(c.url).query)
    assert retour["state"][0] == etat, "state inattendu"
    echange = {"grant_type": "authorization_code", "code": retour["code"][0], "redirect_uri": REDIRECT_URI,
               "client_id": CLIENT_ID}
    if pkce:
        echange["code_verifier"] = verifier
    try:
        with urllib.request.urlopen(REALM + "/token", urllib.parse.urlencode(echange).encode(), timeout=15) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        return {"error": e.code, "detail": e.read().decode()}


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    rep = jeton(sys.argv[1], sys.argv[2])
    if "access_token" not in rep:
        sys.exit(f"échec : {rep}")
    print(rep["access_token"])
