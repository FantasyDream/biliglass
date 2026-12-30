# BiliGlass

[![Android CI](https://github.com/FantasyDream/biliglass/actions/workflows/android.yml/badge.svg)](https://github.com/FantasyDream/biliglass/actions/workflows/android.yml)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)

BiliGlass is an unofficial Android client for Bilibili built with Kotlin, Jetpack Compose, and AndroidX Media3. It focuses on a fluid glass-inspired interface, a full-featured video and live playback experience, and privacy-conscious local credential handling.

> BiliGlass is not affiliated with, endorsed by, or sponsored by Bilibili. Bilibili and related marks belong to their respective owners. Use this project at your own risk and comply with applicable laws and service terms.

## Features

- **Discovery and search** — home recommendations, hot videos, bangumi, cinema, category feeds, rankings, and scoped search.
- **Video playback** — DASH, HLS, and progressive playback; quality and audio-track selection; speed, loop, sleep timer, picture-in-picture, background playback, remember-progress, and gesture controls.
- **Subtitles and danmaku** — online and local subtitles, translation overlay, configurable subtitle appearance, danmaku rendering, filtering, and chapter/heat progress bars.
- **Live rooms** — live chat, danmaku overlay, SuperChat cards, quality and line selection, gestures, and picture-in-picture.
- **Community** — comments and inline nested replies, dynamics, articles, topics, messages, and member spaces.
- **Library** — history, favorites, watch-later, subscriptions, local offline downloads, and multiple account roles.
- **Customization** — light/dark themes, custom fonts, glass effects, playback preferences, archive/WebDAV settings, and diagnostics with log redaction.
- **Deep links** — `bilibili://`, `b23.tv`, and supported `bilibili.com` links.

## Requirements

- JDK 17
- Android SDK platform `android-37.1` and Build-Tools `37.0.0`
- Android Studio with Android Gradle Plugin 9.5.3 or compatible tooling
- The Gradle wrapper is included (Gradle 9.8.1)

The app has `minSdk = 26` and `compileSdk = 37.1`.

## Build

Point Gradle at your Android SDK with `ANDROID_HOME`, or create an untracked `local.properties` containing `sdk.dir=/path/to/android-sdk`:

```bash
export ANDROID_HOME=/path/to/android-sdk
export JAVA_HOME=/path/to/jdk-17

./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Test

```bash
./gradlew :core:designsystem:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug
```

Instrumented tests require a connected device or emulator:

```bash
./gradlew :app:connectedDebugAndroidTest
```

Optional screenshot automation lives in `scripts/`. Account-specific values are supplied through environment variables such as `BILIGLASS_SELF_MID` and `BILIGLASS_SELF_NAME`; generated screenshots are ignored by Git.

## Project Structure

- `app/` — Android application, feature modules, data layer, resources, and tests.
- `core/designsystem/` — shared Compose theme, glass surfaces, typography, and layout primitives.
- `baselineprofile/` — baseline profile generation.
- `benchmark/` — macrobenchmark and media playback performance tests.
- `scripts/` — optional UI capture helpers.

## Privacy and Security

- Account credentials are stored in app-private encrypted storage backed by Android Keystore.
- Diagnostic logs redact cookies, authorization headers, tokens, and signed query parameters.
- This repository must never contain real cookies, access tokens, account IDs, personal screenshots, signing keys, emulator images, or `local.properties`.
- Emulator data and login state belong outside the repository (for example under `~/.android/avd/`) and are ignored by Git.

Please report security issues privately as described in [SECURITY.md](SECURITY.md).

## Contributing

Contributions are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) and [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) before opening a pull request.

## License

BiliGlass is licensed under the GNU General Public License v3.0. See [LICENSE](LICENSE).

Some design-system components and protocol behavior were informed by or adapted from [Oolong](https://github.com/HuanCheng65/Oolong) and [PiliPlus](https://github.com/bggRGjQaUbCoE/PiliPlus), both licensed under GPL-3.0.
