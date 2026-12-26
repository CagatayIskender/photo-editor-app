#!/usr/bin/env python3
"""Builds Looks/catalog.json, the AURUM look catalogue.

Film & Analog is a set of individually authored film stocks (see FILM below
and FilmStock in AurumCore). Every other collection is a parametric family: a
base recipe plus ten named variations. Values are deterministic (no randomness), so running the script
twice gives identical output and CI can check the committed file is current.

    python3 tools/generate_catalog.py          # write the catalogue
    python3 tools/generate_catalog.py --check  # fail if the file is stale

Names are original. The deny-list below stops competitor or camera-brand
names from slipping in; AurumCore's tests enforce the same list.
"""
import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "Looks" / "catalog.json"
NEAREST = ROOT / "tools" / "nearest_free_looks.json"

DENY = [
    "vsco", "huji", "dazz", "lightroom", "snapseed", "picsart", "prequel", "facetune",
    "kodak", "fuji", "polaroid", "ilford", "agfa", "instagram", "tiktok", "lomo",
    "portra", "ektar", "velvia", "tri-x", "hp5", "cinestill", "hasselblad", "leica",
]

FREE_PER_COLLECTION = 3

# id, display name, tagline, base params, swatch pair, tags, ten look names
COLLECTIONS = [
    ("film-analog", "Film & Analog", "Grain, warmth and the honesty of a single frame.",
     {}, [], ["film", "analog", "grain"],
     []),  # authored one by one in FILM
    ("cinematic", "Cinematic", "Teal shadows, amber skin, a story in every still.",
     dict(contrast=0.14, saturation=0.04, warmth=0.06, highlights=-0.12, shadows=0.08, vignette=0.2,
          shadowsTint=[0.9, 1.0, 1.08], highlightsTint=[1.08, 1.0, 0.9]),
     ["#E6B884", "#1F4A55"], ["cinematic", "teal", "orange", "movie", "dramatic"],
     ["Opening Night", "Last Reel", "Anamorphic", "Golden Hour Set", "Night Shoot", "Director's Chair",
      "Wide Release", "Score", "Location", "Dailies"]),
    ("noir", "Noir", "Black and white, with a little velvet in the shadows.",
     dict(contrast=0.22, saturation=-1.0, grain=0.18, vignette=0.22, monochrome=True),
     ["#E6E2DC", "#202022"], ["bw", "monochrome", "black and white", "noir", "classic"],
     ["Graphite", "Charcoal", "Silver Gelatin", "Ink", "Salon Noir", "Pearl",
      "Smoke", "Onyx", "Chalk", "Midnight Print"]),
    ("haze", "Soft Haze", "Low contrast, lifted blacks, a slow afternoon.",
     dict(contrast=-0.2, saturation=-0.12, fade=0.28, bloom=0.22, exposure=0.06,
          highlightsTint=[1.03, 0.99, 1.02]),
     ["#F2DCE0", "#A88A9A"], ["dreamy", "haze", "soft", "pastel", "airy"],
     ["Velours", "Chiffon", "Blush Veil", "Morning Room", "Linen Sheets", "Petal",
      "Cloud Nine", "Powder", "Organza", "Daydream"]),
    ("glow", "Glow & Bloom", "Light that lingers on skin and silk.",
     dict(contrast=0.02, saturation=0.06, warmth=0.12, bloom=0.42, highlights=-0.06, exposure=0.04),
     ["#F2D79A", "#8A5A2A"], ["glow", "bloom", "golden", "radiant", "warm", "sparkle"],
     ["Gilt", "Candlelight", "Halo", "Honey", "Vermeil", "Lantern",
      "Afterglow", "Champagne", "Aurora Gold", "Lumière"]),
    ("retro", "Retro Tape", "Nineties home video, kept in a velvet box.",
     dict(contrast=0.08, saturation=0.14, tint=0.06, fade=0.12, grain=0.34, grainSize=1.6, lightLeak=0.18,
          shadowsTint=[0.96, 1.0, 1.06]),
     ["#D98A9A", "#2E2A5A"], ["90s", "retro", "vhs", "camcorder", "tape"],
     ["Rewind", "Tracking", "Mixtape", "Saturday Tape", "Arcade", "Prom Night",
      "Pager", "Boombox", "Static", "Freeze Frame"]),
    ("riviera", "Riviera", "Sun on stone, salt in the air.",
     dict(contrast=0.1, saturation=0.22, vibrance=0.18, warmth=0.1, exposure=0.06,
          shadowsTint=[0.94, 1.0, 1.06]),
     ["#F2C98A", "#2E6A7A"], ["summer", "sunny", "travel", "vivid", "warm"],
     ["Riviera", "Corniche", "Lido", "Limoncello", "Cabana", "Azure Steps",
      "Terrace", "Siesta", "Harbour", "Marina Blue"]),
    ("nocturne", "Nocturne", "Deep shadows and cool, quiet light.",
     dict(contrast=0.24, saturation=-0.2, exposure=-0.12, warmth=-0.16, vignette=0.32,
          shadowsTint=[0.9, 0.96, 1.1]),
     ["#9AA8B6", "#1C232B"], ["moody", "dark", "cool", "night", "shadow"],
     ["Nocturne", "Velvet Hour", "Blue Salon", "Opera", "Slate", "Moonlit",
      "After Hours", "Storm", "Indigo", "Last Call"]),
    ("prism", "Prism & Neon", "City light, refracted.",
     dict(contrast=0.18, saturation=0.3, vibrance=0.2, tint=0.12, bloom=0.2,
          shadowsTint=[0.96, 0.9, 1.12], highlightsTint=[1.06, 0.96, 1.04]),
     ["#D9B8F0", "#2A0E3A"], ["neon", "night city", "prism", "rainbow", "vivid"],
     ["Prism", "Spectre", "Neon Atelier", "Refraction", "Electric Rose", "Afterparty",
      "Chromatic", "Signal", "Ultraviolet", "Glasshouse"]),
    ("seasons", "Seasons", "Collections for the calendar's best days.",
     dict(contrast=0.06, saturation=0.04, fade=0.08, bloom=0.12),
     ["#C8D2DA", "#6A2A2A"], ["seasonal", "holiday", "winter", "autumn", "festive"],
     ["Winter Atelier", "First Snow", "Frost", "Mulled", "Evergreen", "Valentine",
      "Harvest", "Ember", "Masquerade", "New Year"]),
]



def couplers(purity: float, r_from_g=0.0, g_from_r=0.0, g_from_b=0.0, b_from_g=0.0) -> list:
    """A layer-coupling matrix whose rows sum to 1, so greys stay neutral.

    purity > 0 separates the layers (richer colour), < 0 mixes them (muted).
    The named terms add to one off-diagonal each and turn hues: g_from_b > 0
    makes blues cyan, g_from_r > 0 makes reds orange, b_from_g > 0 makes
    greens teal, r_from_g > 0 makes greens olive.
    """
    p = -purity / 2
    rg, rb = p + r_from_g, p
    gr, gb = p + g_from_r, p + g_from_b
    br, bg = p, p + b_from_g
    m = [1 - rg - rb, rg, rb, gr, 1 - gr - gb, gb, br, bg, 1 - br - bg]
    return [round(v, 4) for v in m]


# The film looks, strongest first: (name, tier, tags, swatch, params, stock).
# Values were authored by eye on test photos. They describe how a kind of film
# behaves (portrait negative, reversal, tungsten, instant...), not a product.
FILM = [
    ("Linen", "free", ["portrait", "soft", "warm", "35mm", "skin"], ["#EBD3B4", "#6E5A48"],
     dict(warmth=0.08, exposure=0.08, grain=0.26, grainSize=1.0, vignette=0.08),
     dict(contrast=[1.20, 1.17, 1.13], mid=[1.06, 1.0, 0.95], white=[0.95, 0.93, 0.87],
          black=[0.011, 0.010, 0.012], couplers=couplers(0.06, g_from_r=0.03, r_from_g=0.04), density=0.25,
          halation=0.18, softness=0.25)),
    ("Night Bus", "free", ["night", "tungsten", "halation", "cinema", "neon", "cool"], ["#E0693A", "#123A46"],
     dict(warmth=-0.28, exposure=0.12, grain=0.40, grainSize=1.15, vignette=0.14),
     dict(contrast=[1.30, 1.24, 1.16], mid=[0.92, 1.02, 1.08], white=[0.97, 0.93, 0.84],
          black=[0.005, 0.012, 0.018], couplers=couplers(0.12, g_from_b=0.08, g_from_r=0.03), density=0.35,
          halation=0.85, halationSize=1.3, softness=0.30)),
    ("Flash & Run", "free", ["disposable", "flash", "party", "snapshot", "90s", "35mm"], ["#F2D9A8", "#2C3A2E"],
     dict(warmth=0.10, exposure=0.14, grain=0.52, grainSize=1.4, vignette=0.50),
     dict(contrast=[1.55, 1.50, 1.38], mid=[1.03, 1.02, 0.90], white=[0.97, 0.95, 0.86],
          black=[0.006, 0.012, 0.010], couplers=couplers(0.16, r_from_g=0.05), density=0.30,
          halation=0.35, halationSize=1.2, softness=0.55, dust=0.10)),
    ("Sunday Roll", "free", ["golden", "warm", "summer", "family", "35mm"], ["#F0B968", "#6A4326"],
     dict(warmth=0.22, exposure=0.06, grain=0.34, grainSize=1.15, vignette=0.12),
     dict(contrast=[1.34, 1.28, 1.24], mid=[1.10, 1.0, 0.84], white=[0.97, 0.93, 0.80],
          black=[0.012, 0.008, 0.008], couplers=couplers(0.18, g_from_r=0.05, r_from_g=0.05), density=0.40,
          halation=0.45, softness=0.30)),
    ("Slide Night", "member", ["slide", "vivid", "travel", "landscape", "rich"], ["#D9482E", "#0F2A5C"],
     dict(exposure=0.0, warmth=0.04, grain=0.14, grainSize=0.8, vignette=0.16),
     dict(contrast=[1.72, 1.70, 1.66], mid=[0.92, 0.88, 0.90], white=[0.95, 0.95, 0.94],
          black=[0.001, 0.001, 0.003], couplers=couplers(0.30, g_from_b=0.03), density=0.75,
          halation=0.10, softness=0.10)),
    ("Corner Store", "free", ["green", "cool", "street", "everyday", "35mm"], ["#BFD0A0", "#2F4A44"],
     dict(warmth=-0.04, tint=-0.14, exposure=0.04, grain=0.42, grainSize=1.2, vignette=0.12),
     dict(contrast=[1.36, 1.30, 1.22], mid=[0.95, 1.04, 0.95], white=[0.94, 0.95, 0.86],
          black=[0.006, 0.013, 0.013], couplers=couplers(0.12, b_from_g=0.10, g_from_b=0.04), density=0.35,
          halation=0.30, softness=0.30)),
    ("Contact Sheet", "free", ["black and white", "bw", "monochrome", "reportage", "classic", "35mm"], ["#E9E6E0", "#1D1D1E"],
     dict(grain=0.50, grainSize=1.2, vignette=0.14),
     dict(mono=[0.34, 0.46, 0.20], contrast=[1.52] * 3, mid=[1.0, 0.99, 0.97], white=[0.94, 0.93, 0.90],
          black=[0.004, 0.004, 0.004], halation=0.20, softness=0.15, grainChroma=0.0)),
    ("Matinee", "member", ["cinema", "print", "teal", "movie", "rich"], ["#E3A66C", "#143038"],
     dict(warmth=0.06, grain=0.24, grainSize=0.95, vignette=0.20),
     dict(contrast=[1.52, 1.44, 1.34], mid=[0.94, 0.92, 0.92], white=[0.96, 0.92, 0.82],
          black=[0.002, 0.006, 0.010], couplers=couplers(0.14, g_from_b=0.12, g_from_r=0.06), density=0.60,
          halation=0.35, softness=0.25)),
    ("Peel Apart", "member", ["instant", "pastel", "soft", "faded", "square"], ["#E8D6B8", "#4C6A68"],
     dict(warmth=0.06, exposure=0.12, fade=0.10, grain=0.16, grainSize=1.6, vignette=0.28),
     dict(contrast=[1.22, 1.30, 1.16], mid=[1.0, 1.04, 0.98], white=[0.92, 0.90, 0.78],
          black=[0.012, 0.019, 0.022], couplers=couplers(-0.10, b_from_g=0.06), density=0.30,
          halation=0.12, softness=0.75, grainChroma=0.2, dust=0.06)),
    ("Seaside Roll", "member", ["pastel", "airy", "blue", "summer", "sea"], ["#BFE0DE", "#4F7F92"],
     dict(warmth=-0.06, exposure=0.20, grain=0.24, grainSize=1.0, vignette=0.04),
     dict(contrast=[1.16, 1.13, 1.12], mid=[1.02, 1.08, 1.12], white=[0.96, 0.96, 0.94],
          black=[0.012, 0.016, 0.020], couplers=couplers(0.10, g_from_b=0.14, b_from_g=0.08), density=0.18,
          halation=0.15, softness=0.25)),
    ("Gas Station", "member", ["night", "green", "neon", "pushed", "city"], ["#D8563C", "#16382C"],
     dict(warmth=-0.10, tint=-0.12, exposure=0.16, grain=0.62, grainSize=1.35, vignette=0.22),
     dict(contrast=[1.60, 1.48, 1.40], mid=[0.92, 1.04, 0.92], white=[0.97, 0.95, 0.82],
          black=[0.005, 0.016, 0.012], couplers=couplers(0.18, b_from_g=0.10), density=0.35,
          halation=0.75, halationSize=1.2, softness=0.35)),
    ("Darkroom", "member", ["black and white", "bw", "monochrome", "pushed", "gritty", "dark"], ["#D6D4D0", "#0C0C0D"],
     dict(exposure=-0.04, grain=0.85, grainSize=1.6, vignette=0.34),
     dict(mono=[0.42, 0.42, 0.16], contrast=[2.0] * 3, mid=[0.92] * 3, white=[0.95, 0.95, 0.94],
          black=[0.001] * 3, halation=0.30, halationSize=1.3, softness=0.30, grainChroma=0.0, dust=0.08)),
    ("Half Frame", "member", ["grain", "street", "warm", "small format"], ["#D8B07E", "#4B3A34"],
     dict(warmth=0.10, exposure=0.04, grain=0.70, grainSize=1.8, vignette=0.18),
     dict(contrast=[1.38, 1.32, 1.24], mid=[1.05, 0.99, 0.92], white=[0.95, 0.92, 0.83],
          black=[0.012, 0.010, 0.014], couplers=couplers(0.08, r_from_g=0.05), density=0.35,
          halation=0.45, halationSize=1.6, softness=0.70, dust=0.12)),
    ("Postcard", "member", ["vivid", "landscape", "travel", "blue sky", "35mm"], ["#E8A24A", "#1F5A8A"],
     dict(warmth=0.06, exposure=0.04, grain=0.18, grainSize=0.85, vignette=0.10),
     dict(contrast=[1.44, 1.40, 1.36], mid=[1.03, 0.98, 0.98], white=[0.96, 0.95, 0.91],
          black=[0.004, 0.004, 0.006], couplers=couplers(0.32, g_from_b=0.07, g_from_r=0.03), density=0.55,
          halation=0.15, softness=0.15)),
    ("Amber Leader", "member", ["light leak", "warm", "golden", "sunlit", "first frame"], ["#F29A3E", "#7A2E18"],
     dict(warmth=0.18, exposure=0.06, grain=0.36, grainSize=1.2, vignette=0.10, lightLeak=0.75),
     dict(contrast=[1.28, 1.22, 1.18], mid=[1.08, 0.99, 0.86], white=[0.97, 0.93, 0.82],
          black=[0.016, 0.010, 0.010], couplers=couplers(0.12, g_from_r=0.04), density=0.30,
          halation=0.40, softness=0.35, dust=0.10, leakStyle=0)),
    ("Silver Kept", "member", ["cinema", "desaturated", "gritty", "cold", "war film"], ["#B9B6A8", "#1B2224"],
     dict(warmth=-0.02, grain=0.48, grainSize=1.15, vignette=0.24),
     dict(contrast=[1.78, 1.74, 1.68], mid=[0.92, 0.94, 0.92], white=[0.95, 0.95, 0.90],
          black=[0.002, 0.003, 0.005], couplers=couplers(-0.46), density=0.20,
          halation=0.20, softness=0.15, grainChroma=0.1)),
    ("Keepsake", "member", ["faded", "70s", "vintage", "magenta", "album"], ["#E2A88E", "#6B4450"],
     dict(warmth=0.14, tint=0.10, exposure=0.06, fade=0.22, grain=0.32, grainSize=1.3, vignette=0.14),
     dict(contrast=[1.12, 1.18, 1.14], mid=[1.14, 0.94, 0.88], white=[0.96, 0.88, 0.74],
          black=[0.022, 0.011, 0.013], couplers=couplers(-0.08, g_from_r=0.04), density=0.25,
          halation=0.25, softness=0.50, dust=0.22)),
    ("Home Reel", "member", ["cinema", "small format", "80s", "family", "projector"], ["#E8B272", "#53342A"],
     dict(warmth=0.16, exposure=0.02, grain=0.62, grainSize=1.8, vignette=0.55),
     dict(contrast=[1.48, 1.40, 1.36], mid=[1.08, 0.98, 0.84], white=[0.97, 0.92, 0.76],
          black=[0.010, 0.006, 0.005], couplers=couplers(0.20, g_from_b=0.10, g_from_r=0.05), density=0.45,
          halation=0.60, halationSize=2.0, softness=1.0, dust=0.45)),
    ("Cross Street", "member", ["cross process", "green", "yellow", "experimental", "fashion"], ["#D9D86A", "#1C2F5E"],
     dict(exposure=0.06, grain=0.38, grainSize=1.1, vignette=0.26),
     dict(contrast=[1.85, 1.62, 1.14], mid=[0.98, 1.12, 0.86], white=[0.98, 0.97, 0.68],
          black=[0.001, 0.004, 0.022], couplers=couplers(0.22, r_from_g=0.06), density=0.30,
          halation=0.20, softness=0.20)),
    ("Box Camera", "member", ["toy camera", "light leak", "dreamy", "square", "plastic lens"], ["#E6C15C", "#2A3F4A"],
     dict(warmth=0.08, exposure=0.10, grain=0.44, grainSize=1.3, vignette=0.85, lightLeak=0.30),
     dict(contrast=[1.52, 1.44, 1.26], mid=[1.02, 1.04, 0.90], white=[0.96, 0.95, 0.82],
          black=[0.004, 0.009, 0.016], couplers=couplers(0.24, g_from_b=0.08), density=0.35,
          halation=0.35, halationSize=1.4, softness=0.95, dust=0.18, leakStyle=1)),
    ("Snowmelt", "member", ["cold", "winter", "blue", "quiet", "35mm"], ["#CFDCE6", "#33465A"],
     dict(warmth=-0.16, exposure=0.10, grain=0.30, grainSize=1.05, vignette=0.10),
     dict(contrast=[1.26, 1.22, 1.16], mid=[0.95, 1.0, 1.08], white=[0.93, 0.95, 0.96],
          black=[0.007, 0.011, 0.020], couplers=couplers(-0.08, g_from_b=0.05), density=0.25,
          halation=0.15, softness=0.25)),
    ("Plate Glass", "member", ["black and white", "bw", "monochrome", "antique", "portrait", "sepia"], ["#DCCDB4", "#2B2119"],
     dict(exposure=0.10, fade=0.06, grain=0.22, grainSize=0.9, vignette=0.60),
     dict(mono=[0.06, 0.40, 0.54], contrast=[1.42, 1.44, 1.48], mid=[1.08, 0.98, 0.84], white=[0.93, 0.87, 0.74],
          black=[0.014, 0.009, 0.006], halation=0.15, softness=0.60, grainChroma=0.0, dust=0.35)),
    ("Past Date", "member", ["expired", "magenta", "fog", "experimental", "faded"], ["#D79AAE", "#4A3D6A"],
     dict(tint=0.16, exposure=0.04, fade=0.14, grain=0.75, grainSize=1.45, vignette=0.16, lightLeak=0.25),
     dict(contrast=[1.20, 1.36, 1.10], mid=[1.10, 0.92, 1.06], white=[0.95, 0.90, 0.82],
          black=[0.020, 0.010, 0.028], couplers=couplers(-0.06, b_from_g=0.08), density=0.20,
          halation=0.25, softness=0.45, grainChroma=0.7, dust=0.25, leakStyle=3)),
    ("Red Room", "member", ["redscale", "red", "orange", "experimental", "bold"], ["#F0702A", "#3A0D08"],
     dict(exposure=0.16, grain=0.46, grainSize=1.25, vignette=0.24),
     dict(contrast=[1.20, 1.65, 2.05], mid=[1.80, 0.46, 0.10], white=[0.97, 0.72, 0.22],
          black=[0.016, 0.003, 0.002], couplers=couplers(-0.30), density=0.15,
          halation=0.40, softness=0.30, dust=0.10)),
]

# Ten variation offsets applied to the base params; index i gives look i.
VARIATIONS = [
    {},
    dict(warmth=0.08, fade=0.04),
    dict(contrast=0.08, saturation=-0.06),
    dict(exposure=-0.06, vignette=0.08),
    dict(warmth=-0.1, tint=-0.04),
    dict(saturation=0.1, vibrance=0.08),
    dict(fade=0.1, contrast=-0.08),
    dict(grain=0.12, lightLeak=0.12),
    dict(bloom=0.14, exposure=0.04),
    dict(contrast=0.12, highlights=-0.1, shadows=0.06),
]

RANGES = {
    "fade": (0, 1), "grain": (0, 1), "vignette": (0, 1), "lightLeak": (0, 1), "bloom": (0, 1),
    "grainSize": (0.5, 2),
}

# Seasonal looks get their own tints so a Valentine look reads as one.
SEASON_TINTS = {
    "Winter Atelier": dict(warmth=-0.2, shadowsTint=[0.92, 0.97, 1.08]),
    "First Snow": dict(warmth=-0.14, exposure=0.1, fade=0.12),
    "Frost": dict(warmth=-0.26, saturation=-0.14),
    "Mulled": dict(warmth=0.24, tint=0.06, saturation=0.08),
    "Evergreen": dict(tint=-0.12, saturation=0.06, shadowsTint=[0.94, 1.04, 0.98]),
    "Valentine": dict(tint=0.18, warmth=0.08, bloom=0.2, highlightsTint=[1.08, 0.96, 1.0]),
    "Harvest": dict(warmth=0.2, saturation=0.1),
    "Ember": dict(warmth=0.3, contrast=0.1, vignette=0.2),
    "Masquerade": dict(contrast=0.2, saturation=-0.1, tint=0.1, vignette=0.3),
    "New Year": dict(bloom=0.3, saturation=0.12, contrast=0.1),
}


def slug(name: str) -> str:
    out = "".join(c.lower() if c.isalnum() else "-" for c in name)
    while "--" in out:
        out = out.replace("--", "-")
    return out.strip("-")


def combine(base: dict, *offsets: dict) -> dict:
    params = dict(base)
    for off in offsets:
        for key, value in off.items():
            if isinstance(value, list) or isinstance(value, bool):
                params[key] = value
            else:
                params[key] = params.get(key, 0) + value
    for key, value in list(params.items()):
        if isinstance(value, (list, bool)):
            continue
        lo, hi = RANGES.get(key, (-1, 1))
        params[key] = round(min(max(value, lo), hi), 3)
    return params


def check_name(name: str) -> None:
    for bad in DENY:
        assert bad not in name.lower(), f"denied term {bad!r} in {name!r}"


def build_film(cid: str, tags: list) -> list:
    looks = []
    for name, tier, own_tags, swatch, params, stock in FILM:
        check_name(name)
        looks.append({
            "id": f"{cid}.{slug(name)}",
            "name": name,
            "collection": cid,
            "tier": tier,
            "tags": tags + [t for t in own_tags if t not in tags],
            "lut": None,
            "params": {**params, "film": stock},
            "swatch": swatch,
        })
    return looks


def build() -> dict:
    collections, looks = [], []
    for cid, cname, tagline, base, swatch, tags, names in COLLECTIONS:
        collections.append({"id": cid, "name": cname, "tagline": tagline})
        if cid == "film-analog":
            looks.extend(build_film(cid, tags))
            continue
        assert len(names) == 10, cid
        for i, name in enumerate(names):
            check_name(name)
            params = combine(base, VARIATIONS[i], SEASON_TINTS.get(name, {}))
            looks.append({
                "id": f"{cid}.{slug(name)}",
                "name": name,
                "collection": cid,
                "tier": "free" if i < FREE_PER_COLLECTION else "member",
                "tags": tags,
                "lut": None,
                "params": params,
                "swatch": swatch,
            })
    # Measured by NearestFreeLookTest over the sample photos; see its comment to refresh.
    nearest = json.loads(NEAREST.read_text(encoding="utf-8")) if NEAREST.exists() else {}
    for look in looks:
        if look["tier"] == "member" and look["id"] in nearest:
            look["nearestFree"] = nearest[look["id"]]
    return {"version": 2, "collections": collections, "looks": looks}


def main() -> int:
    text = json.dumps(build(), indent=2, sort_keys=True) + "\n"
    if "--check" in sys.argv:
        current = OUT.read_text() if OUT.exists() else ""
        if current != text:
            print("Looks/catalog.json is stale. Run tools/generate_catalog.py.")
            return 1
        print("Looks/catalog.json is up to date.")
        return 0
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(text)
    data = json.loads(text)
    free = sum(1 for look in data["looks"] if look["tier"] == "free")
    print(f"Wrote {len(data['looks'])} looks in {len(data['collections'])} collections ({free} free).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
