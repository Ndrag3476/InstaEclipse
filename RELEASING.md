# Releasing InstaEclipse

The owner builds and signs every release in Android Studio. The signing key is never committed, uploaded or given to CI.
Nothing goes online without the owner's yes.

## Before the first 1.0 build
- [ ] Two OTA keys exist and their public halves are in `OTA_KEY`, `OTA_URL` is set ([docs/OTA.md](docs/OTA.md)).
      Phones only trust the keys they were installed with, so this can't be added later.
- [ ] `UPDATE_URL` points to the folder with `releases.json`, and `DISCORD_URL` to the invite, if they should work in this version.
- [ ] The release key and its password are backed up in two places. Without it, nobody can update.

## Every release
1. In `app/build.gradle`: `versionName`, and a `versionCode` higher than every one before it.
2. `CHANGELOG.md`: a section for the version. The Instagram version in its heading must be in `IgCompat`
   and in [docs/COMPATIBILITY_MATRIX.md](docs/COMPATIBILITY_MATRIX.md).
3. `./gradlew testDebugUnitTest assembleDebug` passes, and the build was tried on a phone with that Instagram version.
4. Android Studio: **Build > Generate Signed App Bundle or APK > APK**, the release key, variant `release`.
5. Check who signed it:
   ```sh
   apksigner verify --print-certs app-release.apk
   ```
   The SHA-256 must be `4321d0f0c83ec798730df10ad79ca7455d6213b9925051dcf05117e6ded29daa`. With another key,
   people can't update and would have to uninstall.
6. Install it over the previous public version. Settings must still be there, and Instagram must start.
7. Write down the file's SHA-256, then publish the file and the notes.

## Small fixes in between
See [docs/OTA.md](docs/OTA.md). They need no new APK, and the number goes up by one each time.

## Tester builds
The `preview` build type (`assemblePreview`) is the release with a longer log. It shows "1.0.0 Debug", has the release's
`versionCode` minus one and is signed with the release key, so it goes over a release and the next release goes over it.
It is never listed in `releases.json`. After one, the next release needs a `versionCode` at least two higher.

## Debug builds
They are signed with a debug key and can't replace a release. To switch between the two, uninstall first.
Builds from one computer update each other.

## What the build downloads, and how it is pinned
- **Gradle**: `distributionSha256Sum` in both `gradle-wrapper.properties`. For a new version, take the hash from
  <https://gradle.org/release-checksums/>.
- **JitPack libraries**: `gradle/verification-metadata.xml`. After changing a version, run
  `./gradlew --write-verification-metadata sha256 help assembleDebug` and check that only the JitPack entries changed.
- **Actions in `.github`**: by commit, with the version in a comment.
- **reseam CLI**: its server publishes no checksum. Download
  `https://cdn.reseam.app/engine/v<version>/reseam-linux-x64` twice, a day apart, compare `sha256sum`, and add the line
  `<version> <sha256>` to `reseam/cli.sha256`. Without that line the reseam bundle isn't built.
  This shows that the file doesn't change later, not that the first one was good.

## The workflows in `.github`
`release.yml` can build, sign and publish on a hosted CI when a tag is pushed. It isn't used: it would need the release key
as a secret. Without the secrets it stops at its first step and publishes nothing.
