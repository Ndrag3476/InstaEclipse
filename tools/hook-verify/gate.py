"""Did a module build lose a feature on an Instagram version where it worked? Run after run.sh, see README.md.

  gate.py check --apk BUILD.apk --out compat.json RESULT.json...   compare with the baselines
  gate.py accept RESULT.json...                                    add a version, or newly working features, to them

RESULT.json is tools/hook-verify/build/result.json of one Instagram version. check needs one for every
baseline version, made from the same commit as BUILD.apk. Its output names the APK by SHA-256;
the over-the-air tool takes no update without it.
"""
import argparse, glob, hashlib, json, os, re, sys, zipfile

BASELINE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "docs", "hook-verify", "baseline")
CONFIG = b"Lps/reso/instaeclipse/BuildConfig;"


def read(p):
    with open(p, encoding="utf-8") as f: return json.load(f)


def write(p, data):
    with open(p, "w", encoding="utf-8", newline="\n") as f: f.write(json.dumps(data, indent=1) + "\n")


def baselines(folder): return [read(p) for p in sorted(glob.glob(os.path.join(folder, "*.json")))]


def hooked(result): return sorted(k for k, v in result["features"].items() if v == "HOOKED")


def built_from(apk, commit):
    """Whether BuildConfig.GIT_SHA in the APK is exactly this commit (a dex string: length, text, zero)."""
    text = bytes([len(commit)]) + commit.encode() + b"\0"
    with zipfile.ZipFile(apk) as z:
        dex = [z.read(n) for n in z.namelist() if re.fullmatch(r"classes\d*\.dex", n)]
    return any(CONFIG in d and text in d for d in dex)


def compare(base, results):
    """Problems, in words; empty when nothing was lost."""
    out = [] if base else ["there are no baselines"]
    by_code = {r["versionCode"]: r for r in results}
    for b in base:
        r = by_code.get(b["versionCode"])
        if not r: out.append(f"Instagram {b['version']}: not checked")
        else: out += [f"Instagram {b['version']}: lost {k} ({r['features'].get(k, 'gone')})" for k in b["hooked"] if r["features"].get(k) != "HOOKED"]
    return out


def check(a):
    results = [read(p) for p in a.results]
    problems = compare(baselines(a.baseline), results)
    for commit in sorted({r["moduleCommit"] for r in results}):
        if not re.fullmatch(r"[0-9a-f]{7,40}", commit): problems.append(f"checked code was not a clean commit ({commit})")
        elif not built_from(a.apk, commit): problems.append(f"the APK was not built from the checked commit {commit}")
    with open(a.apk, "rb") as f: sha = hashlib.sha256(f.read()).hexdigest()
    write(a.out, {"apk": sha, "passed": not problems, "problems": problems,
                  "versions": [{"version": r["version"], "versionCode": r["versionCode"], "hooked": hooked(r)} for r in results]})
    print("\n".join(problems) or f"passed for {len(results)} Instagram versions")
    return 1 if problems else 0


def accept(a):
    os.makedirs(a.baseline, exist_ok=True)
    for r in map(read, a.results):
        if not r["version"] or not r["versionCode"] or not hooked(r): sys.exit("not a full result")
        p = os.path.join(a.baseline, r["version"] + ".json")
        old = read(p)["hooked"] if os.path.exists(p) else []
        # Only ever adds. Giving up a feature on an old version is a decision: edit the file by hand.
        write(p, {"version": r["version"], "versionCode": r["versionCode"], "hooked": sorted(set(old) | set(hooked(r)))})
        print(f"{r['version']}: {len(set(hooked(r)) - set(old))} added, {len(old)} before")
    return 0


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--baseline", default=BASELINE)
    s = p.add_subparsers(required=True)
    c = s.add_parser("check"); c.add_argument("--apk", required=True); c.add_argument("--out", required=True)
    c.add_argument("results", nargs="+"); c.set_defaults(f=check)
    c = s.add_parser("accept"); c.add_argument("results", nargs="+"); c.set_defaults(f=accept)
    a = p.parse_args(argv)
    return a.f(a)


if __name__ == "__main__": sys.exit(main())
