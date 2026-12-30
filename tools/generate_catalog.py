#!/usr/bin/env python3
"""Builds Looks/catalog.json, the AURUM look catalogue.

Film & Analog is a set of individually authored film stocks (see FILM below
and FilmStock in AurumCore). Every other collection is one physical idea (a
lamp, a darkroom filter, a tape, a prism) and each look in it a different use
of that idea (see LOOKS and LookOptics in AurumCore). Values are deterministic,
so running the script twice gives identical output.

A look that is removed or renamed goes into tools/retired_looks.json with the
look that replaces it, so saved edits, presets and templates still open.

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
RETIRED = ROOT / "tools" / "retired_looks.json"

DENY = [
    "vsco", "huji", "dazz", "lightroom", "snapseed", "picsart", "prequel", "facetune",
    "kodak", "fuji", "polaroid", "ilford", "agfa", "instagram", "tiktok", "lomo",
    "portra", "ektar", "velvia", "tri-x", "hp5", "cinestill", "hasselblad", "leica",
]

# id, display name, tagline, tags shared by its looks
COLLECTIONS = [
    ("film-analog", "Film & Analog", "Grain, warmth and the honesty of a single frame.", ["film", "analog", "grain"]),
    ("cinematic", "Cinematic", "Teal shadows, amber skin, a story in every still.", ["cinematic", "movie", "dramatic"]),
    ("noir", "Noir", "Black and white, with a little velvet in the shadows.",
     ["bw", "monochrome", "black and white", "noir", "classic"]),
    ("haze", "Soft Haze", "Low contrast, lifted blacks, a slow afternoon.", ["dreamy", "haze", "soft", "airy"]),
    ("glow", "Glow & Bloom", "Light that lingers on skin and silk.", ["glow", "bloom", "radiant"]),
    ("retro", "Retro Tape", "Nineties home video, kept in a velvet box.", ["90s", "retro", "vhs", "camcorder", "tape"]),
    ("riviera", "Riviera", "Sun on stone, salt in the air.", ["summer", "sunny", "travel"]),
    ("nocturne", "Nocturne", "Deep shadows and cool, quiet light.", ["moody", "dark", "night", "shadow"]),
    ("prism", "Prism & Neon", "City light, refracted.", ["prism", "neon", "glass"]),
    ("seasons", "Seasons", "Collections for the calendar's best days.", ["seasonal", "holiday"]),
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

def tone(contrast, mid=1.0, white=0.95, black=0.004, purity=0.0, density=0.0, halation=0.0, size=1.0,
         softness=0.0, chroma=0.35, mono=None, dust=0.0, skin=0.0, **hue) -> dict:
    """A FilmStock for looks that are not film: each value may be one number or one per colour layer."""
    def three(v):
        return list(v) if isinstance(v, (list, tuple)) else [v] * 3
    stock = dict(contrast=three(contrast), mid=three(mid), white=three(white), black=three(black),
                 couplers=couplers(purity, **hue), density=density, halation=halation, halationSize=size,
                 softness=softness, grainChroma=chroma, dust=dust)
    if mono:
        stock["mono"] = mono
    if skin:
        stock["skin"] = skin
    return stock


# Every look outside film: (name, tier, tags, swatch, params, stock, optics).
# One idea per collection, one use of it per look, quiet to bold after the
# first, which is free and shows the idea whole. Tuned by eye on portraits of
# light and dark skin, a night street, food and a landscape, then measured:
# no two looks closer than 4 in mean Lab distance, no member look closer than
# 5 to a free one.
LOOKS = {
    # Colour separation: skin and surroundings pulled apart.
    "cinematic": [
        ("Opening Night", "free", ["teal", "orange", "skin", "amber"], ["#E6A468", "#123F4A"],
         dict(warmth=0.13, vignette=0.20),
         tone([1.70, 1.34, 1.04], mid=[0.84, 0.94, 0.98], white=[0.99, 0.92, 0.78], black=[0.001, 0.014, 0.020],
              purity=0.12, g_from_b=0.20, g_from_r=0.09, density=0.35, halation=0.15), None),
        ("Last Reel", "free", ["silver", "desaturated", "bleach", "hard"], ["#D9D6CE", "#17191A"],
         dict(exposure=0.12, warmth=-0.06, vignette=0.16, grain=0.16),
         tone([2.05, 2.0, 1.92], mid=[1.0, 1.05, 1.08], white=[0.97, 0.99, 0.98], black=[0.001, 0.002, 0.004], purity=-0.36, chroma=0.0, skin=0.9), None),
        ("Pastel Set", "member", ["pastel", "pink", "mint", "theatre", "airy"], ["#F3C6C4", "#8FBFB2"],
         dict(exposure=0.24, tint=0.04, fade=0.10),
         tone([1.34, 1.18, 1.16], mid=[1.24, 1.12, 1.12], white=[1.0, 0.90, 0.89], black=[0.004, 0.022, 0.020],
              purity=-0.14, b_from_g=0.22, g_from_b=0.10), None),
        ("Underpass", "member", ["sodium", "orange", "green", "street", "night"], ["#F0A030", "#1E3A22"],
         dict(warmth=0.42, tint=-0.10, vignette=0.30, grain=0.14),
         tone([1.70, 1.42, 1.30], mid=[1.06, 0.92, 0.44], white=[0.98, 0.86, 0.46], black=[0.003, 0.014, 0.006],
              purity=-0.18, density=0.3, halation=0.45, size=1.4), None),
        ("Night Shoot", "member", ["day for night", "blue", "cold", "moonlight"], ["#7FA0C8", "#0A1428"],
         dict(exposure=-0.34, warmth=-0.30, vignette=0.34),
         tone([1.42, 1.36, 1.22], mid=[0.66, 0.86, 1.22], white=[0.84, 0.92, 0.98], black=[0.001, 0.003, 0.010],
              purity=-0.24, g_from_b=0.05), None),
    ],
    # The filter in front of the lens decides how colours turn to grey.
    "noir": [
        ("Graphite", "free", ["red filter", "bright skin", "dramatic sky"], ["#E6E2DC", "#202022"],
         dict(exposure=0.10, grain=0.14, vignette=0.16),
         tone(1.72, mid=1.10, white=0.97, black=0.003, mono=[0.90, 0.10, 0.0], chroma=0.0), None),
        ("Silver Gelatin", "free", ["toned", "warm paper", "selenium", "print"], ["#D8C4A4", "#2A2630"],
         dict(exposure=0.02, grain=0.18, vignette=0.12),
         tone([1.28, 1.36, 1.52], mid=[1.14, 0.96, 0.74], white=[0.96, 0.89, 0.74], black=[0.014, 0.010, 0.016],
              mono=[0.30, 0.50, 0.20], chroma=0.0), None),
        ("Blue Plate", "member", ["orthochromatic", "freckles", "antique", "pale sky"], ["#D4D8DC", "#26282C"],
         dict(exposure=0.24, grain=0.10, vignette=0.10),
         tone([1.48, 1.46, 1.42], mid=[0.92, 0.96, 1.02], white=[0.91, 0.93, 0.95], black=[0.005, 0.006, 0.009],
              mono=[0.04, 0.40, 0.56], chroma=0.0), None),
        ("Chalk", "member", ["high key", "white", "airy", "minimal"], ["#FAF9F7", "#9A9A9A"],
         dict(exposure=0.50),
         tone(1.56, mid=1.45, white=0.99, black=0.004, mono=[0.55, 0.38, 0.07], chroma=0.0),
         dict(bloom=0.35, bloomSize=1.2, bloomThreshold=0.45)),
        ("Onyx", "member", ["low key", "dark", "dramatic", "single light"], ["#8A8A8C", "#050506"],
         dict(exposure=-0.06, grain=0.20, vignette=0.80),
         tone(2.05, mid=0.62, white=0.93, black=0.0005, mono=[0.62, 0.32, 0.06], chroma=0.0), None),
    ],
    # Air between the camera and the subject.
    "haze": [
        ("Chiffon", "free", ["milk glass", "bright", "diffused", "skin"], ["#F6EFEA", "#B9A9A6"],
         dict(exposure=0.22, warmth=0.03),
         tone(1.24, mid=[1.14, 1.09, 1.06], white=0.98, black=0.008, purity=-0.04),
         dict(mist=0.42, mistSize=1.0, edgeBlur=0.5, veil=0.06, veilTint=[1.0, 0.95, 0.93], bloom=0.5, bloomSize=1.4)),
        ("Velours", "free", ["matte", "faded", "linen", "warm white"], ["#E6D8C2", "#7A6C62"],
         dict(warmth=0.16, exposure=0.10, fade=0.46, grain=0.12),
         tone([1.16, 1.12, 1.06], mid=[1.14, 1.02, 0.88], white=[0.94, 0.89, 0.78], black=[0.016, 0.012, 0.012],
              purity=-0.08), None),
        ("Morning Room", "member", ["dust", "window light", "warm", "golden"], ["#F6D49A", "#7E5E46"],
         dict(warmth=0.16, exposure=0.02),
         tone([1.30, 1.24, 1.18], mid=[1.05, 0.96, 0.84], white=[0.98, 0.93, 0.80], black=0.006, purity=0.02),
         dict(veil=0.21, veilTint=[1.0, 0.70, 0.36], veilShape=2, bloom=0.2)),
        ("Low Cloud", "member", ["fog", "mist", "grey", "blue", "quiet"], ["#C9D3DA", "#5F6E7A"],
         dict(warmth=-0.12),
         tone([1.16, 1.14, 1.10], mid=[0.92, 0.98, 1.06], white=[0.90, 0.93, 0.95], black=0.008, purity=-0.24),
         dict(veil=0.25, veilTint=[0.50, 0.59, 0.68], veilShape=1, mist=0.18, mistSize=1.4)),
        ("Rain Window", "member", ["rain", "cool", "blurred edges", "melancholy"], ["#8FA6A8", "#23343A"],
         dict(warmth=-0.18, tint=-0.08, exposure=-0.08, fade=0.16),
         tone([1.28, 1.20, 1.14], mid=[0.72, 0.88, 0.92], white=[0.84, 0.92, 0.92], black=[0.004, 0.010, 0.013],
              purity=-0.40, g_from_b=0.05),
         dict(edgeBlur=1.0, mistSize=1.7, mist=0.10, veil=0.07, veilTint=[0.45, 0.60, 0.64], veilShape=3)),
    ],
    # A diffusion filter on the lens: bright things spill, eyes stay sharp.
    "glow": [
        ("Gilt", "free", ["golden", "warm", "black mist", "skin"], ["#F2D79A", "#8A5A2A"],
         dict(warmth=0.20, exposure=0.04, vignette=0.10),
         tone([1.42, 1.34, 1.26], mid=[1.06, 0.95, 0.78], white=[0.99, 0.93, 0.78], black=[0.003, 0.002, 0.003],
              purity=0.10, g_from_r=0.05, density=0.2),
         dict(bloom=1.0, bloomSize=1.3, bloomThreshold=0.08, bloomTint=[1.0, 0.74, 0.38], mist=0.14, mistSize=0.9)),
        ("Candlelight", "free", ["candle", "warm", "dark", "intimate"], ["#F29A3E", "#2A0F06"],
         dict(warmth=0.46, exposure=-0.10, vignette=0.80),
         tone([1.40, 1.48, 1.62], mid=[1.02, 0.66, 0.34], white=[0.99, 0.84, 0.52], black=[0.004, 0.001, 0.001],
              purity=-0.10, density=0.2),
         dict(bloom=0.75, bloomSize=1.4, bloomThreshold=0.14, bloomTint=[1.0, 0.52, 0.18])),
        ("Lumière", "member", ["white mist", "dreamy", "bridal", "bright"], ["#FFF6EC", "#C9A99A"],
         dict(exposure=0.26),
         tone([1.18, 1.16, 1.14], mid=[1.06, 1.02, 1.0], white=0.99, black=0.012, purity=0.06),
         dict(bloom=1.0, bloomSize=2.0, bloomThreshold=0.08, bloomTint=[1.0, 0.95, 0.92], mist=0.30, mistSize=1.6)),
        ("Champagne", "member", ["star", "sparkle", "party", "glitter", "diamond"], ["#F6E3B8", "#3A2C1E"],
         dict(warmth=0.06, exposure=0.02, vignette=0.14),
         tone([1.62, 1.56, 1.46], mid=[0.92, 0.84, 0.74], white=[1.0, 0.96, 0.84], black=0.002, purity=-0.12),
         dict(star=1.0, bloom=0.45, bloomSize=0.7, bloomThreshold=0.3, bloomTint=[1.0, 0.84, 0.54])),
        ("Eclipse", "member", ["halo", "red", "ring", "halation", "bold"], ["#FF5A2A", "#14080A"],
         dict(warmth=-0.04, exposure=0.02, vignette=0.24),
         tone([1.66, 1.62, 1.48], mid=[0.96, 0.78, 0.80], white=[0.98, 0.95, 0.92], black=0.002, purity=0.10, halation=1.0, size=2.0),
         dict(bloom=0.9, bloomSize=1.1, bloomThreshold=0.18, bloomTint=[1.0, 0.16, 0.06])),
    ],
    # A video signal, not a warm filter.
    "retro": [
        ("Rewind", "free", ["home video", "colour fringe", "outlined"], ["#C9B6D6", "#2E2A5A"],
         dict(exposure=0.22, warmth=-0.08, tint=0.06, grain=0.30, grainSize=1.8, fade=0.10),
         tone([1.50, 1.46, 1.42], mid=[1.0, 0.98, 1.06], white=0.99, black=[0.010, 0.008, 0.016], purity=0.16, chroma=0.8),
         dict(smear=0.8, ringing=0.85, frame=1, bloom=0.4, bloomSize=0.8, bloomThreshold=0.5)),
        ("Tracking", "free", ["glitch", "noise", "torn", "damaged"], ["#A8B6C4", "#1E2430"],
         dict(exposure=0.02, warmth=-0.20, grain=0.50, grainSize=1.9, fade=0.24),
         tone([1.30, 1.36, 1.30], mid=[0.80, 0.96, 1.08], white=[0.92, 0.96, 0.98], black=[0.006, 0.012, 0.020], purity=-0.16, chroma=0.9),
         dict(smear=1.0, ringing=0.6, tear=1.0, tapeNoise=1.0, echo=0.35)),
        ("Third Copy", "member", ["faded", "ghost", "long play", "memory"], ["#E0B8A0", "#5A4A58"],
         dict(exposure=0.10, warmth=0.12, tint=0.16, grain=0.44, grainSize=2.0, fade=0.34),
         tone([1.20, 1.26, 1.22], mid=[1.22, 0.96, 0.98], white=[0.94, 0.84, 0.80], black=[0.030, 0.016, 0.026], purity=-0.12, chroma=0.7),
         dict(smear=1.0, echo=1.0, mist=0.25, mistSize=0.4, tapeNoise=0.2)),
        ("Arcade", "member", ["television", "phosphor", "scan lines", "screen", "crt"], ["#6AE0D0", "#1A1030"],
         dict(exposure=0.22, warmth=-0.10),
         tone([1.95, 1.88, 1.84], mid=[1.06, 1.14, 1.26], white=1.0, black=[0.004, 0.004, 0.010], purity=0.24),
         dict(lines=0.7, phosphor=0.7, frame=2, bloom=0.55, bloomSize=0.7, bloomThreshold=0.25, smear=0.25)),
        ("Two Megapixels", "member", ["y2k", "2000s", "digital camera", "flash", "cool white"], ["#EAF2FA", "#2A3440"],
         dict(exposure=0.32, warmth=-0.20, grain=0.42, grainSize=2.0, vignette=0.55),
         tone([1.90, 1.86, 1.74], mid=[1.0, 1.06, 1.12], white=[0.99, 1.0, 1.0], black=[0.002, 0.003, 0.006], purity=0.12, chroma=1.0),
         dict(ringing=1.0)),
    ],
    # Hard southern light on named materials.
    "riviera": [
        ("Riviera", "free", ["noon", "vivid", "white stone", "turquoise", "sea"], ["#F6EFDC", "#1E8A9A"],
         dict(exposure=0.24, warmth=0.05),
         tone([1.54, 1.48, 1.44], mid=[1.06, 1.06, 1.0], white=[0.99, 0.98, 0.94], black=[0.002, 0.003, 0.005],
              purity=0.26, g_from_b=0.28, density=0.35), None),
        ("Lido", "free", ["pool", "cyan", "aqua", "cool"], ["#7FDCE0", "#0E5A6E"],
         dict(exposure=0.16, warmth=-0.24, tint=-0.12),
         tone([1.28, 1.20, 1.16], mid=[0.80, 1.14, 1.20], white=[0.94, 0.99, 0.98], black=[0.002, 0.018, 0.026],
              purity=0.20, g_from_b=0.26, b_from_g=0.10, density=0.2), None),
        ("Limoncello", "member", ["yellow", "lemon", "bright", "citrus"], ["#F6E05A", "#8AA6B8"],
         dict(exposure=0.24, warmth=0.24, tint=-0.10),
         tone([1.30, 1.28, 1.70], mid=[1.12, 1.14, 0.60], white=[0.99, 0.97, 0.66], black=[0.006, 0.010, 0.030],
              purity=0.16, g_from_r=0.05), None),
        ("Terracotta", "member", ["red", "orange", "clay", "olive", "earth"], ["#C8542E", "#4E5A2A"],
         dict(exposure=0.12, warmth=0.24, tint=0.04, vignette=0.12),
         tone([1.36, 1.42, 1.44], mid=[1.10, 0.74, 0.58], white=[0.95, 0.86, 0.74], black=[0.010, 0.004, 0.003],
              purity=0.16, r_from_g=0.14, density=0.7), None),
        ("Late Sun", "member", ["sunset", "gold", "plum", "golden hour"], ["#F6B45A", "#4A2448"],
         dict(exposure=0.06, warmth=0.26, tint=0.12),
         tone([1.36, 1.44, 1.12], mid=[1.16, 0.84, 0.84], white=[1.0, 0.90, 0.64], black=[0.014, 0.003, 0.024],
              purity=0.18, density=0.3),
         dict(veil=0.09, veilTint=[1.0, 0.50, 0.16], veilShape=2)),
    ],
    # Which lamp is on.
    "nocturne": [
        ("Nocturne", "free", ["moon", "silver", "blue", "cool"], ["#9AB0C8", "#0E1622"],
         dict(exposure=-0.05, warmth=-0.22, vignette=0.38),
         tone([1.62, 1.54, 1.42], mid=[0.64, 0.72, 0.84], white=[0.90, 0.95, 1.0], black=[0.0005, 0.001, 0.003],
              purity=-0.38, chroma=0.1, skin=1.0), None),
        ("Velvet Hour", "free", ["red", "warm black", "wine", "opera"], ["#B03A3E", "#160608"],
         dict(exposure=0.02, warmth=0.12, tint=0.14, vignette=0.50),
         tone([1.44, 1.74, 1.66], mid=[0.90, 0.54, 0.52], white=[0.95, 0.80, 0.74], black=[0.008, 0.001, 0.002],
              purity=0.06, density=0.6, skin=0.85), None),
        ("Lamplight", "member", ["tungsten", "amber", "blue window", "interior"], ["#F0B060", "#122448"],
         dict(exposure=-0.04, warmth=0.08, vignette=0.24),
         tone([1.96, 1.50, 0.98], mid=[0.92, 0.74, 0.66], white=[1.0, 0.88, 0.54], black=[0.001, 0.003, 0.016],
              purity=0.10, halation=0.25, density=0.2), None),
        ("Neon Rain", "member", ["neon", "magenta", "cyan", "city", "wet"], ["#F04AA8", "#0A3A5A"],
         dict(exposure=0.04, tint=0.22, warmth=-0.16, vignette=0.24),
         tone([1.76, 1.62, 1.30], mid=[0.92, 0.60, 1.06], white=[1.0, 0.84, 0.99], black=[0.002, 0.006, 0.024],
              purity=0.20, b_from_g=0.12, g_from_b=0.06, density=0.4),
         dict(bloom=0.6, bloomSize=1.0, bloomThreshold=0.25, bloomTint=[1.0, 0.40, 0.86])),
        ("Last Train", "member", ["fluorescent", "green", "flat", "subway", "street"], ["#C8DCA8", "#1E3A30"],
         dict(exposure=0.02, tint=-0.30, warmth=-0.06, vignette=0.12, grain=0.14),
         tone([1.22, 1.16, 1.18], mid=[0.70, 0.96, 0.66], white=[0.88, 0.96, 0.78], black=[0.003, 0.014, 0.009],
              purity=-0.22, b_from_g=0.05), None),
    ],
    # Glass in front of the lens.
    "prism": [
        ("Prism", "free", ["refraction", "colour split", "chromatic", "edges"], ["#D9B8F0", "#2A3E8A"],
         dict(exposure=0.08, vignette=0.06),
         tone([1.40, 1.38, 1.32], mid=[1.0, 0.94, 1.14], white=[0.98, 0.95, 1.0], black=[0.004, 0.003, 0.010], purity=0.24),
         dict(split=0.9, edgeBlur=0.25, mistSize=0.5, bloom=0.2)),
        ("Spectre", "free", ["rainbow", "spectrum", "flare", "band"], ["#F0C0D0", "#5A8AD0"],
         dict(exposure=0.10, warmth=0.03),
         tone(1.26, mid=[1.06, 1.0, 1.04], white=[0.99, 0.96, 0.96], black=[0.005, 0.004, 0.008], purity=0.08),
         dict(spectrum=0.44, mist=0.12, mistSize=0.8, bloom=0.3, bloomTint=[1.0, 0.86, 0.92])),
        ("Double Take", "member", ["double exposure", "ghost", "multiple", "motion"], ["#E8D8C8", "#3E3A56"],
         dict(exposure=0.10, warmth=0.04, vignette=0.10),
         tone([1.34, 1.36, 1.22], mid=[1.04, 0.92, 0.86], white=[0.99, 0.94, 0.86], black=[0.003, 0.003, 0.010], purity=0.10),
         dict(ghost=1.0)),
        ("Electric Rose", "member", ["gel", "magenta", "cyan", "neon", "studio", "party"], ["#FF3AA0", "#14C8E0"],
         dict(exposure=0.12, vignette=0.14),
         tone([1.52, 1.46, 1.44], mid=[0.98, 0.92, 1.0], white=0.99, black=[0.002, 0.002, 0.006], purity=0.12),
         dict(gel=0.88, gelLeft=[1.75, 0.34, 1.10], gelRight=[0.26, 1.18, 1.55], bloom=0.2)),
        ("Glasshouse", "member", ["kaleidoscope", "facets", "mirror", "crystal"], ["#C8E0E8", "#5A3A7A"],
         dict(exposure=0.06),
         tone([1.38, 1.34, 1.30], mid=[0.94, 1.0, 1.10], white=[0.97, 0.98, 1.0], black=[0.003, 0.005, 0.010], purity=0.14),
         dict(facets=1.0, split=0.55, bloom=0.3)),
    ],
    # Weather and materials.
    "seasons": [
        ("First Snow", "free", ["winter", "snow", "white", "bright", "cool"], ["#EEF3F8", "#8A9AAC"],
         dict(exposure=0.40, warmth=-0.10, fade=0.06),
         tone([1.30, 1.28, 1.22], mid=[1.18, 1.24, 1.34], white=[0.97, 0.99, 1.0], black=[0.005, 0.007, 0.012], purity=-0.20), None),
        ("Frost", "free", ["winter", "ice", "blue", "hard light", "cold", "frosted glass"], ["#A8CCF0", "#16365E"],
         dict(exposure=0.10, warmth=-0.34),
         tone([1.74, 1.60, 1.36], mid=[0.76, 0.97, 1.24], white=[0.94, 0.98, 1.0], black=[0.001, 0.006, 0.020],
              purity=-0.06, g_from_b=0.08),
         # Ice creeps in from the edges of the pane; the middle stays clear and hard.
         dict(edgeBlur=1.0, mistSize=1.5, veil=0.10, veilTint=[0.62, 0.80, 1.0], veilShape=3)),
        ("Valentine", "member", ["pink", "rose", "love", "blush", "soft"], ["#F6A8B8", "#8A3A50"],
         dict(exposure=0.16, tint=0.22, warmth=0.08, fade=0.08),
         tone([1.22, 1.32, 1.22], mid=[1.30, 0.90, 1.00], white=[1.0, 0.89, 0.91], black=[0.012, 0.004, 0.010], purity=0.08),
         # Rose light from one side, peach from the other, through a soft lens.
         dict(gel=0.55, gelLeft=[1.50, 0.62, 1.00], gelRight=[1.24, 0.98, 0.72], mist=0.24, mistSize=1.2,
              bloom=0.55, bloomSize=1.5, bloomThreshold=0.18, bloomTint=[1.0, 0.60, 0.70])),
        ("Harvest", "member", ["autumn", "fall", "brown", "gold", "leaves", "low sun", "dusk"], ["#D9A23E", "#5A3E5C"],
         dict(warmth=0.20, exposure=0.14, vignette=0.20, grain=0.16),
         tone([1.40, 1.38, 1.48], mid=[1.02, 0.80, 0.52], white=[0.98, 0.86, 0.58], black=[0.012, 0.005, 0.003],
              purity=-0.10, r_from_g=0.16, g_from_b=0.10, density=0.3, dust=0.42, skin=0.3),
         # The last hour in the fields: a gold sun low on the left, violet dusk already on the right, and chaff in the air.
         dict(gel=1.0, gelLeft=[1.85, 1.10, 0.34], gelRight=[0.52, 0.40, 0.86], veil=0.17, veilTint=[1.0, 0.60, 0.18], veilShape=2,
              bloom=0.45, bloomSize=1.6, bloomThreshold=0.25, bloomTint=[1.0, 0.66, 0.26])),
        ("Evergreen", "member", ["winter", "green", "forest", "pine", "holiday", "mist", "fog"], ["#8FA99A", "#0F3A2C"],
         dict(warmth=0.02, tint=-0.14, exposure=0.04, vignette=0.12),
         tone([1.90, 1.70, 1.76], mid=[0.68, 0.80, 0.60], white=[0.96, 0.95, 0.84], black=[0.001, 0.012, 0.007],
              purity=0.14, b_from_g=0.06, g_from_b=0.26, density=0.4, skin=0.7),
         # Silver mist sinks into a pine wood: pale above, deep and clear below, and blues turn to teal.
         dict(veil=0.32, veilTint=[0.56, 0.63, 0.60], veilShape=1, mist=0.18, mistSize=1.6)),
        ("Mulled", "member", ["winter", "wine", "spice", "red", "holiday", "fireside"], ["#A8342E", "#2C0A14"],
         dict(warmth=0.20, tint=0.12, exposure=0.02, vignette=0.55),
         tone([1.36, 1.60, 1.28], mid=[1.16, 0.66, 0.62], white=[1.0, 0.84, 0.58], black=[0.014, 0.002, 0.014],
              purity=0.10, g_from_r=0.04, density=0.4, halation=0.6, size=1.8, skin=0.5),
         # Firelight: whatever is bright glows red and the room falls dark around it.
         dict(bloom=0.95, bloomSize=1.8, bloomThreshold=0.12, bloomTint=[1.0, 0.36, 0.14])),
        ("New Year", "member", ["star", "midnight", "gold", "fireworks", "sparkle", "party"], ["#F2D27A", "#0A0E20"],
         dict(exposure=-0.04, vignette=0.40),
         tone([2.00, 1.76, 1.34], mid=[0.76, 0.66, 0.62], white=[1.0, 0.92, 0.70], black=[0.0005, 0.002, 0.010],
              purity=0.0),
         dict(star=0.9, bloom=0.4, bloomSize=1.0, bloomThreshold=0.3, bloomTint=[1.0, 0.80, 0.44])),
    ],
}

# What is seen in each look, in at most six words: a name alone does not say
# what a look does. Translations are in App/Localizable.xcstrings.
SEEN = {
    "Linen": "Creamy whites, soft warm skin",
    "Night Bus": "Red halos, cool teal night",
    "Flash & Run": "Hard flash, dark corners, coarse grain",
    "Sunday Roll": "Golden light, honeyed shadows",
    "Slide Night": "Deep blacks, rich colour",
    "Corner Store": "Green-tinted shadows, visible grain",
    "Contact Sheet": "Crisp black and white, fine grain",
    "Matinee": "Dense teal shadows, soft amber light",
    "Peel Apart": "Pale pastels, milky shadows",
    "Seaside Roll": "Airy pastels, sea-glass blues",
    "Gas Station": "Green night, glowing reds, heavy grain",
    "Darkroom": "Inky black and white, heavy grain",
    "Half Frame": "Coarse warm grain, softened detail",
    "Postcard": "Vivid blue skies, sunny colour",
    "Amber Leader": "Orange light leak, golden warmth",
    "Silver Kept": "Nearly grey, hard and gritty",
    "Keepsake": "Faded pink warmth, specks of dust",
    "Home Reel": "Dusty, soft, dark at the edges",
    "Cross Street": "Yellow-green light, deep blue shadows",
    "Box Camera": "Very dark corners, soft focus",
    "Snowmelt": "Pale cool blues, quiet colour",
    "Plate Glass": "Sepia tones, dark edges, dust",
    "Past Date": "Pink-violet haze, heavy grain",
    "Red Room": "Everything in red and orange",
    "Opening Night": "Teal shadows, amber skin",
    "Last Reel": "Silvery colour, hard contrast",
    "Pastel Set": "Powder pink light, mint shadows",
    "Underpass": "Orange street light, dark green shadows",
    "Night Shoot": "Daylight turned to blue night",
    "Graphite": "Black and white with bright skin",
    "Silver Gelatin": "Black and white on warm paper",
    "Blue Plate": "Black and white with pale skies",
    "Chalk": "Almost white, only outlines remain",
    "Onyx": "Almost black, lit in the middle",
    "Chiffon": "Bright, milky, gently blurred",
    "Velours": "Matte, faded, warm whites",
    "Morning Room": "Golden light from the left",
    "Low Cloud": "Grey-blue fog from above",
    "Rain Window": "Cool and muted, blurred edges",
    "Gilt": "Golden glow around bright areas",
    "Candlelight": "Dark room, warm orange glow",
    "Lumière": "White glow, soft lifted shadows",
    "Champagne": "Stars on small bright lights",
    "Eclipse": "Red glow around bright edges",
    "Rewind": "Colour fringes, hard outlines",
    "Tracking": "Torn band, white tape noise",
    "Third Copy": "Faded pink with doubled edges",
    "Arcade": "Screen lines, glowing colour stripes",
    "Two Megapixels": "Cold flash, over-sharp edges",
    "Riviera": "White stone, turquoise sea",
    "Lido": "Pool blue over everything",
    "Limoncello": "Lemon-yellow light",
    "Terracotta": "Clay reds, olive greens",
    "Late Sun": "Low gold sun, plum shadows",
    "Nocturne": "Moonlit silver blue, little colour",
    "Velvet Hour": "Wine-red dark, warm skin",
    "Lamplight": "Amber lamps, deep blue shadows",
    "Neon Rain": "Magenta glow, violet night",
    "Last Train": "Flat green tube light",
    "Prism": "Rainbow fringes towards the edges",
    "Spectre": "Rainbow across the lower corner",
    "Double Take": "Two pale copies beside the subject",
    "Electric Rose": "Pink light left, cyan right",
    "Glasshouse": "Mirrored facets around the middle",
    "First Snow": "Bright, cool, almost white",
    "Frost": "Icy blue, frosted at the edges",
    "Valentine": "Rose light, soft pink glow",
    "Harvest": "Low gold sun, violet dusk",
    "Evergreen": "Silver mist over deep pines",
    "Mulled": "Wine reds and firelight",
    "New Year": "Gold stars on midnight dark",
}


def slug(name: str) -> str:
    out = "".join(c.lower() if c.isalnum() else "-" for c in name)
    while "--" in out:
        out = out.replace("--", "-")
    return out.strip("-")


# Names used again for a different picture. Their old ids stay retired, so an
# edit made with the old look does not suddenly turn into a kaleidoscope.
REUSED_NAMES = {
    "cinematic.last-reel", "cinematic.night-shoot", "noir.onyx", "noir.chalk", "haze.morning-room", "glow.champagne",
    "retro.tracking", "retro.arcade", "nocturne.velvet-hour", "prism.spectre", "prism.electric-rose",
    "prism.glasshouse", "seasons.new-year",
}


def check_name(name: str) -> None:
    for bad in DENY:
        assert bad not in name.lower(), f"denied term {bad!r} in {name!r}"


def entry(cid: str, tags: list, name: str, tier: str, own_tags: list, swatch: list, params: dict) -> dict:
    check_name(name)
    look_id = f"{cid}.{slug(name)}"
    return {
        "id": look_id + "-2" if look_id in REUSED_NAMES else look_id,
        "name": name,
        "line": SEEN[name],
        "collection": cid,
        "tier": tier,
        "tags": tags + [t for t in own_tags if t not in tags],
        "lut": None,
        "params": params,
        "swatch": swatch,
    }


def build() -> dict:
    collections, looks = [], []
    for cid, cname, tagline, tags in COLLECTIONS:
        collections.append({"id": cid, "name": cname, "tagline": tagline})
        if cid == "film-analog":
            for name, tier, own_tags, swatch, params, stock in FILM:
                looks.append(entry(cid, tags, name, tier, own_tags, swatch, {**params, "film": stock}))
        else:
            for name, tier, own_tags, swatch, params, stock, optics in LOOKS[cid]:
                extra = {"optics": optics} if optics else {}
                looks.append(entry(cid, tags, name, tier, own_tags, swatch, {**params, "film": stock, **extra}))
    # Measured by NearestFreeLookTest over the sample photos; see its comment to refresh.
    nearest = json.loads(NEAREST.read_text(encoding="utf-8")) if NEAREST.exists() else {}
    for look in looks:
        if look["tier"] == "member" and look["id"] in nearest:
            look["nearestFree"] = nearest[look["id"]]
    ids = {look["id"]: look for look in looks}
    retired = json.loads(RETIRED.read_text(encoding="utf-8")) if RETIRED.exists() else {}
    for old, new in retired.items():
        assert old not in ids, f"{old} is retired but still in the catalogue"
        assert new in ids, f"{old} points to {new}, which does not exist"
    return {"version": 3, "collections": collections, "looks": looks, "retired": retired}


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
