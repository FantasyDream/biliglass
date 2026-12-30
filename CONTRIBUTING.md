# Contributing to BiliGlass

Thanks for your interest in improving BiliGlass.

## Development setup

1. Install JDK 17 and Android SDK platform `android-37.1` plus Build-Tools `37.0.0`.
2. Set `ANDROID_HOME` or create an untracked `local.properties` with `sdk.dir=...`.
3. Run the unit tests and lint before sending a pull request:

```bash
./gradlew :core:designsystem:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug
```

4. Build a debug APK to verify packaging:

```bash
./gradlew :app:assembleDebug
```

## Code style

- Follow Kotlin official style and the existing package and naming conventions.
- Keep changes focused and avoid unrelated refactors.
- Add or update tests for behavior changes when practical.
- Keep UI strings consistent with the existing Chinese interface unless a feature explicitly targets another locale.

## Privacy rules

- Never commit real account names, UIDs, cookies, tokens, signed URLs, personal screenshots, logs, or emulator images.
- Use synthetic values in tests.
- Keep credentials, `local.properties`, keystores, and generated screenshots out of commits.
- When sharing logs or screenshots in an issue, remove or mask account and device identifiers first.

## Pull requests

Please describe the problem, the approach, and the validation performed. Include screenshots only when they contain no personal data. By contributing, you agree that your contributions are licensed under GPL-3.0.
