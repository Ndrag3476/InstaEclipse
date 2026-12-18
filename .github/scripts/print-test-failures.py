#!/usr/bin/env python3
"""Print failing-test details from JUnit XML so a red run is diagnosable from the log.

Gradle's console output only shows the failing test name and exception location;
the assertion message and captured stdout live in the test-results XML, which CI
does not upload. This prints, for every failure/error: test name, message and the
first lines of the stack, plus any A11Y[...] audit lines captured on stdout.
"""
import glob
import sys
import xml.etree.ElementTree as ET

RESULTS = "app/build/test-results"


def main() -> int:
    shown = 0
    for path in sorted(glob.glob(f"{RESULTS}/**/TEST-*.xml", recursive=True)):
        root = ET.parse(path).getroot()
        for tc in root.iter("testcase"):
            for child in tc:
                if child.tag not in ("failure", "error"):
                    continue
                shown += 1
                print(f"FAILED {tc.get('classname')}.{tc.get('name')}")
                message = child.get("message") or ""
                if message:
                    print(message)
                text = (child.text or "").strip()
                if text and text != message:
                    print("\n".join(text.splitlines()[:25]))
                print()
        out = root.find("system-out")
        if out is not None and out.text and "A11Y[" in out.text:
            for line in out.text.splitlines():
                if line.startswith("A11Y[") or line.startswith("  "):
                    print(line)
    if not shown:
        print("No failing tests found in JUnit XML (test step may have failed earlier).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
