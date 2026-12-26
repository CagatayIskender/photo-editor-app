#!/usr/bin/env python3
"""Writes App/Fonts/AurumRoman-Regular.ttf: Italiana with the Turkish letters it lacks.

Italiana (SIL OFL 1.1) has no ğ Ğ ş Ş İ, so Turkish headings mixed two fonts.
This adds them, built from the font's own cedilla and dot plus a breve drawn to
its contrast, and copies the kerning of the base letters. The licence reserves
the name "Italiana" for the original, so the result has a name of its own.

Needs fonttools. Run from the repo root:  python3 tools/generate_display_font.py
"""
import copy
import os

from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.ttLib import TTFont

ROOT = os.path.join(os.path.dirname(__file__), "..")
SOURCE = os.path.join(ROOT, "tools", "fonts", "Italiana-Regular.ttf")
TARGET = os.path.join(ROOT, "App", "Fonts", "AurumRoman-Regular.ttf")
FAMILY, POSTSCRIPT = "Aurum Roman", "AurumRoman-Regular"

CAP_RAISE = 150  # The font lifts its own dots by this much over capitals (ö to Ö).

# new glyph: (base, mark, x offset, y offset, character)
LETTERS = {
    "gbreve": ("g", "breve", 240, 0, "ğ"),
    "Gbreve": ("G", "breve", 372, CAP_RAISE, "Ğ"),
    "scedilla": ("s", "cedilla", 72, 0, "ş"),
    "Scedilla": ("S", "cedilla", 122, 0, "Ş"),
    "Idotaccent": ("I", "dotaccent", 159, CAP_RAISE, "İ"),
}


def draw_breve():
    """A shallow bowl: hairline tips, weight at the bottom, centred on x = 0."""
    pen = TTGlyphPen(None)
    pen.moveTo((-92, 697))
    pen.qCurveTo((-80, 606), (0, 606))
    pen.qCurveTo((80, 606), (92, 697))
    pen.lineTo((82, 697))
    pen.qCurveTo((66, 645), (0, 645))
    pen.qCurveTo((-66, 645), (-82, 697))
    pen.closePath()
    return pen.glyph()


def draw_dot(font):
    """The dot of the font's own i, centred on x = 0."""
    glyf = font["glyf"]
    coords, ends, flags = glyf["i"].getCoordinates(glyf)
    points = [(x, y, f) for (x, y), f in zip(coords[ends[0] + 1:], flags[ends[0] + 1:])]
    centre = (min(x for x, _, _ in points) + max(x for x, _, _ in points)) / 2
    pen = TTGlyphPen(None)
    # Every point is off the curve, which a quadratic closed curve allows.
    pen.qCurveTo(*[(round(x - centre), y) for x, y, _ in points], None)
    pen.closePath()
    return pen.glyph()


def add_glyph(font, name, glyph, width, character=None):
    font["glyf"][name] = glyph  # Also appends the name to the glyph order.
    glyph.recalcBounds(font["glyf"])
    font["hmtx"][name] = (width, glyph.xMin)
    if character:
        for table in font["cmap"].tables:
            if table.isUnicode():
                table.cmap[ord(character)] = name


def copy_kerning(font, same_as):
    """Gives each new letter the kerning of its base letter, on both sides."""
    for lookup in font["GPOS"].table.LookupList.Lookup:
        for sub in lookup.SubTable:
            glyphs = sub.Coverage.glyphs
            if sub.Format == 1:
                for pairs in sub.PairSet:
                    second = {r.SecondGlyph: r for r in pairs.PairValueRecord}
                    for new, base in same_as.items():
                        if base in second:
                            record = copy.deepcopy(second[base])
                            record.SecondGlyph = new
                            pairs.PairValueRecord.append(record)
                    pairs.PairValueRecord.sort(key=lambda r: font.getGlyphID(r.SecondGlyph))
                    pairs.PairValueCount = len(pairs.PairValueRecord)
            else:
                for new, base in same_as.items():
                    if base in sub.ClassDef2.classDefs:
                        sub.ClassDef2.classDefs[new] = sub.ClassDef2.classDefs[base]
            # New glyphs come last in glyph order, so appending keeps coverage sorted.
            for new, base in same_as.items():
                if base not in glyphs:
                    continue
                if sub.Format == 1:
                    sub.PairSet.append(copy.deepcopy(sub.PairSet[glyphs.index(base)]))
                    sub.PairSetCount = len(sub.PairSet)
                elif base in sub.ClassDef1.classDefs:
                    sub.ClassDef1.classDefs[new] = sub.ClassDef1.classDefs[base]
                glyphs.append(new)


def rename(font):
    names = font["name"]
    values = {1: FAMILY, 3: f"1.100;{POSTSCRIPT}", 4: FAMILY, 5: "Version 1.100", 6: POSTSCRIPT}
    for record in list(names.names):
        if record.nameID in values:
            record.string = values[record.nameID]
        elif record.nameID == 7:  # The trademark belongs to the original.
            names.names.remove(record)


def main():
    font = TTFont(SOURCE, recalcTimestamp=False)
    # The old signature and FontForge's timestamps describe the original file.
    for tag in ("DSIG", "FFTM"):
        if tag in font:
            del font[tag]
    add_glyph(font, "breve", draw_breve(), 260, "˘")
    add_glyph(font, "dotaccent", draw_dot(font), 260, "˙")
    for name, (base, mark, dx, dy, character) in LETTERS.items():
        pen = TTGlyphPen(font.getGlyphSet())
        pen.addComponent(base, (1, 0, 0, 1, 0, 0))
        pen.addComponent(mark, (1, 0, 0, 1, dx, dy))
        add_glyph(font, name, pen.glyph(), font["hmtx"][base][0], character)
    copy_kerning(font, {name: spec[0] for name, spec in LETTERS.items()})
    rename(font)
    font.save(TARGET)
    print(f"wrote {os.path.relpath(TARGET, ROOT)}: {len(font.getGlyphOrder())} glyphs")


if __name__ == "__main__":
    main()
