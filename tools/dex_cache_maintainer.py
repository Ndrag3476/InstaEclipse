#!/usr/bin/env python3
"""Auto-add the DexKit query cache to InstaEclipse hooks.
``DexQuery`` caches the method descriptors (including empty/negative results) through
``DexKitCache``.  Existing loops keep working unchanged because the return type is still
``MethodDataList``; filters that inspect ``MethodData`` still see real objects.

Usage:
    python tools/dex_cache_maintainer.py <source-root>            # report only
    python tools/dex_cache_maintainer.py <source-root> --write    # apply

"""
from __future__ import annotations

import argparse
import hashlib
import re
from dataclasses import dataclass
from pathlib import Path

IMPORT = "import ps.reso.instaeclipse.utils.core.DexQuery;"
CALL = re.compile(r"\bbridge\.findMethod\s*\(")
DEXQUERY_FILE = "DexQuery.java"


def match_paren(text: str, open_idx: int) -> int:
    """Index just after the ``)`` matching the ``(`` at open_idx."""
    depth = 0
    i = open_idx
    while i < len(text):
        ch = text[i]
        if ch == '"':
            i += 1
            while i < len(text) and text[i] != '"':
                if text[i] == "\\":
                    i += 1
                i += 1
        elif ch == "'":
            i += 1
            while i < len(text) and text[i] != "'":
                if text[i] == "\\":
                    i += 1
                i += 1
        elif ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    return -1


@dataclass
class Call:
    start: int
    end: int
    query: str
    line: int


def find_calls(text: str) -> list[Call]:
    out: list[Call] = []
    for m in CALL.finditer(text):
        line_start = text.rfind("\n", 0, m.start()) + 1
        if "//" in text[line_start:m.start()]:
            continue  # comment
        open_idx = m.end() - 1
        close = match_paren(text, open_idx)
        if close < 0:
            continue
        out.append(Call(m.start(), close, text[open_idx + 1:close - 1],
                        text.count("\n", 0, m.start()) + 1))
    return out


def cache_key(query: str) -> str:
    normalised = re.sub(r"\s+", " ", query).strip()
    return "q_" + hashlib.sha1(normalised.encode("utf-8")).hexdigest()[:16]


def add_import(text: str) -> str:
    if IMPORT in text or "package ps.reso.instaeclipse.utils.core;" in text:
        return text
    lines = text.splitlines(keepends=True)
    insert_at = next((i + 1 for i, line in enumerate(lines) if line.startswith("package ")), 0)
    lines.insert(insert_at, IMPORT + "\n")
    return "".join(lines)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("root", type=Path, help="module source root (contains app/src/main/java)")
    ap.add_argument("--write", action="store_true", help="apply the rewrites")
    args = ap.parse_args()

    files = 0
    wrapped = 0
    skipped = 0
    for path in sorted(args.root.rglob("*.java")):
        if path.name == DEXQUERY_FILE:
            continue
        text = path.read_text(encoding="utf-8", errors="replace")
        calls = find_calls(text)
        if not calls:
            continue
        files += 1
        if args.write:
            for call in sorted(calls, key=lambda c: c.start, reverse=True):
                replacement = (
                    f'DexQuery.findMethod(bridge, "{cache_key(call.query)}", {call.query})'
                )
                text = text[:call.start] + replacement + text[call.end:]
            text = add_import(text)
            path.write_text(text, encoding="utf-8", newline="\n")
        wrapped += len(calls)
        print(f"{path}: {len(calls)} call(s)")
    print(f"\nfiles: {files}, bridge.findMethod calls: {wrapped}, skipped: {skipped}")
    if wrapped and not args.write:
        print("Dry run. Re-run with --write to apply.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
