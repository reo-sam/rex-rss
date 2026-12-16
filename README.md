# Rex RSS

A calm feed reader for Android: an open-source client for [Miniflux](https://miniflux.app) with no unread counts. Home lists blogs, not posts, sorted by when each last published. Blogs sit at subscription levels, filters stay visible with their reasons, and the reader remembers its place and renders footnotes, tables and maths properly.

Status: early development (milestone M1: sign in to Miniflux, Home, blog pages and a reader that remembers its place). CI builds a debug APK on every push; download it from the run's artifacts as `rex-android-debug-apk`.

## Desktop

CI also builds the desktop app on every push. It signs in and shows Home like the phone app, but its reader only offers "Open in browser" for now.

- **Windows:** the run's artifact `rex-windows-msi` holds `Rex-1.0.<run>.msi`. It installs for your user only, with no administrator prompt, and adds Rex to the Start menu and the desktop. A newer `.msi` replaces the installed one; your sign-in and data stay in `%APPDATA%\Rex`.
- **Linux:** the artifact `rex-linux-deb` holds a `.deb` (`sudo apt install ./rex_1.0.<run>_amd64.deb`).

The installers are not signed. On first run Windows SmartScreen says "Windows protected your PC": choose **More info**, then **Run anyway**. Windows may also mark the downloaded file as blocked; if the installer won't open, right-click it, choose **Properties** and tick **Unblock**.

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
