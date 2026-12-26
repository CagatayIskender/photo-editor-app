# Fonts

All fonts are under the SIL Open Font License 1.1 (see `licenses/`). Except
for Aurum Roman, the files are the unmodified static instances served by Google
Fonts, so their names (including the reserved name "Playfair Display") are used
as the licence allows.

Aurum Roman is Italiana with the Turkish letters it lacks (ğ Ğ ş Ş İ). Its
licence reserves the name "Italiana", so the changed font has its own.
`tools/generate_display_font.py` writes it from `tools/fonts/Italiana-Regular.ttf`.

| File | Used for |
|---|---|
| PlayfairDisplay-Medium.ttf, PlayfairDisplay-Italic.ttf | Display and editorial headings, text overlays |
| Inter-Regular/Medium/SemiBold.ttf | UI text |
| CormorantGaramond-MediumItalic.ttf | Text overlays |
| AurumRoman-Regular.ttf | Android editorial headings, text overlays |
| BodoniModa-Medium.ttf | Text overlays |

To add a font: drop the .ttf here, add it to `UIAppFonts` in `project.yml`, and
add an `OverlayFont` entry in `AurumCore/OverlayAssets.swift` using its PostScript name.
