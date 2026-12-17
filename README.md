# Rex RSS

A calm feed reader for Android: an open-source client for [Miniflux](https://miniflux.app) with no unread counts. Home lists blogs, not posts, sorted by when each last published. Blogs sit at subscription levels, filters stay visible with their reasons, and the reader remembers its place and renders footnotes, tables and maths properly.

**Download:** the latest release is on the [Releases page](https://github.com/reo-sam/rex-rss/releases): an APK for Android 10 and later, an `.msi` for Windows and a `.deb` for Debian and Ubuntu. It needs your own Miniflux server. How every screen and option works is in the [manual](docs/MANUAL.md), which is also in the app under Settings → Help.

On Windows and Linux, Rex signs in and shows Home, levels and the Digest like the phone app, but posts open in your browser for now. The Windows installer isn't signed: on first run SmartScreen says "Windows protected your PC"; choose **More info**, then **Run anyway**. Your sign-in and data stay in `%APPDATA%\Rex` across upgrades.

CI also builds every push; its runs carry a debug APK (`rex-android-debug-apk`), the `.msi` and the `.deb` as artifacts, versioned 0.1.<run>.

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
./gradlew :desktopApp:packageMsi            # Windows installer (on Windows), packageDeb on Linux
```

- Design: [docs/SPEC.md](docs/SPEC.md) and the build tasks in [docs/tasks/](docs/tasks/)
- Test server and fixtures: [docs/testing.md](docs/testing.md)

Licence: [GPL-3.0](LICENSE).

Rex is free and always will be. If it's useful to you and you'd like to say thanks, you can [sponsor it on GitHub](https://github.com/sponsors/reo-sam). Nothing in the app depends on it.
