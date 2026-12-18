#!/usr/bin/env python3
"""Validate the baked DexKit seed against the cache schema.

The seed ships in the module APK, so a seed written for another schema is never read (init
compares the whole key), yet it still bloats the APK and hides that fresh installs are cold.

Query-result entries are keyed by the format DexKitQueryCache composes today:
`q_<kind>_<sha1 of the serialized query>` (kinds `fm`/`fc`), stored under DexKitCache's `s_`
prefix, plus `q_cl_<descriptor>` for method callers. An entry in any other shape (for example
the retired `q_<source hash>#<fingerprint>` form) can belong to a different runtime input, so
it must not be shipped.

Serving scope: this is a single-build, best-effort seed. Its key covers exactly one Instagram
version code (386314291) at the current schema; every other build starts cold, by design of
the key check in DexKitCache.seedFromAsset. The shipped seed is regenerated from a completed
phone sweep (debug.instaeclipse.exportcache); until the next such regeneration it carries no
`s_q_` query entries (fresh installs on the seeded build still warm-start from the descriptor
entries), so this checker requires `s_q_` entries to be well-formed when present, and requires
the sweep-complete marker below: not yet their presence. Tighten this to require at least one
`s_q_` entry as soon as a regenerated seed ships them.
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CACHE_JAVA = ROOT / "app/src/main/java/ps/reso/instaeclipse/utils/core/DexKitCache.java"
SEED = ROOT / "app/src/main/assets/instaeclipse_dexkit_seed.json"

# DexKitQueryCache.key(): "q_" + kind + "_" + 40 lowercase hex chars (SHA-1), stored with the
# "s_" SharedPreferences prefix by DexKitCache.saveString. Callers: "s_q_cl_" + descriptor.
QUERY_KEY = re.compile(r"^s_q_(fm|fc)_[0-9a-f]{40}$")
CALLERS_KEY = re.compile(r"^s_q_cl_.+$")


def fail(message: str) -> None:
    print(f"::error::{message}")
    sys.exit(1)


def main() -> int:
    source = CACHE_JAVA.read_text(encoding="utf-8")
    match = re.search(r"CACHE_SCHEMA\s*=\s*(\d+)", source)
    if not match:
        fail(f"CACHE_SCHEMA not found in {CACHE_JAVA}")
    schema = int(match.group(1))

    seed = json.loads(SEED.read_text(encoding="utf-8"))
    key = seed.get("key", "")
    if not key.endswith(f"|s{schema}"):
        fail(f"{SEED.name} key {key!r} is not for CACHE_SCHEMA {schema}; regenerate the seed")
    entries = seed.get("entries")
    if not isinstance(entries, dict) or not entries:
        fail(f"{SEED.name} has no entries")
    if entries.get("_v") != key:
        fail(f"{SEED.name} _v {entries.get('_v')!r} does not match key {key!r}")

    if "s_InstallComplete" not in entries:
        fail(f"{SEED.name} is missing s_InstallComplete (the sweep-complete marker); "
             "regenerate the seed from a completed sweep so fresh installs read as warm")

    for name in entries:
        if not name.startswith("s_q_"):
            continue
        if not (QUERY_KEY.match(name) or CALLERS_KEY.match(name)):
            fail(f"{SEED.name} has a query entry that is not in DexKitQueryCache's key format: {name!r}")

    print(f"ok: {SEED.name} schema={schema} entries={len(entries)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
