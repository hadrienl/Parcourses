"""Accès à l'API GitHub pour les scripts de la CI iOS (#188), avec la seule bibliothèque standard."""

import io
import json
import os
import time
import urllib.error
import urllib.request
import zipfile

ROOT = "https://api.github.com/"
MAX_BYTES = 200 * 1024 * 1024
RETRY_AFTER_S = 5


class NoRedirect(urllib.request.HTTPRedirectHandler):
    """Journaux et artefacts sont servis par un autre hôte : le jeton ne doit pas y suivre la redirection."""

    def redirect_request(self, *args):
        return None


class GitHub:
    def __init__(self, repository: str, token: str):
        self.repository = repository
        self.token = token
        self.opener = urllib.request.build_opener(NoRedirect)

    @classmethod
    def from_env(cls) -> "GitHub":
        return cls(os.environ["GITHUB_REPOSITORY"], os.environ["GH_TOKEN"])

    def _open(self, path: str, body: dict | None = None) -> bytes:
        request = urllib.request.Request(
            f"{ROOT}repos/{self.repository}/{path}",
            data=None if body is None else json.dumps(body).encode(),
            headers={
                "Authorization": f"Bearer {self.token}",
                "Accept": "application/vnd.github+json",
                "X-GitHub-Api-Version": "2022-11-28",
            },
        )
        try:
            with self.opener.open(request, timeout=30) as response:
                return response.read(MAX_BYTES)
        except urllib.error.HTTPError as error:
            location = error.headers.get("Location", "")
            if body is not None or error.code not in (301, 302, 307, 308) or not location.startswith("https://"):
                raise
        with urllib.request.urlopen(location, timeout=60) as response:  # sans jeton
            return response.read(MAX_BYTES)

    def get(self, path: str):
        """Lecture, retentée une fois si GitHub est indisponible. Une réponse 4xx est définitive."""
        try:
            return json.loads(self._open(path))
        except OSError as error:  # HTTPError et URLError compris
            if isinstance(error, urllib.error.HTTPError) and error.code < 500:
                raise
        time.sleep(RETRY_AFTER_S)
        return json.loads(self._open(path))

    def post(self, path: str, body: dict | None = None) -> None:
        self._open(path, body or {})

    def text(self, path: str) -> str:
        return self._open(path).decode("utf-8", "replace")

    def pages(self, path: str, key: str | None = None, limit: int = 10) -> list:
        """Toutes les pages d'une liste. Au-delà de `limit` pages, erreur plutôt qu'une liste tronquée en silence."""
        items = []
        for page in range(1, limit + 1):
            data = self.get(f"{path}{'&' if '?' in path else '?'}per_page=100&page={page}")
            batch = data[key] if key else data
            items += batch
            if len(batch) < 100:
                return items
        raise ValueError(f"plus de {limit} pages : {path}")

    def artifact_json(self, artifact_id: int, name: str) -> dict:
        """Lit un fichier JSON d'un artefact, en mémoire : rien n'est extrait sur le disque."""
        with zipfile.ZipFile(io.BytesIO(self._open(f"actions/artifacts/{int(artifact_id)}/zip"))) as archive:
            if archive.getinfo(name).file_size > 1_000_000:
                raise ValueError(f"artefact {artifact_id} : {name} trop gros")
            return json.loads(archive.read(name))
