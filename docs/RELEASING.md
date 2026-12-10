# Releasing

`version.properties` (repo root) is the single source of the app version: `VERSION_NAME` (`MAJOR.MINOR.PATCH`,
optional `-rcN`) and `VERSION_CODE` (positive integer). `app/build.gradle.kts` reads it.

- Check: `./gradlew verifyVersion printVersion` (prints e.g. `0.1.0 (1)`).
- The release tag is `v<VERSION_NAME>`.
- `VERSION_CODE` strictly increases on every release.
- The bump happens in the `dev-rc` -> `main` release PR.

## Signing the release APK

Release builds are signed with a key that never lives in the repo. `./gradlew assembleRelease` reads four values, from
environment variables (CI) or from an untracked `keystore.properties` at the repo root (local; same key names):

`QUIRE_KEYSTORE_FILE`, `QUIRE_KEYSTORE_PASSWORD`, `QUIRE_KEY_ALIAS`, `QUIRE_KEY_PASSWORD`

Per key a non-blank environment variable wins (a set-but-empty one is ignored). If any is missing, `assembleRelease` fails immediately naming the missing keys; debug builds
and all checks are unaffected. APK Signature Schemes v1, v2 and v3 are enabled.

`./gradlew verifyNoTrackedSecrets` fails if a `*.jks`, `*.keystore`, `*.p12`, `keystore.properties` or
`google-services.json` file is tracked by git (all are in `.gitignore`).

### Generate the keystore (human only, once)

Do this on your own machine, never via an agent or in the repo:

```
keytool -genkeypair -v -keystore quire-release.jks -alias <alias> -keyalg RSA -keysize 4096 -validity 10000
```

Choose the store and key passwords yourself. Back the `.jks` file and both passwords up in a password manager (and an
offline copy): losing the key means existing installs can never be updated, because Android only accepts updates signed
by the same key.

### GitHub Actions secrets to set (names only)

- `QUIRE_KEYSTORE_BASE64` -- the keystore file, base64-encoded (`base64 -i quire-release.jks | pbcopy`)
- `QUIRE_KEYSTORE_PASSWORD`
- `QUIRE_KEY_ALIAS`
- `QUIRE_KEY_PASSWORD`

The release workflow decodes `QUIRE_KEYSTORE_BASE64` to a temp file and exports it as `QUIRE_KEYSTORE_FILE`.

### Local signed build (optional)

Create `keystore.properties` (git-ignored) with the four `QUIRE_*` keys above, then run `./gradlew assembleRelease`.

Give `QUIRE_KEYSTORE_FILE` as an absolute path. A relative path is resolved against `app/` (Gradle `file()` in
`app/build.gradle.kts`), not the repo root. CI passes an absolute path already.

## Verify a published release (Obtainium)

`scripts/check-release.sh <tag>` (needs `gh`, `apkanalyzer`, `apksigner` on PATH) asserts against the published GitHub
release: exactly one `.apk` asset, `applicationId` `com.ezragubbay.quire`, `versionName` equal to the tag without `v`,
the same signing certificate as every earlier release (optionally pin it with `EXPECTED_CERT_SHA256`), and a
`versionCode` strictly greater than all earlier releases. The pure rules live in
`buildSrc/.../buildlogic/ReleaseChecks.kt` and are unit-tested by `ReleaseChecksTest`; the script itself is exercised
end to end by `CheckReleaseScriptTest` against fake `gh`, `apkanalyzer` and `apksigner` tools. Both run in the
`unit-tests` CI job. A tag that has no published release fails with "not found". Run it after each release, e.g.
`scripts/check-release.sh v1.0.0-rc1`.

## In-app update prompt

The app reads `GET /repos/EzraGubbay/quire-android/releases/latest` from GitHub without credentials, so the repository
must stay public. When the latest release is newer than the installed version, a dialog offers to open Obtainium.

- The tag must be `vX.Y.Z`. `-rcN` tags and GitHub prereleases or drafts never prompt.
- The release must have its `.apk` attached; a release without one is ignored.
- Devices check at most every 6 hours, on app open, so the prompt appears within about 6 hours of the next open.
- **Later** snoozes that version only; a newer version prompts again.
- After this feature ships, a release no longer needs a separate FCM announcement to reach installed devices.
