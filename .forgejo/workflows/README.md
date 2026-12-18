# Automatic checks

Our git server has no build machine yet, so nothing runs here. While this folder exists, the server skips the
workflows in `.github/workflows`, which are for a hosted CI.

Run the checks on your own computer before you open a pull request:

```sh
./gradlew assembleDebug testDebugUnitTest lintRelease
```
