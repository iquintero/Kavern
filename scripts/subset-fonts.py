#!/usr/bin/env python3
"""Shrinks the reader's fonts: only the letters of Latin, Latin Extended, Cyrillic and Greek are kept, the width and grade axes
that the reader never varies are fixed at their default, and the result is written as WOFF2. Each .ttf/.otf under the fonts
directory is replaced by a .woff2 of the same family. The originals are in git history, for starting again from them.

Needs fonttools and brotli (pip install fonttools brotli). Usage: scripts/subset-fonts.py [app/src/main/assets/fonts]
"""
import io
import re
import sys
from pathlib import Path

from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer

# Basic Latin, Latin-1, Latin Extended A/B and Additional (Vietnamese), punctuation, currency, arrows, Greek and Cyrillic.
UNICODES = (
    "U+0000-00FF,U+0100-024F,U+0259,U+1E00-1EFF,U+2000-206F,U+20A0-20CF,U+2100-214F,U+2190-21FF,U+2212,U+FB00-FB06,"
    "U+0370-03FF,U+0400-04FF"
)
FIXED_AXES = ("wdth", "GRAD")
KEEP_NAMES = [0, 1, 2, 3, 4, 5, 6, 13, 14]


def shrink(source: Path) -> Path:
    font = TTFont(source)
    if "fvar" in font:
        defaults = {a.axisTag: a.defaultValue for a in font["fvar"].axes if a.axisTag in FIXED_AXES}
        if defaults:
            font = instancer.instantiateVariableFont(font, defaults)
            buffer = io.BytesIO()
            font.save(buffer)
            buffer.seek(0)
            font = TTFont(buffer)
    options = subset.Options()
    options.flavor = "woff2"
    options.layout_features = ["*"]
    options.notdef_outline = True
    options.name_IDs = KEEP_NAMES
    options.hinting = False
    subsetter = subset.Subsetter(options)
    subsetter.populate(unicodes=subset.parse_unicodes(UNICODES))
    subsetter.subset(font)
    font.flavor = "woff2"
    target = source.with_name(re.sub(r"-VariableFont.*$", "-Variable", source.stem) + ".woff2")
    font.save(target)
    return target


def main() -> None:
    root = Path(sys.argv[1] if len(sys.argv) > 1 else "app/src/main/assets/fonts")
    for source in sorted(p for p in root.rglob("*") if p.suffix in (".ttf", ".otf")):
        target = shrink(source)
        print(f"{source.name}: {source.stat().st_size // 1000} kB -> {target.name}: {target.stat().st_size // 1000} kB")
        source.unlink()


if __name__ == "__main__":
    main()
