#!/usr/bin/env python3
"""Contrastes des palettes mensuelles (#285).

Lit les palettes dans 285-themes-mensuels.html (seule source) et vérifie chaque couple réellement employé par les apps,
en clair, en sombre et en Contraste augmenté. Sort en erreur si un couple passe sous son seuil.
Usage : python3 docs/design/285-contrastes.py [--tout]
"""
import json
import math
import pathlib
import re
import sys

PAGE = pathlib.Path(__file__).with_name("285-themes-mensuels.html")
DATA = json.loads(re.search(r'<script type="application/json" id="palettes">(.*?)</script>', PAGE.read_text("utf-8"), re.S)[1])


def rgb(color):
    return [int(color[i : i + 2], 16) / 255 for i in (1, 3, 5)]


def linear(color):
    return [c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4 for c in rgb(color)]


def luminance(color):
    r, g, b = linear(color)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def ratio(a, b):
    high, low = sorted((luminance(a), luminance(b)), reverse=True)
    return (high + 0.05) / (low + 0.05)


def over(color, alpha, background):
    """Couleur translucide posée sur un fond opaque."""
    mix = (round(255 * (alpha * c + (1 - alpha) * b)) for c, b in zip(rgb(color), rgb(background)))
    return "#" + "".join(f"{v:02X}" for v in mix)


def oklab(color):
    r, g, b = linear(color)
    l = math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
    m = math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
    s = math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
    return (
        0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
        1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
        0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
    )


def pairs(c, other, dark, high):
    """(nom, avant-plan, fond, seuil). Texte : 4,5:1, ou 7:1 en Contraste augmenté là où le thème de base le tient."""
    text = 7.0 if high else 4.5
    for ground in ("canvas", "card", "band", "photoBackdrop"):
        if dark and ground == "photoBackdrop":
            continue  # En sombre, ce carreau ne porte que des photos : la légende est sur `band`.
        yield f"ink/{ground}", c["ink"], c[ground], text
        yield f"inkMuted/{ground}", c["inkMuted"], c[ground], text
    yield "accent/canvas", c["accent"], c["canvas"], text
    yield "accent/card", c["accent"], c["card"], text
    yield "accent/band", c["accent"], c["band"], 4.5
    yield "onAccent/accent", c["onAccent"], c["accent"], 4.5
    yield "onAccentContainer/accentContainer", c["onAccentContainer"], c["accentContainer"], 4.5
    yield "onHerbContainer/herbContainer", c["onHerbContainer"], c["herbContainer"], 4.5
    yield "onSaffronContainer/saffronContainer", c["onSaffronContainer"], c["saffronContainer"], 4.5
    yield "onHerb/herb", c["onHerb"], c["herb"], 4.5
    yield "canvas/ink (bannière)", c["canvas"], c["ink"], text
    yield "accent inverse/ink (Annuler)", other["accent"], c["ink"], 4.5
    for ground in ("canvas", "card"):
        yield f"destructive/{ground}", c["destructive"], c[ground], 4.5
        yield f"herb/{ground}", c["herb"], c[ground], 3.0
        yield f"outline/{ground}", c["outline"], c[ground], 3.0
        for name in ("fresh", "dairy", "grocery", "hygiene", "bio"):
            yield f"rayon {name}/{ground}", c[name], c[ground], 3.0
    yield "accent/accentContainer (contour)", c["accent"], c["accentContainer"], 3.0
    if high:
        yield "divider/canvas", c["divider"], c["canvas"], 3.0
        yield "divider/card", c["divider"], c["card"], 3.0
    if not high:
        yield "ink/verre teinté sur carte", c["ink"], over(c["accent"], 0.18, c["card"]), 4.5
    yield "ink/accentContainer", c["ink"], c["accentContainer"], 4.5
    # Feuille de recette ouverte pendant les courses : textes du thème « ticket » sur le fond du mois.
    for name in ("ticketInk", "ticketInkMuted", "ticketAccent"):
        yield f"{name}/canvas", c[name], c["canvas"], 4.5
    consulted = over(c["accent"], 0.10, c["canvas"])
    yield "ink/ingrédient consulté", c["ink"], consulted, 4.5
    yield "inkMuted/ingrédient consulté", c["inkMuted"], consulted, 4.5
    glow = over(c["accent"], 0.3 if high else 0.15, c["canvas"])
    yield "ink/article ajouté", c["ink"], glow, 4.5
    yield "inkMuted/article ajouté", c["inkMuted"], glow, 4.5
    if not high:  # En Contraste augmenté, le verre devient un aplat `accent`.
        yield "ink/verre teinté", c["ink"], over(c["accent"], 0.18, c["canvas"]), 4.5


def colors(theme, mode, high):
    c = {**DATA["fixes"][mode], **theme[mode]}
    if high:
        c.update(DATA["contrasteAugmente"][mode])
        c["accent"] = theme[mode].get("accentHigh", c["accent"])
    return c


def report(is_ok, where, failure):
    """Dit un échec, ou une réussite avec `--tout`. Renvoie le nombre d'échecs."""
    if not is_ok:
        print(f"ÉCHEC {failure}")
    elif "--tout" in sys.argv:
        print(f"ok {where}")
    return 0 if is_ok else 1


def check_pairs(theme, mode, high, lowest):
    """Contrastes d'une apparence : (couples vérifiés, échecs). `lowest` reçoit les textes en contraste normal."""
    count = failures = 0
    other = colors(theme, "sombre" if mode == "clair" else "clair", False)
    where = f"{theme['mois']}, {mode}{', contraste augmenté' if high else ''}"
    for name, front, back, minimum in pairs(colors(theme, mode, high), other, mode == "sombre", high):
        value = ratio(front, back)
        count += 1
        if minimum > 3 and not high:
            lowest.append((value, f"{name}, {mode}"))
        found = f"{where} : {name} {value:.2f}:1"
        failures += report(value >= minimum, found, f"{found} < {minimum}:1")
    return count, failures


def check_gaps(theme, mode):
    """L'accent (agir) ne doit se confondre ni avec le rouge (détruire) ni avec l'herbe (fait). Renvoie les échecs."""
    c, failures = colors(theme, mode, False), 0
    gaps = [("destructive", 0.06), ("herb", 0.12)]
    gaps += [(name, 0.03) for name in ("fresh", "dairy", "grocery", "hygiene", "bio")]
    for name, minimum in gaps:
        gap = math.dist(oklab(c["accent"]), oklab(c[name]))
        where = f"{theme['mois']}, {mode} : "
        failures += report(
            gap >= minimum,
            f"{where}écart accent/{name} {gap:.3f}",
            f"{where}accent trop proche de {name} ({gap:.3f} < {minimum})",
        )
    return failures


def main():
    failures = count = 0
    for theme in DATA["themes"]:
        lowest = []
        for mode in ("clair", "sombre"):
            for high in (False, True):
                checked, failed = check_pairs(theme, mode, high, lowest)
                count += checked
                failures += failed
            failures += check_gaps(theme, mode)
        value, name = min(lowest)
        print(f"{theme['mois']:<10} texte le moins contrasté : {math.floor(value * 100) / 100:.2f}:1 ({name})")
    # Défaut antérieur au ticket : dialogues et menus Android posent le rouge sur `band`. Corrigé en les posant sur
    # `canvas` (lot Android), donc hors du compte des échecs.
    old = [(ratio(DATA["fixes"][m]["destructive"], t[m]["band"]), t["mois"], m) for t in DATA["themes"] for m in ("clair", "sombre")]
    print("À corriger sur Android, destructive/band : " + ", ".join(f"{t} {v:.2f}" for v, t, m in old if round(v, 2) < 4.5))
    print(f"{count} couples vérifiés, {failures} échec(s).")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
