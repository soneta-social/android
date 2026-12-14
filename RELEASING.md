# Releasing Soneta

Soneta ships two standalone APKs, released together, and a Google Play bundle, released
separately:

| Build | Module (variant) | Tag | Workflow | Result |
|---|---|---|---|---|
| `Soneta.apk`, the standard APK | `TMessagesProj_AppStandalone` (`afatStandardStandalone`) | `apk-vX.Y.Z` | `release-apk.yml` | One GitHub release with both APKs and their SHA-256 |
| `Soneta-Extended.apk`, with Soneta Extended | `TMessagesProj_AppStandalone` (`afatExtendedStandalone`) | | | |
| Google Play bundle, without Soneta Extended and the updater | `TMessagesProj_App` | `play-vX.Y.Z` | `release-play.yml` | An AAB artifact; a draft on Play's internal track if a service account is set |

The two APKs are flavors of the `edition` dimension: `extended` depends on
`TMessagesProj_Modules/extended`, `standard` does not, and both depend on
`TMessagesProj_Modules/updater`. CI checks that the standard APK has no Soneta Extended and that
the store builds have neither module.
They are the same app, `app.soneta.android.web` signed with the same key and with the same version
code, so installing one over the other switches editions and keeps the user's chats and login.

## Versions

- `SONETA_VERSION_NAME` in `gradle.properties` is Soneta's version, `MAJOR.MINOR.PATCH`. Every
  build gets it as `versionName`.
- The version code comes from it: `MAJOR * 1,000,000 + MINOR * 1,000 + PATCH`, then one digit for
  the ABIs. So `1.2.3` is `10020039` for the APK and `10020031` for the bundle. It only grows
  while the version does.
- `APP_VERSION_NAME` and `APP_VERSION_CODE` stay Telegram's. Upstream merges update them, and
  Settings shows them after Soneta's version: `v1.2.3 (1002003), Telegram 13.4.4`.

## Making a release

1. Raise `SONETA_VERSION_NAME` in a pull request and merge it.
2. Tag the merge commit on `main` and push the tag:

   ```sh
   git tag apk-v1.2.3 && git push origin apk-v1.2.3    # both APKs
   git tag play-v1.2.3 && git push origin play-v1.2.3  # Google Play
   ```

   A tag that does not match `SONETA_VERSION_NAME` fails the workflow. The APKs and Google Play may
   be released on their own: the APKs can get a fix that Google Play does not.
3. For Google Play, roll the draft out in Play Console, or upload the AAB from the workflow's
   artifacts when there is no service account.

The newest APKs are always at

- <https://github.com/soneta-social/android/releases/latest/download/Soneta.apk>, the standard APK;
- <https://github.com/soneta-social/android/releases/latest/download/Soneta-Extended.apk>, with Soneta Extended;

which the download buttons on soneta.co are meant to use. Keep the files' names: a version in them
would break the links, and the updaters look for them.

## In-app updates

Both APKs update themselves from this repository's GitHub releases (`SonetaUpdater` in
`TMessagesProj_Modules/updater`). Every few hours, and when the user taps *Check for updates* in
Settings → Updates, it reads the releases, takes the newest one tagged `apk-vX.Y.Z` that is
neither a draft nor a pre-release and has its edition's APK, and offers it when its version is
higher than the installed one. An APK knows its edition from the `app.soneta.edition` meta-data in
its manifest, `standard` or `extended`, and downloads only its own file: `Soneta.apk` or
`Soneta-Extended.apk`. It installs it only if:

- its SHA-256 matches the digest GitHub shows for the asset, or else the asset of the same name
  with `.sha256` appended;
- it is the installed app's package, with the release's version code and the same edition;
- it is signed with the same key as the installed app.

So a release must keep the tag pattern and the four asset names the workflow gives it.
Soneta 1.1.0's updater only knows `Soneta.apk`, so 1.1.0, which had Soneta Extended, updates to the
standard APK; its users get Soneta Extended back by installing `Soneta-Extended.apk` over it.

Release notes appear in the update sheet: GitHub's generated notes are shown without pull request
links and authors, and hand-written notes as they are. To hold an update back, publish it as a pre-release or
a draft. To withdraw one, delete the release or mark it a pre-release; apps that have not installed
it yet stop offering it at their next check.

Soneta 1.0.0 predates the updater: its users must install the next release by hand from the download link.

The release build compiles the native libraries for four ABIs, so it takes a long while. Running
a workflow by hand (Actions → Run workflow) builds without releasing; so does a pull request that
changes the release workflows.

## Secrets

Set them in Settings → Secrets and variables → Actions. A release fails without its key and API
credentials rather than fall back to the test key in the repository.

| Secret | For |
|---|---|
| `SONETA_APK_KEYSTORE_BASE64`, `SONETA_APK_KEYSTORE_PASSWORD`, `SONETA_APK_KEY_ALIAS`, `SONETA_APK_KEY_PASSWORD` | The key that signs the APK |
| `TELEGRAM_API_ID_APK`, `TELEGRAM_API_HASH_APK` | The APK's own `api_id` from my.telegram.org |
| `SONETA_PLAY_KEYSTORE_BASE64`, `SONETA_PLAY_KEYSTORE_PASSWORD`, `SONETA_PLAY_KEY_ALIAS`, `SONETA_PLAY_KEY_PASSWORD` | The Google Play upload key |
| `TELEGRAM_API_ID_PLAY`, `TELEGRAM_API_HASH_PLAY` | The Play build's `api_id` |
| `PLAY_SERVICE_ACCOUNT_JSON` | Optional: uploads the bundle to Play |

Never use Telegram's official `api_id`: it breaks Telegram's API terms and gets accounts banned.

### Creating the keys

Keep each keystore and its passwords outside the repository, backed up. Losing the APK key means
users must uninstall Soneta to install an update.

```sh
keytool -genkeypair -v -keystore soneta-apk.jks -alias soneta-apk \
  -keyalg RSA -keysize 4096 -validity 10000
keytool -genkeypair -v -keystore soneta-play-upload.jks -alias soneta-upload \
  -keyalg RSA -keysize 4096 -validity 10000
```

Then store them as secrets with the GitHub CLI; it asks for each value:

```sh
base64 -i soneta-apk.jks | gh secret set SONETA_APK_KEYSTORE_BASE64 --repo soneta-social/android
gh secret set SONETA_APK_KEYSTORE_PASSWORD --repo soneta-social/android
gh secret set SONETA_APK_KEY_ALIAS --repo soneta-social/android
gh secret set SONETA_APK_KEY_PASSWORD --repo soneta-social/android
```

and the same for `SONETA_PLAY_*` with `soneta-play-upload.jks`.

Google Play signs the app itself (Play App Signing); the upload key only proves an upload comes
from you, and Play Console can reset it if it is lost.

### Signing on your machine

The same names in `local.properties` sign local release builds, with `SONETA_APK_KEYSTORE` and
`SONETA_PLAY_KEYSTORE` as paths to the keystores. Without them, release builds are signed with the
test key in `TMessagesProj/config/release.keystore`.
