#!/usr/bin/env python3
"""Catch literal catalogue overrides in production code. Run from any directory."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
# IDs and title-shaped strings in a comparison or lookup table are review
# failures. Test fixtures and documentation may record concrete examples.
RULES = {
    "literal catalogue reference": r'\b(?:tt\d{7,12}|tmdb:(?:tv|movie):\d+)\b',
    "fixed external ID": r'(?i)\b(?:(?:tmdb|imdb|shiki|tvdb|mal|animetka|material)(?:_?id)?|k\.id|title\.id)\s*(?:[!=]=+|:|=|to\b)\s*"?[1-9]\d+\b',
    "fixed title": r'(?i)\b(?:title|name|original|originalname|originaltitle|local)\s*[!=]=+\s*"[^"]*[^"\s][^"]*"',
    "catalogue table key": r'(?:^\s*|[,{]\s*)"(?:[1-9]\d{2,}|tt\d+|[^"]+ [^"]+)"\s*(?:->|:\s*\{|to\s+["\d])',
}
patterns = [(reason, re.compile(pattern)) for reason, pattern in RULES.items()]


def production_files():
    for path in (ROOT / "server/internal").rglob("*.go"):
        if not path.name.endswith("_test.go"):
            yield path
    yield from ROOT.glob("*/src/main/**/*.kt")


def violations():
    for path in production_files():
        matching = path.stem.startswith(("animetka", "Anime", "Animetka", "SkipDb", "segments")) and not path.stem.startswith("animetka_hls")
        for number, line in enumerate(path.read_text().splitlines(), 1):
            if line.lstrip().startswith("//"):
                continue
            for reason, pattern in patterns:
                if reason in ("fixed title", "catalogue table key") and not matching:
                    continue
                if pattern.search(line):
                    yield f"{path.relative_to(ROOT)}:{number}: {reason}"


if __name__ == "__main__":
    issues = list(violations())
    if issues:
        raise SystemExit("\n".join(issues))
    print("Catalogue literal checks passed")
