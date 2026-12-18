#!/usr/bin/env python3
"""Sum JUnit XML results (tests/failures/errors/skipped) for the regression baseline.

Usage: test-summary.py <results-dir>   Prints one line and appends a table to $GITHUB_STEP_SUMMARY.
Reads only local XML files; no network.
"""
import glob, os, sys
import xml.etree.ElementTree as ET

root = sys.argv[1] if len(sys.argv) > 1 else "app/build/test-results"
t = f = e = s = 0
files = glob.glob(os.path.join(root, "**", "TEST-*.xml"), recursive=True)
for p in files:
    r = ET.parse(p).getroot()
    suites = [r] if r.tag == "testsuite" else r.findall("testsuite")
    for su in suites:
        t += int(su.get("tests", 0)); f += int(su.get("failures", 0))
        e += int(su.get("errors", 0)); s += int(su.get("skipped", 0))
passed = t - f - e - s
line = f"UNIT-TESTS files={len(files)} total={t} passed={passed} failed={f} errors={e} skipped={s}"
print(line)
out = os.environ.get("GITHUB_STEP_SUMMARY")
if out:
    with open(out, "a") as fh:
        fh.write("### Unit test counts\n\n| suites | total | passed | failed | errors | skipped |\n|---|---|---|---|---|---|\n")
        fh.write(f"| {len(files)} | {t} | {passed} | {f} | {e} | {s} |\n")
