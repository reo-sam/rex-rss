# Rex RSS

A calm feed reader for Android: an open-source client for [Miniflux](https://miniflux.app) with no unread counts. Home lists blogs, not posts, sorted by when each last published. Blogs sit at subscription levels, filters stay visible with their reasons, and the reader remembers its place and renders footnotes, tables and maths properly.

Status: early development (milestone M1: sign in to Miniflux, Home, blog pages and a reader that remembers its place). CI builds a debug APK on every push; download it from the run's artifacts as `rex-android-debug-apk`.

## Build

Kotlin Multiplatform with Compose Multiplatform. Needs JDK 17 or later and the Android SDK (`ANDROID_HOME` or `local.properties`).

| Module | What it is |
| --- | --- |
| `shared` | Common code and UI, used by both apps |
| `androidApp` | Android app (Android 10 and later) |
| `desktopApp` | Desktop app (Compose Desktop) |

```sh
./gradlew :shared:allTests                  # unit tests (the sync integration test needs the test server, see docs/testing.md)
./gradlew :androidApp:assembleDebug         # androidApp/build/outputs/apk/debug/androidApp-debug.apk
./gradlew :desktopApp:run                   # opens the desktop window
```

- Design: [docs/SPEC.md](docs/SPEC.md) and the build tasks in [docs/tasks/](docs/tasks/)
- Test server and fixtures: [docs/testing.md](docs/testing.md)

Licence: [GPL-3.0](LICENSE).
