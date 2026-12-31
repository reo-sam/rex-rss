# Rex RSS: specification

Copied from the living proposal on 16 Dec 2026 (https://claude.ai/artifact/9BKDfaS33sikUiU2V59f56). Where the two differ, the owner decides which is current.

## Summary

Rex is an open-source feed reader for Android, Windows and Linux with no unread counts. Its home screen lists blogs, not posts. It works on its own, fetching each blog itself, or with a Miniflux server, which then fetches and keeps several devices in step. The app adds what no current reader combines: a home view of blogs sorted by when they last published, each showing its latest two posts; four subscription levels on one screen; per-blog filters that stay visible, with the reason each post was hidden; rule suggestions drawn from a dislike button; and a reader that remembers its place and renders footnotes, tables and embedded media properly.

The design follows dynomight's essay "Feed readers have colossal screaming design issues" (December 2026) where its argument holds, and departs from it where it doesn't (next section). Name: Rex RSS. Licence: GPL-3.0-or-later.

## Problem and what we take from the essay

The essay argues that feed readers lose to social media because using one feels like clearing a backlog, not browsing a menu. It sets out six laws: no unread counts; no flat list of all recent posts; no hard or annoying choices forced on the user; as engaging as the user wants; good tradeoffs; and several views with different tradeoffs. Its central tension: no single view shows what is new, avoids dread, hides what you won't like and keeps things in a predictable place.

| Premise | Verdict | Consequence for us |
| --- | --- | --- |
| Unread counts make reading feel like a chore | Holds for many users, not all; readers of Current and Reeder split on it | No counts by default; an optional "Everything" view for completionists |
| A flat list of all posts lets prolific blogs crowd out the rest | Holds once you follow more than a few dozen blogs | Home is grouped by blog, capped at N posts each |
| Feed readers lose mainly because of poor design | Overstated. Blogs reach readers through email and social media too; podcasts had no other channel and a preinstalled app. The podcast comparison flatters design | Design is necessary, not sufficient. We build for a committed user first, not for mass adoption |
| Filtering from ratings is an easy problem, like spam | Overstated. Spam filters learn from pooled data across millions of users; one user gives a few dozen labels. His own examples (Open Threads, word count) are rules, not models | Ship explainable rule suggestions first; learned scoring is optional and late |
| Filtered posts should stay visible on the blog's page, with the reason | Sound, and rare in existing readers | Core feature |
| Multi-device sync can wait | Sound for a new app; and Miniflux already syncs feeds and read state | Only the app's own state (levels, rules, positions) stays local in v1 |
| Taste, not code, is the bottleneck | Sound | The owner reviews each milestone on the device before the next starts |

## Prior art

No existing reader meets the essay's criteria; each one solves a single piece. None of those pieces is available on Android.

| Reader | Platform, status | Gets right | Falls short | What we take |
| --- | --- | --- | --- | --- |
| [Fraidycat](https://fraidyc.at/) | Browser extension and Linux app; last release May 2021 | No unread counts or inbox; a page of follows sorted by recent activity, each with recent titles; per-follow importance from real-time to yearly | Reading happens on the original site; desktop only; dormant | The home view and the idea of levels |
| [Current](https://apps.apple.com/us/app/current-reader/id6758530974) (Terry Godier, 2026) | iPhone, iPad, Mac; paid; syncs with Miniflux | No counts; items age out; offers to rate-limit a source that floods the feed | Still one river of posts; Apple only; some find its rate-limit prompts intrusive | Ageing posts out; suggestions must stay quiet |
| [Reeder](https://apps.apple.com/us/app/reeder/id6475002485) (2024 onward) | Apple only; subscription | Timeline position instead of counts, synced across devices; keyword filters | Flat timeline; users miss seeing what they've already read | Dim read items rather than hide them |
| [NewsBlur](https://newsblur.com/features/intelligence-training) | Web, iOS, Android; hosted | Thumbs up or down on author, tag, title, text or URL sorts stories into Focus, Unread, Hidden; hidden stories can be shown; 2026 adds plain-English classifiers and folder or global scope | Keeps unread counts and the inbox model; training has existed since 2011 without making feed readers popular | The classifier model and its explanations |
| [Miniflux](https://miniflux.app/docs/rules.html) | Self-hosted server (our backend) | Block and keep rules on title, URL, tag, author | Rules are regular expressions; blocked entries are never stored, so nothing shows what was filtered | Do filtering in the client, not with server block rules |
| Capy, FeedFlow, Read You | Android, open source | Solid conventional readers; FeedFlow can hide counts and block words | Inbox model; no levels or grouped home | Baseline to beat on speed |
| [Castro 2](https://castro.fm/blog/castro-2-is-now-available) (podcasts, 2016) | iOS | New episodes go to an inbox; favourite shows can be set to queue automatically | Triage is still a chore | Two or more subscription levels lower the cost of subscribing |

## Scope and platform

Rex is a native app for Android 10 or later, with Windows and Linux builds from the same code. It has two modes. On its own, it fetches each blog’s feed on the device. With a Miniflux server, the server fetches and Rex syncs, which also keeps several devices in step. Rex began as a Miniflux-only client; M4 added the standalone mode, because requiring a server stopped most readers, the essay’s author among them, before they started.

- **Platform:** Android 10 or later first, then Windows and Linux. Kotlin Multiplatform with Compose Multiplatform, SQLDelight for the database, and WorkManager for background work on Android. The phones’ web view and background fetching are written per platform; the desktop has no web view, and draws each post itself in Compose from the same rewritten HTML, its pictures with Skia and JSVG (M9).
- **Sources:** everything goes through one `FeedSource` interface with two implementations: the Miniflux REST API with an API key, and on-device fetching of RSS, Atom and JSON Feed with conditional requests.
- **Unsubscribing with Miniflux:** `DELETE /v1/feeds/{id}` deletes the feed and every post in it, starred ones too, and can’t be undone, so the server is told only once Undo has run out with Rex open. If the blog has starred posts, Rex first says how many go, as the server counts them, and asks. The blog is hidden at once, its posts in Search and Everything too. A Rex closed while Undo is offered offers it again. After Undo, a server that can’t be reached or is in trouble (no answer, 5xx, 408, 429, or something other than Miniflux answering) is asked again at every sync, and its list of feeds doesn’t bring the blog back; a feed it no longer has counts as deleted. A refusal (401, 403, other 4xx) brings the blog back with the reason, kept until it has been shown. Once the server has deleted it, Rex deletes its copy and leaves a removal marker for the devices sharing its folder.
- **Source of truth:** with Miniflux, the server owns feeds, entries and read status, and Rex writes read and starred back so its web pages agree. On its own, the device owns everything. Either way Rex owns levels, rules, ratings and reading positions; a settings file carries them, and the subscription list, between devices and modes.
- **Licence:** GPL-3.0-or-later, so anyone who distributes a modified version must publish its source.
- **Distribution:** GitHub releases (0.1 to 0.8.0 so far: a signed, reproducible APK, a Windows installer, a Debian package and an unsigned iPhone build), which Obtainium can follow for updates; F-Droid from mid-June 2027, once Rex has six months of public development, as F-Droid’s inclusion policy asks; Play Store later. Free everywhere with every feature; a GitHub Sponsors link for anyone who wants to say thanks.

**Not planned for now:** an App Store build and Mac (the iPhone gets only an unsigned build for sideloading, M6); syncing Rex’s own state across devices (the settings file copies it, and Miniflux keeps posts and read status in step); discovering new blogs; podcasts and video; AI summaries; notifications or an app badge.

## Core design

The app has four screens: Home, Blog, Reader and Levels, plus a Digest tab. No screen shows a count of unread items.

### Home

Home lists blogs, sorted by when each last published. The blog’s name is a small label in the accent colour, tight above its posts, with a larger gap before the next blog; the Digest groups its posts the same way. Before the name is the blog’s icon, about as high as the name’s text and with nothing behind it, or a quiet tile with the name’s first letter, so names keep one edge. Under each blog are its latest two post titles (three in settings) with their age (3h, 4d, 2w), however old they are. A post that takes ten minutes or more to read shows its reading time before its age (14 min · 3d), at 238 words a minute, counted from the full article once one is loaded; shorter posts, and truncated excerpts, show none. Posts already opened are dimmed but stay in place. Tapping a title opens the post; tapping the blog name opens its page. Going back finds Home, like every other list, where it was left. A blog that posts ten times a day still takes one card, so frequency cannot buy attention.

**Icons** are there to tell blogs apart, so one that doesn’t is not shown. Rex compares the pictures themselves: one used by blogs of different sites is shown on none of them. Blogs count as one site when they share a host and one blog’s address contains the others’ (a blog and its category feed), so two writers on one host don’t both get the platform’s picture. This is worked out from the blogs followed at the moment, with no list of platforms, so a platform’s picture on the only blog followed there can’t be recognised. An icon that can’t be seen on the theme’s background has its colours taken most of the way to the text’s. With Miniflux, icons come from the server (`/v1/icons/{id}`) after a sync; on its own, Rex looks at the page the blog was added from, the icon the feed names (an RSS image only if roughly square), the site’s page and `/favicon.ico`, by the same address, redirect and mobile data rules as feeds, once, and again after 30 days if there was none or one day if the site couldn’t be reached. Files are strangers’: at most 512 KB and 2048 dots on a side, no elaborate SVGs, and drawn from a copy of at most 96 dots. Fetching icons never delays or fails a sync or adding a blog. Search, Levels, a blog’s page and Older show no icons.

### Subscription levels

Every blog sits at one of four levels. All four appear on one Levels screen as bands, and blogs are dragged between them. Each blog’s row shows when it last posted (2w · Quiet), so a Quiet blog’s new post can be seen without it announcing itself.

| Level | On Home | New posts |
| --- | --- | --- |
| Front | Pinned above the recency list | Stay at the top of the card until opened |
| Shelf (default for new subscriptions) | In the recency list | Dimmed only once opened, as on every level; after 30 days without a post, the blog moves to a collapsed Older section at the foot of Home |
| Digest | No | Collected into a weekly Digest tab |
| Quiet | No | Only on the blog's page; the blog acts as a bookmark |

The app may suggest moving a blog between Shelf and Digest, based on how often its posts are opened, at most once a month and only after 30 days of use. A blog that hasn't posted in a year is suggested for Quiet from the first day, since that needs no history. Accepted moves are logged on the Levels screen with an undo. A blog the user placed by hand is never moved automatically.

### Blog page

Shows every post from that blog, newest first. Filtered posts sit in a collapsed Filtered section; each carries a chip naming the rule that hid it ("title contains Open Thread", "over 3,000 words"). Tapping a chip edits or deletes the rule, and the list updates at once.

### Reader

Opens at the place the user left off. Renders the full content the feed sent, with a one-tap fetch of the original page for truncated feeds. With Miniflux the fetch goes through the server first; on its own, Rex fetches the page on the device straight away. When the server is refused, as Bloomberg refuses it, Rex extracts the article on the phone instead and shows whatever the site gives a visitor (for Matt Levine, the lead photo and the opening paragraphs). When that is still shorter than a full article, the text ends with a plain line, "Continues on the site", that opens the post in the browser. It ends with a quiet thumbs-down and a link to the blog's page.

### Everything view

A flat, newest-first list of all posts, kept for completionists (law 6). It is reached from a menu, never shown as Home.

Shipped in M5 with search, whose results use the same list.

## Curation

Curation has three layers, and the app works sensibly with none of them used. Levels shipped in M2, rules and thumbs-down in M5; Chef’s Choice comes later, if at all. Every layer is explainable: anything hidden is hidden by a rule the user can see.

1. **Levels** (above): coarse, per blog, one drag.
2. **Rules:** per blog or global, created from the blog page in three taps. Three kinds only: title contains a phrase; word count above or below a number; category or tag. Rules hide posts in the app and never delete them on the server.
3. **Suggested rules:** the thumbs-down on a post is logged. When three disliked posts from one blog share a title phrase, a tag or a length band, the app proposes the rule once, in place: "You've disliked 3 posts titled Open Thread from Alice's blog. Hide these?" A suggestion that is declined is not offered again for that blog.

**Learned scoring (optional, late):** a small per-user model, such as logistic regression on blog, title words, length and how much of each post was read. It feeds a separate Chef's Choice tab of at most ten posts, with an engagement slider that weighs explicit dislikes against reading behaviour. It ships off by default, and only after rules have proved insufficient in daily use. A few dozen ratings will not train anything better than the rules themselves.

## The small things

Each of these has a test the milestone must pass.

| Requirement | Approach | Acceptance test |
| --- | --- | --- |
| Subscribe by sharing | Android share target; feed discovery through Miniflux, then create the feed. The add-feed screen says sharing is the easier way | Sharing a blog post's page from Chrome subscribes in two taps |
| Instant search | Local search of blog titles and URLs, prefix first, then fuzzy | Typing "dyn" lists matching blogs within 100 ms |
| Reading position | Scroll fraction saved per post as you read | Leave a post half-read, reopen it a day later: it opens at the same paragraph |
| Footnotes | Detect common footnote markup in the reader; show the note in a bottom sheet; fall back to an in-page jump with a back button | Every footnote in the test set opens in place; none launches the browser |
| Tables | Wide tables scroll sideways inside their own box; text is never shrunk to fit | A 12-column table stays readable at body size |
| Lists, quotes, expandable boxes, images | Native details and summary elements; WebP, AVIF and SVG images; maths left out for now (see below) | All match the rendered originals in the test set |
| Speed | Home and blog pages read from the local database; syncing runs in the background | Home appears in under 300 ms on a mid-range phone with 300 blogs |

The reader is a WebView with the app's own stylesheet and JavaScript off, because post bodies are untrusted HTML; native views cannot render tables and footnotes faithfully. What would need a script is done by rewriting the post's HTML on the Kotlin side before it is shown: footnote links that open a sheet, embedded players turned into cards, images that open a viewer. Everything else is Compose.

**Maths, left out for now (December 2026).** None of the 443 exported posts contains LaTeX, MathML or maths drawn by a script; the one apparent case was a link address. Rendering LaTeX with KaTeX in the reader would mean turning JavaScript on for untrusted post HTML, which gives up the reader's main protection for posts that never need it. MathML, if a feed sends it, already renders, because Android's WebView draws it natively.

If a followed blog starts sending raw LaTeX, maths comes in as one small step (estimated at $5–10 of agent time and about 0.5 MB):

- On the Kotlin side, find formulas between `\(` and `\)`, `\[` and `\]`, or `$$` and `$$`. A single `$` is never a delimiter, because finance posts are full of dollar amounts.
- Convert them to MathML with bundled KaTeX in a hidden WebView that has JavaScript on but holds only the formulas: no post HTML and no network access.
- Put the MathML into the post in place of the LaTeX. The reader keeps JavaScript off and draws the MathML itself.
- Test on posts from that blog, and on finance posts to show that dollar amounts are left alone.

## Listening

Rex reads posts aloud with the phone's own text-to-speech engine, the one Librera and similar readers use. It is planned as its own milestone (M7), after the iPhone build, and is free, not a paid tier.

- **Speech:** Android's built-in text-to-speech service, with whichever engine and voice the user has installed (Google, Samsung, RHVoice and others); on iPhone, iOS’s built-in voices. Each sentence’s voice follows its script, so Hindi and Urdu lines are read by Hindi and Urdu voices. No cloud voices and no cost per word.
- **Text:** taken from the version on screen (feed or full article), paragraph by paragraph. Headings, lists and image captions are spoken; tables, code and maths are skipped with a short spoken note; footnotes are skipped unless chosen.
- **Playback:** a registered Media3 media session and library service, so it continues with the screen off and works from the lock screen, the notification, headset buttons and Android Auto. Each sentence is synthesised to audio ahead of time and queued as one item in a standard player, so pause, speed, and back or forward by sentence or paragraph behave like any podcast app. The sentence being spoken is highlighted in the reader by the web view’s own find, as “find in page” does, so the reader’s scripts stay off. The Listen button sits in the reader’s floating bar and Listen next in the post menu, both shown only once switched on in Settings → Listening, so a reader who never listens keeps the five-button bar; the reading position follows it. If an engine cannot synthesise to audio, Rex falls back to speaking live, with the same highlighting. Android Auto shows only the Listen queue and recent posts, as titles; it lists apps installed from Play, so an F-Droid or GitHub install needs Android Auto's developer setting for unknown sources.
- **Queue:** "Listen next" adds a post to a queue that plays on, so a run of long posts works like a podcast playlist.

It will not win over podcast listeners. System voices are clearly synthetic, and people who listen to podcasts mostly want people talking. Its audience is readers like the owner, who already listen to text and want it in the same place they read.

## Appearance

Themes and fonts apply to the whole app and the reader alike, chosen from the reader's `Aa` sheet and from Settings.

| Theme | Background | Why |
| --- | --- | --- |
| Follow system (default) | Light or Dark, with the phone | No choice needed |
| Light | Off-white | Daytime |
| Dark | Dark grey | Night, any screen |
| Black | Pure black | OLED screens: saves battery, no glow at night |
| Sepia | Warm paper | Long reading in daylight |
| Gruvbox Light | Gruvbox cream | Owner's request |
| Gruvbox Dark | Gruvbox charcoal | Owner's request |

Monokai is left out. It is a code-editor theme, with saturated pink and green meant to tell syntax apart; in running prose those colours fall on links and headings and pull the eye away from the text. Sepia takes its place.

**Fonts:** bundled, so they look the same on every phone, all under the SIL Open Font License, which allows bundling in a GPL app: Literata (the default serif, designed for long reading on screens), Source Sans 3 (sans), Atkinson Hyperlegible Next (for low vision and tired eyes) and Source Code Pro (code blocks only). The phone's own serif and sans stay available as fourth and fifth choices. They ship as compressed WOFF2 with real italics, cut to Latin, Latin Extended and, for Literata and Source Sans, Greek: about 0.6 MB in all. Maths operators and other scripts fall back to the phone's fonts character by character; LaTeX formulas aren't rendered for now (see Maths, under The small things). Brill was ruled out by its non-commercial, no-redistribution licence, and Charis because it has no Greek.

## What real feeds show

An export of 443 posts from the owner's 41 feeds (15 December 2026; full details in the private test-data repository) changed the design in six ways:

- **Dormant blogs:** about a quarter of feeds had no posts left on the server; Miniflux had cleaned them out. The app keeps its own copy of each blog's last few post titles, and blogs silent for a year are suggested for Quiet.
- **Frequency is not noise:** one daily blog had nearly every post opened, another almost none. Level suggestions use the share of posts opened, never posting frequency.
- **Recurring series:** several blogs repeat a fixed title start (weekly link posts, podcast transcripts, daily digests). Suggested rules key on a shared title prefix within one blog.
- **Two footnote markups:** Jekyll style (`#fn:1`, `fnref:1`) and Substack style (`#footnote-1`, `footnote-anchor-1`). The reader supports both from M3.
- **Short is not truncated:** some feeds send only a subtitle or summary, some are paywalled, and some authors write genuinely short posts. Truncation is judged per feed by comparing with the fetched page; paywalled feeds are marked, not "fixed".
- **Long posts:** median lengths of 4,000 to 8,000 words on several blogs. Reading position and performance on long posts are tested from M1.

## Architecture and data model

With Miniflux, the server fetches and the app curates on the device:

```
Miniflux server --fetch--> FeedSource (Miniflux REST API) --sync--> Sync worker (background; pushes read status back)
                                                                         |
SQLDelight database on the device:  [App state: levels, rules, dislikes, positions]   [Entry cache: feeds, entries, read status]
                                          \                                        /
                                           +------> Curation engine <-------------+
                                                    (applies levels and rules, proposes rules from dislikes)
                                                              |
Screens (Compose; Reader in a WebView):  Home · Blog page · Reader · Levels · Digest
```

Every screen reads from the device’s database, so nothing waits on the network. The drawing shows the Miniflux path. On its own, Rex’s fetcher takes the server’s place: it asks each blog whether anything changed, stores new posts, and read and starred stay on the device. The curation engine is the only new logic; everything above it is a conventional feed client.

| Table | Key fields | Owned by |
| --- | --- | --- |
| Feed | source id, title, site URL, feed URL, last published, icon | The source (Miniflux, or Rex on its own) |
| FeedLevel | feed, level, set by hand, Front order | App |
| LocalFeed | feed address, ETag and Last-Modified, failures, next try, unsubscribed at, icon the feed names, when to look for an icon again | App, on its own only |
| Icon | where it came from, the picture; empty when it can’t be used | The source |
| Entry | source id, feed, title, URL, published, word count, content, read and starred | The source |
| EntryTag | entry, tag | The source |
| EntrySearch | title and plain text of each post (FTS4) | App |
| Position | entry, scroll fraction, updated | App |
| ReadEvent | entry, opened, furthest point read, time spent | App |
| LevelSuggestion | feed, from, to, created, accepted, dismissed or undone | App |
| LevelChange | feed, from, to, time, automatic or by hand | App |
| Rule | feed or global, kind (title phrase, under or over N words, tag), value, came from a suggestion | App |
| EntryHidden | entry, the rule that hides it | App |
| Dislike | entry, time | App |
| RuleSuggestion | feed, kind, value, waiting, accepted or declined | App |

## Milestones and build plan

Agents write the code; the owner judges each milestone on his own phone before the next one starts. Each milestone is one bounded task, with this document as the spec and the gate as its acceptance test.

The order changed as the app met real use. Backup of Rex’s own settings, planned for M6, came early with the settings screen, and the standalone mode replaced the FreshRSS backend once it was clear that requiring a server stopped most readers. The settings screen, the in-app manual and first-run setup, planned for M5, shipped with M3.1 and M4.

| Milestone | What shipped | Release |
| --- | --- | --- |
| M7 Listening | Posts read aloud with the phone’s own voices on Android and iPhone, offline: sentences voiced by script (Hindi and Urdu included), a pause between sentences, speed 0.75× to 2×; screen off, lock screen, headphones and Android Auto; the spoken sentence highlighted by the web view’s own find; Listen in the reader’s bar and Listen next in the post menu, behind a switch that’s off by default; the queue, and the blog’s next unread post after it; the reader opening where listening stopped | 0.6.0 |
| M6 iPhone build | An unsigned .ipa sideloaded with SideStore; the HTML and feed code in common code on Ksoup, with web addresses read as RFC 3986 and browsers read them; Keychain, native SQLite and Darwin networking; the reader on WKWebView with page scripts off; background refresh with BGAppRefreshTask; full articles on iPhone only through Miniflux; the release APK made reproducible | 0.4.2; background refresh in 0.5.0 |
| M5 Filters and search | Three rule kinds per blog or global, a Filtered section with reasons, Hide posts like this, Settings → Filters, thumbs-down with suggested rules, tags kept from Miniflux and feeds, search of blogs and of post text (FTS4) with Miniflux’s server search, the Everything view, rules in the settings file | 0.4 |
| M4 Standalone | On-device fetching of RSS, Atom and JSON Feed; first-run choice between Miniflux and the phone; OPML import and export; adding a blog by its address; unsubscribe with undo; moving between modes with levels kept | 0.3 |
| M3.1 Settings | Start level for new blogs; Digest weekly, fortnightly or monthly; the settings file (export and import, never the API key); in-app manual; Sponsors link | 0.3 |
| M3 Rendering | Footnote sheets, embed cards, a native image viewer, tables, expandable boxes, in-page links, render budget; maths left out | 0.2 |
| M2 Levels | The four levels, the Levels screen, Digest, dimming and ageing out | 0.1 |
| M1 Usable reader | Miniflux sign-in, sync, local database, Home, Blog page, Reader with saved position, read status written back | 0.1 |
| M0 Spec and fixtures | This spec, a Miniflux test server, 443 exported posts checked in CI | — |

Still to come, in order:

1. **M8 Wider release.** Share-to-subscribe from the browser, F-Droid (its metadata is ready; the request goes in mid-June 2027, when Rex has the six months of public development F-Droid’s inclusion policy asks for), and a weekly copy of the settings file to a folder you choose, off until switched on, so a phone used without Miniflux has something to restore from; and, behind a switch of its own, levels, rules and Not for me shared between devices through that folder when the user’s own sync tool (OneDrive, Syncthing, iCloud Drive) keeps it in step, each device merging the file into its own database and the later change winning. Miniflux keeps none of these, and nothing about settings is sent to it. Unsubscribing works with Miniflux too, the server told only once Undo has run out. All four parts that are code (sharing a page, the weekly copy, sharing levels and rules, unsubscribing with Miniflux) are built and shipped by 0.7.0; the brief is docs/tasks/M8.md. The Play Store is set aside: a new personal account must first run a 14-day closed test with at least 12 testers, for nothing F-Droid and Obtainium don’t already give. *Gate:* Rex is installable from F-Droid.
2. **M9 Desktop reader.** Posts open inside Rex on Windows and Linux, drawn natively in Compose from the same rewritten HTML the phone shows, parsed into blocks: no web engine, so the installers stay small and Rex’s own sheets work over the post. Three parts: blocks and text; pictures, tables and the rest; reading position, Next post and Full article. All three are built and shipped in 0.7.0; the brief is docs/tasks/M9.md. *Gate:* on the owner’s Windows PC, posts read as well as on the phone.

For agent work, each milestone starts from a short task file: goal, screens touched, data model changes, gate, and what is out of scope. Unit tests cover the curation logic; screenshot tests cover Home and the reader.

## Risks and open questions

| Risk | Mitigation |
| --- | --- |
| Too few people run Miniflux | The standalone mode (M4) needs no server |
| Readers who rely on counts feel lost (reported of Current) | The Everything view and an optional per-level count, off by default |
| Users abandon a reader that sends them to the browser (Fraidycat's problem) | Full in-app reading plus original-page fetch |
| WebView rendering is slow or heavy on long posts | A template loaded once, JavaScript off, render budget checked in M3 (about 300 ms on reopening a post) |
| Fetching on the phone drains the battery | Conditional requests, backoff for failing blogs, six fetches at once, an hourly WorkManager fetch that waits for Wi-Fi unless mobile data is allowed; an overnight battery check is still open |
| Agent-written code becomes hard to maintain | Small milestones, task files, tests at each gate, human review of every merge |
| Rex’s own state lives on one device | The settings file carries it between devices and modes; a weekly copy of it, if switched on, is there to restore from |

- [x] Check that no app on Play, F-Droid or GitHub already uses the name Rex RSS
- [x] Donation link: GitHub Sponsors, shown on the About screen; Rex stays free everywhere, with every feature
- [x] Digest period: one global setting, weekly, fortnightly or monthly
- [x] Search with Miniflux: Rex also asks the server, so older posts are found

## Sources

- [Feed readers have colossal screaming design issues](https://dynomight.net/feed-readers/), dynomight, December 2026
- [Fraidycat](https://fraidyc.at/) and its [Firefox listing](https://addons.mozilla.org/en-US/firefox/addon/fraidycat/)
- [Current Reader](https://apps.apple.com/us/app/current-reader/id6758530974); [TechCrunch on Current](https://www.techcrunch.com/2026/02/19/current-is-a-new-rss-reader-thats-more-like-a-river-than-an-inbox/); [Alan Jacobs on its prompts](https://social.ayjay.org/2026/03/01/terry-godier-on-his-new.html)
- [Reeder](https://apps.apple.com/us/app/reeder/id6475002485)
- [NewsBlur intelligence training](https://newsblur.com/features/intelligence-training); [natural-language classifiers](https://blog.newsblur.com/2026/04/02/natural-language-text-and-image-classifiers/)
- [Miniflux filter rules](https://miniflux.app/docs/rules.html); [Miniflux third-party apps](https://miniflux.app/docs/apps.html)
- [Castro 2 announcement](https://castro.fm/blog/castro-2-is-now-available)
