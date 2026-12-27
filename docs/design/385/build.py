"""Assemble docs/design/385-aide-connexion-agent.html : images et vidéo intégrées, un seul fichier."""
from base64 import b64encode
from pathlib import Path

here = Path(__file__).parent
art = here.parents[2] / "design/illustrations"
data = lambda mime, path: f"data:{mime};base64,{b64encode(path.read_bytes()).decode()}"
page = (here / "maquette.src.html").read_text()
for key, value in {
    "LIGHT": data("image/svg+xml", art / "kitchen-empty-calendar-light.svg"),
    "DARK": data("image/svg+xml", art / "kitchen-empty-calendar-dark.svg"),
    "POSTER": data("image/jpeg", here / "claude.jpg"),
    "VIDEO": data("video/mp4", here / "claude.mp4"),
}.items():
    page = page.replace(f"@@{key}@@", value)
(here.parent / "385-aide-connexion-agent.html").write_text(page)
