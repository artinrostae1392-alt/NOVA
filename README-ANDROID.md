# NOVA Android

The Android app is a lightweight WebView shell around the offline HTML game.

## Build
- Android Gradle Plugin: 8.7.3
- Gradle: 8.9
- JDK: 17
- Minimum Android: 6.0 (API 23)
- Target Android: API 28

The game is bundled at `app/src/main/assets/index.html`; no network connection is required to play.
GitHub Actions builds a debug APK on pushes to `main` and on manual workflow dispatch. Download it from the workflow run's **Artifacts** section as `NOVA-debug-apk`.

This repository setup does not itself mean an APK has already been built. The first successful Actions run will produce the installable APK.
