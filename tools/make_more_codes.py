"""Writes app/src/main/assets/codes_more.tsv: code and title of the standard codes our own list has no text for.

Source: OBDex, https://foerbsnavi.github.io/OBDex/generic.min.json, data under CC0 1.0. Titles only, as they are there.
The app looks here last, after tools/make_codes.py's list.  python -I tools/make_more_codes.py generic.min.json
"""
import json
import re
import sys
from pathlib import Path

OUT = Path(__file__).resolve().parents[1] / "app/src/main/assets/codes_more.tsv"


def main():
    rows = {}
    for one in json.loads(Path(sys.argv[1]).read_text(encoding="utf-8")):
        # Engine, transmission and communication: what an engine computer can store. P1 and the like belong to the makers.
        if not re.fullmatch(r"(P0|P2|P3[4-9A-F]|U0|U3)[0-9A-F]+", one["code"]) or len(one["code"]) != 5:
            continue
        title = one["title"]["en"].replace("\u2013", "-").replace("\u2014", "-").replace("\u2019", "'")
        title = re.sub(r"\s+", " ", title).strip()
        assert title.isascii() and title, (one["code"], title)
        rows[one["code"]] = title
    OUT.write_text("".join(f"{code}\t{title}\n" for code, title in sorted(rows.items())), encoding="utf-8", newline="\n")
    print(len(rows), "rows")


main()
