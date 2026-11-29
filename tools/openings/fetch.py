#!/usr/bin/env python3
"""Builds the opening names asset from lichess-org/chess-openings (CC0).

Usage (from the repository root; needs only the Python standard library):

    python3 tools/openings/fetch.py app/src/main/assets/openings.tsv

Downloads a.tsv … e.tsv at a fixed commit and joins them into one file without the
header lines. Each line is "ECO<TAB>name<TAB>moves in SAN with move numbers", as in the
source. The app replays the moves itself; its tests check that every line is legal.
"""
import sys
import urllib.request
from pathlib import Path

# Latest commit on 2026-11-29. Change it deliberately, then rerun and look at the diff.
COMMIT = "48a8c0e733facfdc9a3723fe882e51ec28014074"
URL = "https://raw.githubusercontent.com/lichess-org/chess-openings/{commit}/{name}.tsv"


def main() -> None:
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    out = Path(sys.argv[1])
    lines = []
    for name in "abcde":
        with urllib.request.urlopen(URL.format(commit=COMMIT, name=name), timeout=60) as response:
            text = response.read().decode("utf-8")
        rows = text.splitlines()
        if rows[0].split("\t") != ["eco", "name", "pgn"]:
            sys.exit(f"{name}.tsv: unexpected header {rows[0]!r}")
        for row in rows[1:]:
            if row.strip():
                if row.count("\t") != 2:
                    sys.exit(f"{name}.tsv: malformed line {row!r}")
                lines.append(row)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"{len(lines)} openings written to {out}")


if __name__ == "__main__":
    main()
