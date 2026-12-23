# Rex RSS

A calm feed reader for Android, Windows, Linux and (sideloaded) iPhone, with no unread counts. Home lists blogs, not posts, sorted by when each last published. Each blog sits at a level (Front, Shelf, a weekly or monthly Digest, or Quiet), and Rex may suggest a move, which happens only if you accept it. The reader remembers its place, opens footnotes in a sheet, turns embedded videos into cards, lets you zoom into images, and runs no scripts from posts. Filters hide what you never want to see, each hidden post still a tap away with its reason, and search finds any post by a word in its text. If you switch it on, Rex also reads posts aloud with your phone's own voices, offline, on Android and iPhone.

Rex works on its own, fetching each blog itself, or with your [Miniflux](https://miniflux.app) server, which keeps several devices in step. Either way, it can keep a weekly copy of your settings in a folder you choose, and share your levels and rules with your other devices through it, when your own sync app keeps that folder in step.

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/01-home.png" width="200" alt="Home: blogs, not posts">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/03-reader.png" width="200" alt="The reader">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/04-levels.png" width="200" alt="Levels">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/06-search.png" width="200" alt="Search">
</p>

**Download:** the latest release is on the [Releases page](https://github.com/reo-sam/rex-rss/releases): an APK for Android 10 and later, an `.msi` for Windows, a `.deb` for Debian and Ubuntu, and an unsigned `.ipa` for iPhone (iOS 16 or later) to sideload with SideStore or AltStore (see "On iPhone" in the manual). No server is needed: choose "Start on this phone" and import an OPML file from your old reader, or add blogs one by one. How every screen and option works is in the [manual](docs/MANUAL.md), which is also in the app under Settings → Help.

Rex doesn't update itself. To be told of new versions and install them in a tap, add it to [Obtainium](https://apps.obtainium.imranr.dev/redirect.html?r=obtainium://add/https://github.com/reo-sam/rex-rss), which follows this repository's releases.

On Windows and Linux, Rex shows Home, levels, the Digest and posts like the phone app, with or without Miniflux, and draws posts itself, with no browser inside it. The Windows installer isn't signed: on first run SmartScreen says "Windows protected your PC"; choose **More info**, then **Run anyway**. Your sign-in and data stay in `%APPDATA%\Rex` across upgrades.

CI also builds every push; its runs carry a debug APK (`rex-android-debug-apk`), the `.msi` and the `.deb` as artifacts, and the iPhone `.ipa` (`rex-ios-ipa`) when shared or iOS code changed. Test builds carry the next release's version with `-dev.<run>`, and install over the last release.

**Releasing:** raise `versionCode` and `versionName` in `androidApp/build.gradle.kts` (0.4.2 is 402), add `docs/releases/v<version>.md` and `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`, merge, then start CI from the Actions tab with the release, such as `v0.4.2`. CI refuses a release that doesn't match the version in the build file. The release APK is reproducible: F-Droid builds the same bytes from the tag, which the `Reproducible release APK` job checks on every push.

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
- Security, and how to report a problem privately: [SECURITY.md](SECURITY.md)

Licence: [GPL-3.0-or-later](LICENSE): the GNU General Public License, version 3 or, at your choice, any later version.

Rex is free and always will be. If it's useful to you and you'd like to say thanks, you can [sponsor it on GitHub](https://github.com/sponsors/reo-sam). Nothing in the app depends on it.
