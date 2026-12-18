# Instagram compatibility matrix

Which Instagram versions InstaEclipse **1.0.0** was checked on. Last updated 2026-12-17.

**Made for Instagram 459.0.0.39.68** (APKMirror beta). An over-the-air update is refused if a feature that worked on one of
the versions with a baseline is lost (`tools/hook-verify/gate.py`, [OTA.md](OTA.md)).

| Version | Hooked features | Greyed out as not supported | Baseline |
|---|---|---|---|
| 459.0.0.39.68 | 123 | none | yes |
| 455.0.0.8.72 | 122 | Hide suggestions in Reels | yes |
| 452.0.0.33.64 | 123 | none | yes |
| 451.0.0.20.80 | 123 | none | yes |
| 447.0.0.1.81 | 120 | Expand captions, glass tab bar, background video | yes |

458.0.0.0.67, 458.0.0.0.57 and 457.0.0.55.73 were checked with an earlier build of this code. We no longer have their APKs, so they have no baseline.

These numbers say that the hooks find their place in Instagram, not that every feature was used. Only 459 ran on a phone.

## Terms

- **Device-tested**: a maintainer ran this release on a phone with that exact build and used the features.
  This is `IgCompat.DEVICE_TESTED` in the code, which is empty (`ReleaseVersionTest` asserts it stays empty until a
  build is actually recorded there). 459 runs on the test phone, but not every feature was used there yet.
- **Checked offline**: [`tools/hook-verify`](../tools/hook-verify/README.md) ran every hook install from
  `Xposed/Module.java` against that exact APK with DexKit. A lookup that resolves offline can still misbehave at
  runtime, because nothing was tapped. This is `IgCompat.CHECKED_OFFLINE`, and the Home screen shows it as
  "Checked offline".
- Status values in the harness reports: **OK** = hooks installed, no failure lines. **PARTIAL** = at least one sub-lookup
  failed. **FAIL** = nothing hooked. **NO-HOOK** = nothing hooked and nothing logged, usually a hook that only installs at
  runtime. **(harness)** = the failure comes from the harness's stubs, not from a lookup.
- Obfuscated names (`X.0abc`) differ between Instagram versions, so a check only counts for that exact version.

## How the app decides

`utils/core/IgCompat.classify(versionName)`:

1. An exact match in `DEVICE_TESTED` returns **Device-tested version**.
2. An exact match in `CHECKED_OFFLINE` returns **Checked offline**.
3. A major version inside the checked range returns **Unchecked build**. A newer major returns **Newer than checked**, or
   **Alpha build, unchecked** for `x.0.0.0.y` builds. An older major returns **Older than checked**.

The "Get" button uses `IgCompat.recommendedFor(versionName)`. It offers a checked build with the same major and channel
first, then the same major, then the same channel, then the main target.

## Adding a version

1. Get the exact APK. For split bundles, use `base.apk`. Record the versionName and versionCode with
   `aapt dump badging base.apk | head -1`, and note its SHA-256 and ABI.
2. Run the checker: `IG_APK=/path/base.apk tools/hook-verify/run.sh`. Keep its report for the review.
3. Read every `!!` line. Fix the real lookup failures, or list them under "Known failures" here. Only `(harness)` lines
   and runtime-only NO-HOOK steps are acceptable without explanation.
4. Add the versionName to `IgCompat.CHECKED_OFFLINE`. If it becomes the release target, also update
   `ExportBrand.TARGET_INSTAGRAM`. Save its baseline too, so updates can't lose it ([OTA.md](OTA.md)).
5. Add the row to this matrix. `ReleaseVersionTest` fails if a checked version is missing here, or if the CHANGELOG
   heading's target is not checked.
6. Move a version to `IgCompat.DEVICE_TESTED` only after this exact release has run on a phone with that exact
   build and the main features were used. Note who tested it and when in the matrix.
