"""Regenerates the SVG brand assets of AportIQ (direction C, monogram). Not part of the app build.

Usage: python design/brand/build_brand.py <SpaceGrotesk[wght].ttf>
Needs fontTools. Space Grotesk is licensed under the SIL OFL 1.1; the wordmark is outlined from it, so no font
file ships with the app or the repository.
"""
import sys
from pathlib import Path

from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

OUT = Path(__file__).parent
GRAPHITE, CREAM, AMBER, INK = "#1F2328", "#F2EFE9", "#F2A93B", "#14171A"

# The symbol lives in a 108x108 adaptive-icon grid; everything important sits inside the central 66x66 safe zone.
RING = '<circle cx="54" cy="56" r="17" fill="none" stroke="{c}" stroke-width="7"/>'
STEM = '<line x1="71" y1="39" x2="71" y2="82" stroke="{c}" stroke-width="7" stroke-linecap="round"/>'
DOT = '<circle cx="71" cy="27" r="5.5" fill="{d}"/>'


def symbol(body: str, dot: str) -> str:
    return RING.format(c=body) + STEM.format(c=body) + DOT.format(d=dot)


def svg(width: int, height: int, view: str, inner: str, title: str) -> str:
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="{view}" '
            f'role="img" aria-label="{title}">\n{inner}\n</svg>\n')


def outline(font_path: str, text: str, weight: int, size: float, x0: float, baseline: float, spacing: float):
    """The outlined path of ``text`` at one weight and its width (kerning is not applied: the lines are short)."""
    font = instantiateVariableFont(TTFont(font_path), {"wght": weight})
    glyphs, cmap, hmtx = font.getGlyphSet(), font.getBestCmap(), font["hmtx"]
    scale, x, d = size / font["head"].unitsPerEm, x0, []
    for char in text:
        name = cmap[ord(char)]
        pen = SVGPathPen(glyphs)
        glyphs[name].draw(TransformPen(pen, (scale, 0, 0, -scale, x, baseline)))
        d.append(pen.getCommands())
        x += hmtx[name][0] * scale + spacing
    return " ".join(d), x - spacing - x0


def word_paths(font_path: str, size: float, x0: float, baseline: float, spacing: float) -> tuple[str, str, float]:
    """Outlined paths for 'Aport' (Medium) and 'IQ' (Bold) and the total width."""
    aport, aport_width = outline(font_path, "Aport", 500, size, x0, baseline, spacing)
    iq, iq_width = outline(font_path, "IQ", 700, size, x0 + aport_width + spacing, baseline, spacing)
    return aport, iq, aport_width + spacing + iq_width


def main(font_path: str) -> None:
    sym_dark = symbol(CREAM, AMBER)
    (OUT / "icon.svg").write_text(svg(512, 512, "0 0 108 108", f'<rect width="108" height="108" fill="{GRAPHITE}"/>\n{sym_dark}', "AportIQ"))
    (OUT / "symbol-foreground.svg").write_text(svg(108, 108, "0 0 108 108", sym_dark, "Símbolo de AportIQ"))
    (OUT / "symbol-monochrome.svg").write_text(svg(108, 108, "0 0 108 108", symbol("#000000", "#000000"), "Símbolo monocromo de AportIQ"))

    aport, iq, width = word_paths(font_path, 100, 0, 78, -1.5)
    for tag, base, accent in (("light", INK, INK), ("dark", CREAM, AMBER)):
        inner = f'<path d="{aport}" fill="{base}"/>\n<path d="{iq}" fill="{accent}"/>'
        (OUT / f"wordmark-{tag}.svg").write_text(svg(round(width), 100, f"0 0 {round(width)} 100", inner, "AportIQ"))
        aport2, iq2, width2 = word_paths(font_path, 64, 84, 74, -1.0)
        total = round(width2 + 84 + 8)
        inner = (f'<rect x="8" y="8" width="64" height="64" rx="14" fill="{GRAPHITE}" stroke="{CREAM}" stroke-opacity="0.25"/>\n'
                 f'<g transform="translate(8 8) scale(0.5926)">{sym_dark}</g>\n'
                 f'<path d="{aport2}" fill="{base}"/>\n<path d="{iq2}" fill="{accent}"/>')
        (OUT / f"lockup-{tag}.svg").write_text(svg(total, 80, f"0 0 {total} 80", inner, "AportIQ"))

    aport3, iq3, width3 = word_paths(font_path, 96, 70, 270, -1.5)
    tagline_path, _ = outline(font_path, "Análisis y gestión de inversiones, bajo tu control.", 500, 28, 72, 330, 0)
    feature = (f'<rect width="1024" height="500" fill="{GRAPHITE}"/>\n'
               f'<g transform="translate(560 -30) scale(4.4)">{sym_dark}</g>\n'
               f'<path d="{aport3}" fill="{CREAM}"/>\n<path d="{iq3}" fill="{AMBER}"/>\n'
               f'<path d="{tagline_path}" fill="{CREAM}" fill-opacity="0.92"/>')
    (OUT / "feature-graphic.svg").write_text(svg(1024, 500, "0 0 1024 500", feature, "AportIQ"))


if __name__ == "__main__":
    main(sys.argv[1])
