# Security

## Reporting a weakness

Please report security problems privately, not in a public issue. Use **Report a vulnerability** on this repository's [Security tab](https://github.com/reo-sam/rex-rss/security), which opens a private advisory that only you and the maintainer can see. Say what you found, which Rex version and platform, and how to reproduce it.

Fixes ship in a new release. Only the latest release is supported.

## Where to get Rex

The only official builds are on the [Releases page](https://github.com/reo-sam/rex-rss/releases) (and in CI runs of this repository, as test builds). Rex for Android is signed with one key. Its certificate's SHA-256 fingerprint is:

```
DD:34:C7:3D:B3:44:55:37:B5:6A:1C:85:53:84:66:1A:47:F0:7B:E2:DB:FF:24:35:88:ED:90:BE:05:7C:53:FB
```

`apksigner verify --print-certs rex-<version>-android.apk` prints it, and Android refuses to install an update signed with any other key. The Windows installer isn't signed yet.

## What Rex defends against

Rex shows posts written by other people, so it treats every feed as untrusted.

- **No scripts from posts.** The reader runs with JavaScript off, and without access to the phone's files.
- **Cleaned HTML, twice.** With Miniflux, your server cleans each post; on its own, Rex cleans each post before keeping it. Then, whichever way a post came, Rex cleans it again with its own allow-list just before showing it, so the reader never depends on another program's cleaning. Only plain document markup gets through: text, lists, tables, images, audio and video, and MathML. Scripts, styles, forms, frames, objects, embeds, SVG and event attributes are removed, and `javascript:` and other non-web addresses with them.
- **Players become cards.** Embedded players (iframes, and old `<embed>` and `<object>` players) become cards that open the video or audio in its app or your browser; nothing of theirs loads in the reader. Audio and video in a post load nothing until you press play.
- **Links leave only for the web and mail.** A link in a post opens in your browser or mail app, and only `http`, `https` and `mailto` links do; a post can't open another app. Footnotes, links within the post and images stay in the reader.
- **Your Miniflux API key** is encrypted with the Android Keystore on phones, and on Windows and Linux kept in a file only your account can read. It is never written to a settings file or a crash report.
- **Plain HTTP** is allowed, because many Miniflux servers are reached over Tailscale or a home network by `http://`. Rex warns when an `http://` server address isn't private. Addresses typed without a scheme get `https://`.
- **Nothing is sent about you.** No accounts, analytics or advertising. Crash reports stay on the device until you share one yourself.

## Out of scope

Problems in Miniflux itself belong with [Miniflux](https://github.com/miniflux/v2). A blog's own content, such as tracking images it embeds, is the blog's; Rex loads a post's images like a browser would.
