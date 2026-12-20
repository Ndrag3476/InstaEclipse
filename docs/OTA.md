# Over-the-air updates

Fixes and new features reach Instagram at its next start, without reinstalling InstaEclipse or patching Instagram again.

## How it works
- An update is this module's own APK built with `-Pie.ota=N`, minus the patcher. Hooks, menu, texts and pictures all come along.
- `ModernEntry` (always the installed app's code) asks `ota/Ota.pick` for an update, checks it and starts `Boot.startUpdate` from it. Otherwise it starts its own `Boot`.
- Frameworks rename the libxposed classes inside the process, so an update can't link to them. `HostBridge` and `RemoteFramework` carry the calls across as plain Java types. Changing what crosses there means raising `Ota.LOADER` and the update's `minLoader`.
- 20 s after a start the list is fetched from `OTA_URL/updates.json`, at most every 6 hours. A check that failed is repeated after 10 minutes at the earliest. On a metered network only the list is read; the file (about 16 MB) waits for Wi-Fi.
- When an update's last start ended in a crash, the list is fetched at once instead, at most every 10 minutes. So a stopped or replaced update is gone by the start after that.

- Texts and pictures come from the update itself. The installed app's texts are used only when their build stamp is the
  code's own (`I18n.tableMatches`), so an update may add texts freely.

## Version numbers
- `versionName` (1.0.0) is the base: the installed app. An update adds its own number: `1.0.0 · OTA 1`.
- OTA numbers count up for good and never start over, also not for a new app version. The tool refuses a wrong one.
- The menu in Instagram, About in the app, logs and crash reports all show both.
- Every update names the Instagram version it was tested with (`--tested`, also in the signed list). The menu in Instagram,
  the logs and the download page show it; the app takes it over, so a version an update added doesn't show as untested.
- A newer base always wins over updates made for an older one. An installed app that already contains the update ignores it.

## What is refused
- A list that isn't signed with one of the keys in `OTA_KEY` (ECDSA P-256), or a list older than the last one seen.
- A file whose size or SHA-256 differs from the list. Checked again at every start.
- An update older than the installed app, for another Instagram version, or needing a newer loader.
- An update after which Instagram crashed three times without once staying open for 75 s in between. The installed code takes over for good.
  Android says how Instagram ended: force stops, low memory and background kills don't count. Before Android 11 it doesn't say, so there an end in the first 10 s counts.
- An update in the list's `blocked` part, from the first start after the next check.

People can turn it off under App & Account, "Get fixes automatically". Builds with an empty `OTA_URL` or `OTA_KEY` do none of this.

## Older Instagram versions
An update may add Instagram versions. It never takes one away that worked.
- **Writing a hook for a new Instagram version: add the new lookup beside the old one, never replace it.** Try the known ones in turn and use the first that fits. The old lookup stays as long as its version has a baseline.
- `docs/hook-verify/baseline` holds, for each supported Instagram version, the features whose hooks attach. `tools/hook-verify/gate.py check` runs against an APK and fails when one of them is lost on any of these versions.
- The update tool takes an update only with a passing result for exactly that APK, covering every baseline version. It also refuses an Instagram range that leaves a supported version without any update.
- A feature that an Instagram version has nothing for stays visible in both menus, greyed out with the reason. Its saved setting is kept, so it works again once an update adds support. `FeatureSupport` is the table behind this; hooks report it with `FeatureStatusTracker.setMissing`, only when a search ended normally and found nothing at all.

The check is offline: it shows that hooks find their targets, not that a feature works. Try the update on a phone as well.

## Keys
`OTA_KEY` holds two public keys with a comma between them: the everyday key, and a spare whose private half stays offline. Either may sign. If the everyday key is lost, sign with the spare. If it is stolen, only a new app version without it helps: the list can't cancel a key.

## Limits
- The companion app's own screens only change with a normal app update. New features appear in the in-Instagram menu.
- What else stays in the installed app (package list, loader, the app's Media Center links, the patcher), feature by feature: docs/OTA-COVERAGE.md.
- An update loads DexKit's native library from its own APK, so it may move to a newer DexKit. Updates built before this keep using the installed app's library.
- The first start after an update is slower to switch features on (about 40 s on the test phone), as after any app update.
- Updates need a modern framework (libxposed API 101 or newer), like the app itself.
