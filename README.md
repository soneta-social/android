## Soneta for Android

Soneta is an unofficial messaging client for the [Telegram](https://telegram.org) network. It is a fork of
[Telegram for Android](https://github.com/DrKLO/Telegram) and is not affiliated with or endorsed by Telegram.

Soneta is licensed under GNU GPL v. 2 or later, like the upstream project (see [LICENSE](LICENSE)).

Telegram API manuals: https://core.telegram.org/api

MTProto protocol manuals: https://core.telegram.org/mtproto

### Upstream

The `upstream` branch mirrors DrKLO/Telegram. To pull a new upstream release into a review branch, run
`scripts/sync-upstream.sh`. Java packages (`org.telegram.*`) are deliberately kept as is, so that
upstream merges stay small. The Soneta branding lives in:

- `gradle.properties`: `APP_PACKAGE` (the application id, `app.soneta.android`)
- `TMessagesProj/src/main/res/values*/strings.xml`: `AppName` and the strings about the app itself
- `TMessagesProj/src/main/java/org/telegram/messenger/SonetaBranding.java`: rebranding of cloud langpack strings
- `TMessagesProj/src/main/java/org/telegram/messenger/BuildVars.java`
- `TMessagesProj/src/main/res/xml/` (account type and contact MIME types)

### Compilation Guide

You will require Android Studio 2025.1.4, Android NDK 27.2.12479018 and Android SDK 36.

1. Clone the source code with its submodules:
   ```bash
   git clone --recursive --shallow-submodules <repository-url> soneta
   ```
   In case you forgot the `--recursive` flag, run:
   ```bash
   git submodule init && git submodule update --init --recursive --depth=1
   ```
2. Obtain your own `api_id` and `api_hash` at https://my.telegram.org and add them to `local.properties`
   in the project root (it is git-ignored; start from `local.properties.example`), or export them as
   environment variables:
   ```properties
   TELEGRAM_API_ID=123456
   TELEGRAM_API_HASH=0123456789abcdef0123456789abcdef
   ```
3. Copy your release.keystore into TMessagesProj/config and fill out RELEASE_KEY_PASSWORD,
   RELEASE_KEY_ALIAS, RELEASE_STORE_PASSWORD in gradle.properties.
4. Go to https://console.firebase.google.com/, create Android apps with application IDs `app.soneta.android`,
   `app.soneta.android.beta` and `app.soneta.android.web`, and replace the `google-services.json` files
   (in TMessagesProj and the TMessagesProj_App* folders) with yours. The files in the repo are placeholders
   carried over from upstream.
5. Review the remaining values in `BuildVars.java` (SafetyNet key, Google auth client id, Huawei ids).
6. Open the project in Android Studio (open, not import) and build.

### Proxy fallback

When Telegram cannot be reached directly (it is blocked in the user's country), the app connects
through a free public MTProto proxy and moves to the next one when it stops working
(`ProxyFallbackController.java`). The proxies come from public lists that other people keep:

- `scripts/proxy-list/collect.py` gathers them, drops what is malformed or refuses connections,
  and puts fake TLS proxies first;
- the `Proxy list` workflow runs it hourly and force-pushes the result to the `proxy-list` branch,
  which the app downloads from raw.githubusercontent.com or jsDelivr;
- `TMessagesProj/src/main/assets/soneta_proxies.txt` is the copy a first launch uses before it can
  download anything; release builds refresh it from the `proxy-list` branch.

The fallback can be turned off under Settings → Data and Storage → Proxy.

### Editions

The standalone APK comes in two editions, flavors of `TMessagesProj_AppStandalone`: `extended`
(`Soneta.apk`) with Soneta Extended (`TMessagesProj_Modules/extended`: ghost mode, message history,
filters and more), and `lite` (`Soneta-Lite.apk`) without it. Both update themselves from GitHub
releases (`TMessagesProj_Modules/updater`, Settings → Updates); the Google Play build has neither
module. See [RELEASING.md](RELEASING.md).

### Localization

Translations come from https://translations.telegram.org/en/android/ (cloud langpacks).
