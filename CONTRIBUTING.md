# Contributing to InstaEclipse

Thanks for helping out. InstaEclipse is created and maintained by ReSo7200 (see [MAINTAINERS.md](MAINTAINERS.md)).

## Reporting a bug

1. Search the open issues first. If your bug is already there, add your details to it.
2. Otherwise open a bug report and include:
   - the InstaEclipse, Instagram and framework versions
   - your phone, its Android version, and whether it is rooted
   - what you did, what you expected and what happened
   - a log: in the app, open **Logs** and share it as a file. Read it first and remove anything private.

Found a security problem? Please don't open an issue. Follow [SECURITY.md](SECURITY.md) instead.

## Suggesting a feature

Open a feature request and say when you would use it. We don't accept features that automate actions in bulk
without safe pauses, or that claim to prevent bans.

## Building

You need JDK 21 and the Android SDK.

```sh
./gradlew assembleDebug testDebugUnitTest lintRelease
```

Install the debug APK, switch the module on for Instagram in Vector (or patch Instagram without root), then force stop
Instagram and open it again.

## Writing hooks

Instagram renames its classes in every build, so hooks find their targets with DexKit while the app runs.

- **Search by text or structure**, never by an obfuscated name. If nothing is found, log one clear line and stop there.
- **Keep every install separate.** Each hook gets its own line and its own try/catch in `Module.installFeatureHooks`,
  so one broken hook can't take others down.
- **Stay off the main thread** for file access and long searches. Never block the start of Instagram.
- **Be careful with busy methods** such as `TextView.setText`. Check the id or class before doing any work.
- **Don't keep activities or dialogs** in static fields. Use weak references, and check that a view is still attached
  before a delayed action.
- **Report the truth.** Call `FeatureStatusTracker.setHooked` only after the hook is attached, and `setBroken` with a
  reason when it isn't.
- **Keep older versions working.** A fix for a new Instagram must not break a version that worked before.

Check your change against a real Instagram APK:

```sh
IG_APK=/path/to/base.apk tools/hook-verify/run.sh --filter '<Key>'
```

This shows that a hook finds its place. It doesn't replace trying the feature on a phone.

## Pull requests

- Branch from `main` and keep each pull request to one change.
- Put logic that doesn't need Android in small classes, with tests in `app/src/test`.
- Put texts people see in `res/values/strings*.xml`. Translations go in the matching `values-xx` folder.
- Say what you tested, and on which Instagram version.
- Leave the version number and the changelog headings alone. They change with each release ([RELEASING.md](RELEASING.md)).

## Your name in the app

Everyone whose work is in the app is listed on its Home screen. Your entry is in `app/src/main/assets/people.json`:

```json
{"name": "Nova", "git": "nova", "github": "nova", "telegram": "nova_dev", "discord": "nova.dev"}
```

Only `name` is needed. `git` is your account here: your picture is taken from it, or from GitHub if you have none here.
Set your picture, website and bio under **Settings > Profile**. Add or change your entry in your pull request, or ask us to.

## License

InstaEclipse is licensed under the GNU General Public License v3.0 (see [LICENSE](LICENSE) and [NOTICE](NOTICE)).
By opening a pull request you agree to release your work under GPL-3.0-only. If you use code from another project,
make sure its license allows it, say where it came from and keep its copyright notice.
