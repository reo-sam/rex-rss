# Rex manual

Rex is a calm reader for the blogs you follow, through your Miniflux server or on its own. This manual explains every screen and option, and why each works the way it does. The same text is in the app under Settings → Help.

## The ideas behind Rex

Most feed readers treat your subscriptions as an inbox: a pile of unread items with a number that grows while you sleep. Rex treats them as a shelf of blogs you like, where you look to see who has written something new. Five ideas follow from that.

- **No unread counts.** There is no number anywhere: not on Home, not on the app's icon, not in notifications. A count turns reading into clearing a backlog. You see how recent things are instead.
- **Blogs, not posts.** Home lists blogs, each showing its latest posts. A blog that posts ten times a day still takes one card, so frequency can't crowd out the writer who posts twice a year.
- **Levels instead of folders.** Each blog has a level that decides how prominently it appears: pinned at the top, in the list, in a digest that comes out weekly or monthly, or kept quietly on its own page. Subscribing costs nothing, because a new blog can always go somewhere quiet.
- **Nothing is hidden without a reason you can see.** Rex never silently drops a post. When Rex suggests a change, you see the suggestion and decide.
- **Rex works with your Miniflux, or without a server.** With Miniflux, your server fetches the feeds day and night and Rex shows them; read and starred status stay in step with Miniflux's own web pages. Without one, Rex fetches every blog itself.

## Getting started

The first screen offers two ways to use Rex:

- **Use my Miniflux:** your Miniflux server fetches the blogs, and Rex syncs with it. See below.
- **Start on this phone:** no server. Rex fetches every blog itself. See "On this phone, without Miniflux" below.

**Privacy:** with Miniflux, only your server fetches the blogs. On this phone, the phone fetches every blog itself, so each blog's server sees your phone's internet address, as it would if you visited the blog.

### With Miniflux

On "Use my Miniflux", enter your server's address and an API key. Create the key in Miniflux under Settings → API Keys, and name it "Rex" so you can revoke it on its own later. Rex checks the key before saving it.

The key is stored encrypted on the phone. If your server's address starts with http:// rather than https:// and isn't on your home network or Tailscale, Rex warns you that the connection isn't encrypted.

The first sync copies your blogs and posts to the phone. After that Rex syncs in the background about once an hour, when you open it, and when you pull down on Home.

You can subscribe to a blog from Rex: use Settings → Add a blog or, on Android, share a page of it to Rex. See "Adding a blog" below.

## Adding a blog

### Sharing a page to Rex

On Android, the quickest way to subscribe is from your browser: open the blog, or any post on it, use the browser's **Share**, and choose **Rex**. Rex opens Add a blog with the page's address filled in and looks for the blog's feed at once; tap **Subscribe**. It works from a blog's home page, a post's page or a feed's address. If Rex was open, Back returns to what you were looking at.

- **A blog you follow already:** Rex says "You follow this blog", with a button to its page, and subscribes to nothing. If the site has several feeds and you want another of them, tap "Look for other feeds here".
- **More than one address in what you shared:** Rex takes the first.
- **No web address in it:** Rex says so and goes to Home.
- **Rex isn't set up yet:** it keeps the address, and looks it up once you've chosen where your blogs come from.

Sharing a page fetches only that page and the feeds it points to; with Miniflux, your server fetches them.

### Typing an address

**Add a blog** in Settings takes a blog's address or its feed's address. Rex shows the feeds it finds there; if a site has several, pick one. The new blog starts on the level you chose for new blogs. If you type a bare domain, such as oneusefulthing.org, and it doesn't answer, Rex also tries its www. form.

- **With Miniflux,** your server looks for the feed and subscribes to it, in its first category unless you pick another. Rex then syncs, so the blog is there straight away. If the server can't open the page or refuses the feed, Rex shows what it said. To remove one, see "Unsubscribing" below.
- **On this phone,** Rex looks for the feeds the page points to, then in the usual places (/feed, /rss, /atom.xml, /index.xml, /feed.xml), and shows each feed's title and newest post.

## Unsubscribing

**Unsubscribe** is on each blog's page. The blog goes from Rex at once, and Undo brings it back for a few seconds, as it was.

- **On this phone,** the blog's posts and level are deleted from the phone when Undo has run out.
- **With Miniflux,** Rex tells your server only when Undo has run out. The server then deletes the blog and all its posts, read or unread, saved (starred) ones too, and that can't be taken back. So if the blog has saved posts, Rex first says how many would go and asks. Rex deletes its own copy last, once the server has deleted the blog. If you subscribe to the blog again later, only the posts its feed still lists come back, unread and without their stars.

With Miniflux, a few things can come between:

- **You close Rex while Undo is showing.** Your server hasn't been told anything. The blog stays out of sight, and Rex offers Undo again when you next open it.
- **You're offline, or your server is in trouble.** The blog and its posts stay out of sight, in Search and Everything too, and Rex asks the server again at every sync until it's done. To keep the blog after all, add it again before that.
- **Your server refuses,** because the API key was revoked, say. The blog is back in Rex, with its level and posts, and a message says why. Rex doesn't ask again by itself.
- **You remove the blog on Miniflux's own pages instead.** It leaves Home and Levels with the next sync, but Search and Everything still find the posts Rex had kept.

## On this phone, without Miniflux

"Start on this phone" first asks which level blogs you add should start on (you can change it later in Settings, and move any blog), then offers three ways to begin: import an OPML file, import a Rex settings file, or add a blog.

- **Add a blog** (also in Settings): type a blog's address or its feed's address. See "Adding a blog" above. On Android you can also share a page of the blog to Rex from your browser.
- **Import OPML** (also in Settings): an OPML file is the subscription list most feed readers export; in Miniflux it is under Feeds → Export. Rex adds every feed in it, including those inside folders (folders themselves aren't kept), skips blogs you already have, and says how many it added and skipped. Their posts arrive as they're fetched.
- **Import Rex settings** (on the first screen, and in Settings → Move or back up): a settings file saved from Rex, on this device or another, with or without Miniflux. Rex subscribes to the blogs it lists and gives them their levels and choices. On the first screen, the file's own choice of where new blogs start is kept.
- **Unsubscribe** is on each blog's page. See "Unsubscribing" above.

### Fetching

Rex fetches each blog about once an hour in the background, when you open it after 15 minutes away, and when you pull down on Home. It asks each site only whether anything changed since last time, so most fetches are tiny, and it fetches at most six blogs at once. Each blog keeps its newest 200 posts, plus any you starred or opened.

- **Fetch on mobile data** (Settings → Sync, on by default): turn it off to fetch only on Wi-Fi.
- **When a blog can't be fetched**, its page says why and since when, such as "Couldn't fetch since 3 Mar: the site answered 404". Rex then tries it less often (after an hour, then six hours, then once a day) and goes back to hourly once it works. A blog that has moved for good is followed to its new address.
- **Offline**, nothing is marked as failing; Rex tries again when the phone is back online.

Rex takes a blog's icon from the blog's own site, right after you add it, and once for blogs you already had or imported, a few at a time after a fetch. It looks at the page you added the blog from, the icon the feed names, the site's front page and /favicon.ico, in that order. If the site has none, Rex asks again after 30 days; if the site couldn't be reached, after a day. Icons follow the mobile data setting too, and a missing one never holds up a blog or its posts.

Read and starred stay on the phone. Full article goes straight to the post's page (see "Full article and paywalls").

## Home

Home lists your blogs, most recently updated first. Under each blog are its latest two posts, with their ages (3h for three hours, 4d for four days, 2w for two weeks). You can show three posts per blog instead, in Settings.

- Tap a post's title to read it. Tap a blog's name to open its page.
- Before a blog's name is its own icon, the one a browser shows on its tab. A blog without one has a small tile with the first letter of its name. So has a blog whose icon isn't its own: when blogs on different sites use the same picture, as newsletters on one platform often do, Rex shows it on none of them, because it wouldn't tell them apart. If you follow only one blog from such a platform, Rex can't know that the picture is the platform's, and shows it until you follow a second. A dark icon that would vanish on a dark theme is drawn lighter, and a light one on a light theme darker. Icons are kept on the device and need no connection after the first time.
- Posts you've opened are dimmed but stay where they are, so Home doesn't jump about as you read. Dimmed always means opened, here and on every other list; how old a post is, its age says.
- Going back from a post or a blog's page finds Home where you left it. So it is with every list: the Digest, a blog's page, Levels, Search and Everything. A screen you open anew starts at its top.
- Long posts show how long they take to read, before their age: "14 min · 3d". Only posts of 10 minutes or more show it, worked out at 238 words a minute (the average adult reading speed for non-fiction) from the post's whole text. A post whose feed sends only a summary shows no reading time, because the summary's length says nothing about the article's; once you load its full article, the full article's length counts and the time appears. The same reading times show on a blog's page, in the Digest, and in Search and Everything.
- **Front** blogs are pinned above everything else, in the order you set. A Front blog's card shows two or three posts, as set in Settings, like every other card. Posts from the last 30 days that you haven't opened take those places before newer posts you've read, so an unopened post stays on the card until you open it or newer unopened ones fill it. The card is always newest first. So a Front card and a Shelf card can show different posts from the same history: if you've read a blog's two newest posts but not the third, its two-post Front card shows the newest and the unopened third, while on Shelf it would show the two newest. This is on purpose: it's what keeps a Front blog from losing a post you haven't seen.
- **Older**, at the foot of Home, collects Shelf blogs that haven't posted for 30 days, one line each. Tap it to open or close it. When such a blog posts again, it returns to the list by itself.
- The magnifier in the top bar opens Search, and the menu beside Settings has **Everything**: every post Rex keeps, newest first, from every blog whatever its level.
- Digest and Quiet blogs don't appear on Home. If every blog you have is on Digest or Quiet, Home says "All is quiet here" and points you to Levels.

Rex keeps its own copy of each blog's recent post titles. Miniflux deletes old posts after a while, and without that copy a quiet blog would show an empty card.

## Levels

Every blog has one of four levels. New blogs start on Shelf, unless you choose another level in Settings.

- **Front:** pinned at the top of Home, in your chosen order, with posts you haven't opened kept on the card. For the few blogs you never want to miss.
- **Shelf:** in Home's list, ordered by when each blog last posted. The default.
- **Digest:** off Home. Its posts are collected into issues on the Digest tab, weekly unless you choose otherwise. For blogs you like but don't need to see daily, or that post a lot.
- **Quiet:** off Home and out of the Digest. Its posts are only on the blog's own page. For blogs you keep for reference, or that have stopped posting.

Open the Levels screen from Home's top bar. It shows the four levels as bands with their blogs.

- Long-press a blog and drag it to another band. Within Front, drag to set the order.
- Or tap a blog and choose its level from the menu.
- Tap a blog's name to open its page. This is the way back to a Quiet blog.
- Beside each blog, before its level, is how long ago it last posted, as on Home: "2w · Quiet", or "no posts · Quiet" for a blog with none yet. A Quiet blog announces nothing when it posts; this is where you can see that it has, when you choose to look, and it helps when deciding where to move a blog. The ages are worked out when you open the screen.

You can also change a blog's level from its own page.

### Suggestions

Rex may suggest moving a blog, as a sentence on the Levels screen with Accept and Dismiss. Nothing moves until you accept.

- **Shelf to Digest**, when you've opened fewer than one in five of a blog's posts.
- **Digest to Shelf**, when you've opened more than three in five.
- **Quiet**, for a blog that hasn't posted in a year.

How often a blog posts never counts towards a suggestion. People read every post of some daily blogs and almost none of others.

Rules that keep suggestions honest:

- Only posts you opened in Rex count. Miniflux's read status includes everything cleared with "mark all as read", so it says nothing about what you actually read.
- Only posts published since you started using Rex count, and only once they're a week old, so yesterday's post isn't held against a blog.
- A blog needs at least 10 such posts, and Rex must have been in use for 30 days, before it suggests Shelf or Digest. The Quiet suggestion needs no history, so it can appear from the first day.
- A blog whose level you set yourself is never suggested a move.
- At most one suggestion per blog per month. A dismissed suggestion isn't repeated for 90 days.
- Accepted moves are listed at the foot of the Levels screen for 30 days, with Undo. Undoing silences that suggestion for 90 days.

## Digest

The Digest tab, beside Home, holds an issue of posts from your Digest blogs, grouped by blog, each with its icon or letter as on Home. Issues come out weekly unless you choose every two weeks or monthly in Settings. A week runs from Monday to Sunday in your phone's time zone, two-week issues start every other Monday, and monthly ones on the 1st. The current issue fills in as posts arrive; the 12 issues before it are listed below. There is no notification and no count. In the reader, Next walks through the issue in order.

## A blog's page

A blog's page lists all its posts, newest first, with read posts dimmed. At the top:

- **Level:** the blog's level, which you can change here.
- **Always load full article:** for blogs whose feed sends only a summary. Each post then opens as the full article (see below).
- **Filters:** this blog's rules, and a way to add one (see Filters below).

Posts that a rule hides are at the foot of the list, under **Filtered**, with the rule that hid each one. Tap Filtered to open it.

## Filters

A rule hides posts you never want to see, such as a blog's open threads or its paywall teasers. A hidden post leaves Home, Front cards, the Digest and Next. It isn't deleted from the phone or from your server, and it isn't marked read. You can still find it under **Filtered** at the foot of its blog's page, in Search and in Everything, with a chip naming the rule that hides it.

Rules stay in Rex. They aren't sent to Miniflux, whose own pages keep showing every post. The settings file carries your rules to another device.

A rule applies to one blog, or to every blog.

### The three kinds of rule

**Title contains** a word or phrase.

- It matches whole words, in order and next to each other. "Open Thread" hides "Open Thread 412" and "Weekly: open-thread", but not "Opening threads", "Thread, open" or "Open the thread".
- Case and punctuation don't matter. Apostrophes are dropped, so "dont" and "don't" are the same.
- Accents don't matter, as in search: "cafe" hides "Café". The vowel signs of Hindi, Urdu and other scripts count as part of their word.
- Only the title is checked, never the text.
- There are no wildcards or patterns: "thread" doesn't hide "threads".

**Length:** under or over a number of words.

- "Under 150" hides posts of 149 words or fewer, and "over 3,000" hides posts of 3,001 or more. A post of exactly that length stays.
- Rex counts the words of what the feed sends, not of the full article, even when the blog is set to always load the full article. On a blog that sends only summaries, "under 150 words" can hide every post.
- The post menu's "Length: about N words" counts a loaded full article when it is longer than the feed's text, as reading times do. The length choices under it still come from what the feed sends, because that is what the rule counts.

**Tagged** with one of the blog's categories or tags.

- It works only where the feed, or Miniflux, supplies tags.
- It matches the whole tag, ignoring case and extra spaces: "podcast" doesn't hide "podcasts".

**More than one rule.** Each rule has one condition, and a post is hidden when any rule matches it. You can't require two conditions together, such as "tagged podcast and under 150 words", and you can't make a rule that keeps posts or makes an exception. When several rules match a post, its chip names the oldest; deleting that rule leaves the post hidden by the next.

### Making a rule

Long-press a post on Home or a blog's page (on a computer, right-click it) and choose **Hide posts like this…**. Tap words in the title to choose a phrase; the words must be next to each other, so tapping one away from your choice starts a new phrase. Or choose the post's length, rounded to a number such as 150 or 3,000, or one of its tags.

You can also add a rule from the **Filters** row on a blog's page, or one for every blog from Settings → Filters.

Before you save, Rex says how many stored posts the rule would hide. New posts are checked as they arrive.

### Changing or deleting a rule

Settings → Filters lists every rule, grouped by blog, with how many posts each hides; a blog's Filters row shows only its own. Tap a rule, or the chip on a hidden post, to change or delete it. Posts come back as soon as a rule stops matching them.

### Not for me

At the end of every post, beside the link to the blog's page, is **Not for me**, a thumbs-down. It hides nothing by itself. When you've given a thumbs-down to three posts from one blog that share a phrase in their titles, a tag, or being very short or very long, Rex offers a rule once, at the end of the post and on the blog's page: "You've disliked 3 posts titled Open Thread from Alice's blog. Hide these?" **Hide** adds the rule; **No** means Rex never offers that rule for that blog again. Rex doesn't offer a rule that would hide a post you read to the end lately, or most of a blog's recent posts.

Tap the thumbs-down again to take it back. Thumbs-downs stay in Rex; they aren't sent to Miniflux.

## Search

Tap the magnifier on Home or the Digest. Results come as you type, in up to three groups.

**Blogs:** your subscriptions whose name or web address matches what you typed. Names that start with it come first, then names with a word that starts with it, then addresses, then names that contain it anywhere, then near misses with your letters in the right order ("slwsn" finds Slow Sunday). Tap one to open its page.

**Posts:** every post stored on this device, searched by title and text, and by the full article's text when a post has been opened as the full article.

- Every word you type must appear somewhere in the post, in any order.
- Case and accents don't matter: "cafe" finds "Café".
- The last word matches as you type it, so "photo" finds "photography". Earlier words, and a last word followed by a space, must match whole: "photo " doesn't find "photography".
- Posts with all your words in the title come first, then the rest, newest first in each group.
- Each result shows a line of text around the first match.
- Posts a rule hides are included, with the chip of that rule.

Anything that isn't a letter or a digit counts as a space, so search has no operators of its own:

- Quotes don't make a phrase: "open thread" finds posts with both words anywhere.
- A minus sign doesn't leave a word out: "-podcast" searches for "podcast".
- OR, AND and NOT are ordinary words, and there's no wildcard.
- "don't" is searched as two words, "don" and "t".

**More from your server** (Miniflux only): when you pause typing for about half a second, Rex also sends your search to Miniflux, which keeps posts this device no longer has. You see up to 50 posts, newest first, from blogs you follow that aren't already on the device. Tap one to keep it on the device and open it; from then on, the device's own search finds it too.

Miniflux reads your search by its own rules, so its operators work in this group only: "quotes" for a phrase, a minus sign to leave a word out, and "or" between alternatives. Accents and word endings are handled as your server is set up. If the server can't be reached, Rex says so and still shows the posts on the device.

**On this device only** (Start on this phone, or Start on this computer), search covers the posts Rex keeps: each blog's newest 200, plus any you starred or opened. Older posts aren't anywhere Rex can search.

Back from a post returns to the search as you left it. Just after an update, Rex adds the posts it already had to the search index in the background, and Search says some older posts may be missing until it's done.

**Everything**, in Home's menu, lists every stored post, newest first, hidden ones included, loading more as you scroll. Next in the reader follows the same list.

## Reading

The reader opens where you left off. Rex saves your place every few seconds and when you leave a post, separately for the feed's version and the full article.

The top bar has the blog's name, which opens its page, and **Aa** for text and theme. The bar at the bottom hides as you scroll down and comes back when you scroll up or reach the end. Long-press any icon to see its name.

- **Read:** a filled circle when read, empty when unread. Opening a post marks it read; tap to mark it unread again.
- **Star:** marks the post to keep. With Miniflux it is starred there too; on this phone the star stays on the phone, and starred posts are never deleted.
- **Next:** opens the next post in the list you came from: the next title down Home, the next older post on a blog's page, the next post in a Digest issue, or the next older post in Everything.
- **Full article:** switches between what the feed sent and the full article from the blog's site.
- **Share:** Android's share sheet, which also opens the post in your browser. On Windows and Linux it copies the post's link.

At the end of each post are **Not for me**, a thumbs-down that can lead to a rule (see Filters), and a link to the blog's page.

Tapping the post's title at the top of the text also opens it in your browser. Links in posts open in your browser. Rex runs no scripts from posts, for your safety.

### Footnotes and links within a post

Tapping a footnote number opens the note in a sheet over the post, in the same theme and font. Swipe it down, press Back or tap above it to close it; the post stays where it was. Links in a note work as they do in the post. The notes are still at the foot of the post too, for reading straight through, and the arrow beside each one takes you back up to its number, with the Back chip. A few feeds leave the notes out of their copy of a post; there the number does nothing, and the full article button may bring the notes in.

Other links to a place in the same post, such as a list of contents, take you there and show a **Back** chip at the top for a few seconds. Tapping it returns you to where you were.

### Videos, audio and other embeds

Rex runs no scripts from posts, so embedded players can't start inside the reader. Each one becomes a card instead: a YouTube video shows its picture with a play mark and opens in the YouTube app or your browser, at the same start time; Vimeo and SoundCloud cards open those sites or apps; anything else says where it comes from and opens in your browser. Audio and video files that a post includes directly play in the reader with their own controls, and never start by themselves.

### Looking at images

Tap an image to see it full screen. Pinch to zoom in and drag to look around, or double-tap to zoom in and out; tap once or press Back to close it. Charts and drawings with transparent backgrounds are shown on a white card, as on the blog, so they stay readable in dark themes. If an image can't be loaded, the viewer says so and offers to open it in your browser. Rex shows the largest version the post offers. An image that links to a larger picture opens that picture; an image that links to a page opens the page in your browser, as other links do.

### Tables, code and expandable boxes

A table wider than the screen keeps its columns and its text size; swipe it sideways to see the rest, while the post stays where it is. Code blocks scroll sideways the same way, inside their own box. Boxes that a post marks as expandable show a small arrow; tap the heading to open or close one.

### Full article and paywalls

Some feeds send only a summary. The full article button asks your Miniflux server to fetch the page; on this phone, without Miniflux, Rex fetches it itself straight away. If the site refuses the server, as Bloomberg does, Rex fetches the page from your phone instead and shows whatever the site gives any visitor. When that is clearly not the whole article, the text ends with "Continues on the site", which opens it in your browser. No reader can get past a paywall; Rex shows you as much as the site does and tells you when there's more.

On iPhone, Rex can't pick the article out of a page itself. With Miniflux, the full article button works as above, through your server, unless the site refuses the server too. Without Miniflux, it says it couldn't load the full article; open the post on its site in Safari instead.

## Text and theme

**Aa** opens a short panel at the foot of the screen. The post above stays in view and changes as you tap, so you can judge each choice as you make it. Done, Back or Aa closes it. Your choices apply to every post and are kept when Rex restarts.

- **Theme:** Follow system (light or dark with your phone), Light, Dark, Black (pure black, for OLED screens at night), Sepia, Gruvbox Light and Gruvbox Dark. The theme colours every screen and the status bar too. You can also set it in Settings.
- **Font:** Literata, designed for long reading on screens (the default); Source Sans; Atkinson, short for Atkinson Hyperlegible Next, drawn so that letters like I, l and 1 can't be confused, for low vision or tired eyes; Serif and Sans, your phone's own fonts.
- **Text size:** five steps.
- **Line spacing:** Tight, Normal or Loose.

Rex bundles its fonts so they look the same on every phone. They cover English and other languages in Latin script; Literata and Source Sans also cover Greek. Other scripts, and maths symbols, use your phone's fonts automatically. Code in posts is always shown in Source Code Pro.

## Settings

- **Mode:** Miniflux, with your server's address, signed-in user and Change server or key; or On this phone.
- **Blogs:** Add a blog and, on this phone, Import OPML.
- **Posts per blog on Home:** two or three.
- **New blogs start on:** the level a blog you subscribe to from now on starts on: Front, Shelf (the default), Digest or Quiet. Choose Quiet to have new subscriptions wait on their own pages, like bookmarks, until you move them. Rex can still suggest moving them later.
- **Digest comes out:** weekly (the default), every two weeks, or monthly.
- **Filters:** every rule, for one blog or all of them. See Filters above.
- **Theme:** as in the Aa panel.
- **Listening** (Android and iPhone): how Rex reads posts aloud. See Listening below.
- **Sync:** when Rex last synced, and Sync now. On this phone, also Fetch on mobile data.
- **Move or back up:** export your settings to a file, or import one, and export your subscriptions as OPML; Keep a weekly copy saves the file by itself, and through its folder your devices can share levels and rules. See below.
- **Crash reports:** see below.
- **Help:** this manual.
- **About Rex and its fonts:** the version you have, the licences of the fonts and code Rex includes, and a link to sponsor Rex on GitHub.
- **Sign out** (Miniflux) or **Start over** (on this phone): Rex says what it will delete from the device and offers to export your settings first, then deletes it and goes back to the first screen. Signing out forgets the server and key and deletes Rex's copy of your posts, icons, levels and reading positions; nothing changes on the server. Starting over also deletes the blogs you subscribe to and their icons.

## Listening

Rex can read a post aloud with your phone's own text-to-speech voices, the ones in Android's text-to-speech settings (Google's, Samsung's, RHVoice or another engine you installed), or on an iPhone with iOS's own (see Listening on iPhone below). Nothing is sent anywhere: the voices work without the network, and Rex offers only voices that do.

The Listen button is off until you turn on Settings → Listening → **Listen button**; with it off, the reader's bar keeps its five buttons and nothing changes for anyone who doesn't listen. With it on:

- **Listen** (headphones) sits in the reader's bar between Full article and Share. It starts at the first paragraph whose top is on screen, or at the start when you're at the top of the post, and becomes pause, and play again when paused, while that post plays. Paused and left where it stopped, play carries on from that sentence; paused and then scrolled to another part of the post, play starts at the paragraph on screen instead. Rex can only estimate which paragraph is on screen: for security it runs no JavaScript in the reader, so it can't ask the page, and works it out from how far down the page you are, counting pictures and headings. It can start a paragraph or two away from the one you expect; the highlight shows where it began, and the reader follows it from there.
- While the post plays and its reader is open, the sentence being read is highlighted and the page follows it, as "find in page" does. If a sentence appears twice in the post, both copies light up; a sentence that can't be found isn't highlighted.
- **Listen next**, in the post menu (a long press on a post on Home, a blog's page, Digest or search), queues the post to play after the one playing. With nothing playing, it starts the post. Queued posts play on in order, each from where its listening last stopped, and the queue is kept when Rex closes. With nothing queued, the next post of the same blog that you haven't read plays on, going back as Next on the blog's page does (older posts); posts you've read or heard are passed over, and when none is left, listening stops.
- A long press on the Listen button, or on the now-playing bar, shows the queue: remove a post with ×, or drag it by its handle to another place (screen readers offer Move up and Move down).

Rex remembers the last sentence played of each post. Opening a post you listened to more recently than you scrolled it opens at that sentence, highlighted until you touch the page, and Listen carries on from there; scroll first, and Listen starts from the screen. A post played to its end starts again at the top.

While something plays, a slim bar at the foot of Home, Digest, a blog's page and Search shows its title with play and pause; tap it to open the post. The bar and playback from the lock screen, headphones and the car work whether the Listen button is on or off. Settings → Listening also has **Play a sample**, which reads a few sentences with your choices.

Rex reads the post one sentence at a time, as a podcast app plays episodes. It goes on with the screen off and shows on the lock screen and in the notification, where play and pause, back and forward a sentence, and back and forward a paragraph work. Back within the first two seconds of a sentence goes to the sentence before; later, it starts the sentence again. Headphone buttons play, pause and skip; unplugging headphones or disconnecting Bluetooth pauses, and so does a call. Starting to listen to a post marks it read, as opening it does.

Each sentence is read by the voice for its script: lines in Hindi (Devanagari) by a Hindi voice and lines in Urdu by an Urdu voice, when one is installed; everything else by the voice you chose. If a post has lines in a language your phone has no voice for, the reader says so once, with a button to the phone's voice settings, and those lines are read by your default voice. A few engines can't save speech to a file; Rex then speaks live, which works the same except that pausing starts the sentence again when you resume.

Settings → Listening:

- **Voice:** the phone's default voice, or any installed voice that works without the network. A voice chosen on another device and missing here is kept by name, and the phone's default reads meanwhile.
- **Speed:** 0.75× to 2×, in quarter steps. A speed changed from outside Rex, such as a watch or a car, becomes the new choice.
- **Pause between sentences:** Short, Medium or Long; twice as long between paragraphs. The voices pause at commas by themselves.
- **Read footnotes:** off, footnotes are skipped; on, each is read after the paragraph that cites it, introduced as "Footnote". Footnote numbers are never read.
- **Listen button:** the reader's Listen button and Listen next in the post menu, as above. Off unless turned on.
- **Voice settings** opens Android's text-to-speech settings, where voices are installed.

**Android Auto** lists two things in the car: the Listen next queue and the latest posts from your Front and Shelf blogs, titles only. Choosing one plays it. Android Auto lists only apps installed from the Play Store unless its developer setting for unknown sources is on (in Android Auto's settings, tap the version number repeatedly to unlock its developer settings, then turn on unknown sources there).

Only Rex, the phone's own system (the lock screen, the notification, Bluetooth and headsets) and Android Auto can see or control what Rex is reading; other apps on the phone can't connect to it.

Rex keeps the speech for the next few sentences in its cache, deletes each sentence once it has played, and deletes the rest when listening stops; the cache never holds more than 50 MB.

### Listening on iPhone

Everything above works the same on an iPhone, the Listen button, the highlight, Listen next, the now-playing bar and the settings, except:

- **Voices** are iOS's own, which work without the network. More, and better ones (marked Enhanced or Premium), can be downloaded in the iPhone's Settings → Accessibility → Spoken Content (Read & Speak on newer versions) → Voices. iOS doesn't let Rex open that screen, so Rex says where it is instead of showing a Voice settings button. The voices Siri itself speaks with aren't offered to other apps. If iOS has no Urdu voice, Urdu lines are read by your default voice, and the reader says so once.
- **The lock screen,** Control Center and headphones have play and pause, and back and forward a sentence; back and forward a paragraph is only on Android. Listening goes on with the screen locked or another app in front, plays even when the ring switch is on silent, pauses for a call or an alarm and goes on after it, and pauses when headphones are unplugged. Swiping Rex away in the app switcher stops it; its place is kept.
- **The highlight:** if a sentence appears twice in the post, only one copy lights up, normally the one being read. Tapping the page takes the highlight off until the next sentence, and while you have text selected to copy, no sentence is highlighted. When listening stops, the last sentence can stay very slightly paler until you tap the page.
- There is no CarPlay list; in a car, the iPhone's usual play controls work.

## Moving to another device, and backups

Miniflux keeps your subscriptions, posts, and read and starred status, so every device you sign in on has those already. What Miniflux doesn't keep is what you set in Rex. The file also lists the blogs you subscribe to (each feed's address and title), in either mode, so one file can set Rex up again with Miniflux or on a phone alone. Settings → Move or back up saves that to a file:

- each blog's level, whether you set it by hand, and the order of Front
- each blog's "Always load full article"
- theme, font, text size, line spacing and posts per blog, the level new blogs start on, and how often the Digest comes out
- Listening's voice (by name), speed, "Read footnotes" and "Listen button"
- Rex's suggestions you accepted, dismissed or undid, so a dismissed one stays quiet on the new device
- the posts you opened in Rex, and since when Rex has recorded them, so suggestions don't start their 30-day wait again
- your rules, your thumbs-downs, and the rules Rex offered that you answered, so a declined one stays declined

The file never holds your API key: each device signs in with a key of its own, which you can revoke alone if a device is lost. Nothing in the file is sent to Miniflux. Reading positions aren't included; they'd be out of date by the time you import them.

**Export** asks where to save the file, named for the day, such as rex-settings-2026-12-16.json. On Android the choice includes Drive, OneDrive or Dropbox if their apps are installed. Rex has no cloud service of its own; the file is yours to move however you like, and an old one is a backup.

**Import** on the other device: in Settings → Move or back up after signing in and the first sync, or on the first screen with "Start on this phone", then "Import Rex settings". From Settings, Rex reads the file, tells you what it will change, and asks before changing anything:

- Blogs are found by their feed address, so a file still applies if you rebuild your Miniflux server.
- Each blog in the file that is subscribed here takes the file's level and choices. Blogs not in the file keep theirs; blogs in the file that aren't subscribed here are skipped.
- Theme, text settings and posts per blog are replaced, and Listening's choices too when the file has them (files from before Listening leave them as they are).
- Suggestion history and opened posts are added to what's already on the device, never doubled.
- Rules the device lacks are added; rules already there are kept, and none is deleted. A rule for a blog that isn't subscribed here is skipped, unless the import subscribes to it. Thumbs-downs apply to posts the device already has.
- On this phone, without Miniflux, a file that lists blogs this phone lacks offers to subscribe to them, and they then take their levels. This works with a file saved in Miniflux mode too, which is how you move from Miniflux to Rex alone. With Miniflux, only levels and choices apply: import the subscriptions in Miniflux itself.

**Export subscriptions** saves every blog you subscribe to as an OPML file, such as rex-subscriptions-2026-12-17.opml, which any feed reader can import, Miniflux included. It works in both modes.

Import is a copy, not a sync: a level changed on one device afterwards reaches the other only with the next export and import. To keep devices the same all the time, see Sharing levels and rules between devices below.

### A weekly copy

Rex can save that file by itself, so there is always a recent one to restore from. Without Miniflux it matters most: the blogs you subscribe to are then kept nowhere but on this phone. Settings → Move or back up → **Keep a weekly copy**, off until you switch it on, asks for a folder and writes the first copy there at once. After that:

- The copy is `rex-settings.json`, the same file Export writes, and like it never holds your API key. Each week's replaces the last, and the one before it is kept as `rex-settings-previous.json`. If another device of yours keeps its copy in the same folder, the file holds the levels and rules of both, each as last changed.
- On Android, Rex writes it about once a week, when the phone has been lying unused for a while, such as overnight.
- On iPhone there is no folder to choose: the copy is in the Files app, under On My iPhone → Rex. Rex writes it when you open Rex, or when iOS lets it fetch in the background, once the last copy is a week old. Deleting Rex deletes that folder too, so copy the file to iCloud Drive or a computer now and then; Rex doesn't use iCloud itself.
- On Windows and Linux, Rex suggests a Rex folder in your Documents. It writes the copy when it starts, or while it is open, once the last one is a week old.
- Under the switch, Settings says when the last copy was made. If Rex can't write one, because the folder was deleted or the memory card taken out, that line says so and offers to choose the folder again (on iPhone, to try again). Nothing else tells you: Rex sends no notifications.
- Switching it off forgets the folder; the copies already there stay. So does signing out, starting over or changing to another server, which empties Rex.

**Which folder:** a folder on the phone itself is lost with the phone, or when the phone is reset, and one on a computer with its disk. Choose one on a memory card, or one that another app, such as Syncthing, Nextcloud or, on Windows, OneDrive, copies somewhere else, or copy the file elsewhere yourself now and then. Android doesn't let an app use the whole of its storage or the Downloads folder itself, so choose or make a folder inside, such as Rex in Documents. Android itself offers only some apps' folders: OneDrive's and Google Drive's can't be chosen. Two devices may use one folder. The file then has the levels, rules, blogs and theme of both, each as last changed, but the text settings and opened posts only of the one that wrote last; if you want those from each device, give each a folder of its own.

**To restore from it on a new phone,** or on this one after a reset: get `rex-settings.json` onto the phone, install Rex, choose "Start on this phone" and the level for new blogs, then "Import Rex settings", and pick the file. Your blogs, their levels, your rules and the rest are back, and the posts arrive as they're fetched. With Miniflux, sign in and wait for the first sync, then import the file in Settings → Move or back up. Restore first and switch the weekly copy on again afterwards: the levels, rules, blogs and theme in the file would survive a new, empty Rex's copy, but its text settings and opened posts would take the old ones' place. If the newest copy is no good, `rex-settings-previous.json` works the same way.

### Sharing levels and rules between devices

A blog you move to Quiet on your phone can move on your computer too. Under Keep a weekly copy, switch on **Share levels and rules through this folder** on each device, with the same folder. It is off until you do, and a folder used only for backups never changes this device's levels.

Rex moves no file between devices: something of yours has to keep the folder in step, and which is up to you. On Windows, OneDrive does it for any folder inside it. On Android, OneDrive's and Google Drive's own folders can't be chosen, so use an app that keeps a folder on the phone in step, such as Syncthing or one that syncs a folder with OneDrive or Drive. On iPhone, see below.

**What is shared:** each blog's level and its place on Front, "Always load full article", your rules, Not for me, and your answers to Rex's suggestions, so one you declined isn't offered again on another device. So are four choices in Settings: the theme, posts per blog on Home, the level new blogs start on and how often the Digest comes out. A new blog level that arrives from another device moves no blog you follow already. Without Miniflux, the blogs you follow too: a blog added or unsubscribed on one device is added or unsubscribed on the others. A device that uses Miniflux lists its blogs for the others, but follows only what the server has. Unsubscribe from a blog in Rex there, and once the server has deleted it, it goes from your devices without Miniflux too, as it would from one of them; a blog removed on Miniflux's own pages stays on them. Font, text size, line spacing, listening, reading positions and the posts you've opened stay each device's own, and your API key is never in the file.

**The later change wins.** Every change carries its time, by the clock of the device it was made on, so the devices' clocks should be right. A rule you delete, or Not for me taken back, goes from the other devices as well. Rex remembers a removal for 90 days: a device that wasn't opened for longer can bring back what you removed meanwhile.

**The first time,** the levels of both devices are put together the same way: where they differ, the one changed last stays. A blog that nobody moved, on the level where new blogs start, gives way to a level you chose on another device. In the same way a theme, or another of the four choices, that nobody made on this device gives way to one made on another. A choice made before Rex kept these times has none, so it gives way to any made since; if both devices have such a choice and they differ, tap the one you want in Settings once.

**When:** Rex looks at the folder when you open it or come back to it and with every sync, and writes a change there about 30 seconds after you make it, or when you leave Rex. The rest is up to the app that syncs the folder. Under the switch, Settings says when this device last shared, and when it last took changes from another. If Rex can't read a file there, because only half of it has arrived, say, it leaves it alone, says so, and tries again next time.

**Files such as `rex-settings-PC-NAME.json`** in the folder come from the app that syncs it, when two devices wrote at the same moment. Rex reads them too, so nothing is lost, and leaves them where they are; you can delete them. A file you saved there with Export, named for its day, isn't part of sharing.

**On iPhone,** no other device reaches Rex's own folder in the Files app, so switching sharing on asks for a folder. One in iCloud Drive works, and a Windows PC reaches it with Apple's iCloud for Windows. Folders of other apps, OneDrive's among them, often can't be chosen; that is up to those apps. The weekly copy then goes to the folder you chose.

Switching sharing off leaves this device's levels and rules as they are.

## Updates

Rex doesn't check for new versions itself. Each release is on the [Releases page](https://github.com/reo-sam/rex-rss/releases). On Android, [Obtainium](https://apps.obtainium.imranr.dev/redirect.html?r=obtainium://add/https://github.com/reo-sam/rex-rss) can watch that page, tell you when a new version is out and install it; your blogs, levels and settings are kept across updates.

## Crash reports

If Rex crashes, it writes a short report on the phone: the time, Rex's version, Android's version, the phone model, and where in Rex's code it failed. It never records post text, links, blog names, your server's address or your key, and it leaves out error messages because they can contain such things. Rex keeps the last 20.

Nothing is ever sent automatically. Under Settings → Crash reports you can read each report, share it (for example, with whoever is testing Rex with you) or delete them all.

## Privacy

With Miniflux, Rex talks only to your Miniflux server, which also hands it the blogs' icons, and, when you ask for a full article that the server couldn't fetch, to that article's site. On this phone, without Miniflux, Rex talks to each blog's site directly, for its posts and once for its icon, so each site sees your phone's internet address; Rex sends nothing else about you, and names itself as Rex with a link to its source code. It has no accounts, no analytics and no advertising. Your levels, reading positions and text settings stay on the device; they aren't sent to Miniflux or anywhere else, except in a settings file you export yourself or the weekly copy, which goes only to the folder you chose. If you share levels and rules through that folder, whichever app syncs it carries the file: it lists your blogs, your rules and the posts you've opened.

What Rex does to keep posts from doing harm, and how to report a security problem privately, is in [SECURITY.md](https://github.com/reo-sam/rex-rss/blob/main/SECURITY.md).

## On Windows and Linux

Rex for Windows (an .msi) and Linux (a .deb) shares the phone app's screens: Home, levels, Digest, search, filters and settings. Right-click a post for Hide posts like this…. Listening isn't on the desktop. Export and import work the same way, so a phone's settings can set up the desktop. The first screen is the same too: "Use my Miniflux", or "Start on this computer", which works as on a phone, with the computer fetching each blog itself while Rex is open (when you open it after 15 minutes away, then about once an hour, and when you choose Sync now in Settings). There's no mobile-data setting there. The Windows installer isn't signed, so Windows SmartScreen warns on first run: choose More info, then Run anyway.

### Reading on the computer

Posts open in Rex, in the theme, font, size and spacing the Aa panel sets. Footnotes open in a sheet, and links within a post jump there with a Back chip, as on the phone; the title and links to other pages open your browser. Select text with the mouse to copy it. Rex draws posts itself, without a browser inside it, so a post never runs a script here either. Letters its own fonts don't have, Hindi and Urdu for instance, are drawn in your computer's fonts. A formula is written on one line, with its fractions as a/b.

The keys: Space or Page Down goes a screen down, Shift+Space or Page Up a screen up, the up and down arrows move a line, Home and End go to the post's ends, and Esc closes the Aa panel, an open footnote or an open picture, or else goes back. Ctrl+plus and Ctrl+minus make the text a size larger or smaller, for every post, as the slider in the Aa panel does.

Rex opens its window at the size it had when you last used it, or filling the screen if it did then.

Pictures show in the post, at their own size or as wide as the text. Click one to look at it closely: the mouse wheel zooms in and out where the pointer is, dragging moves the picture, a double click zooms in and out, and a click or Esc closes it. A picture that links to a page opens the page instead, as on the phone. GIFs, and WebP pictures that move, play in the post and when you click them, as often as the file says; they stop while they are scrolled out of sight, under an open footnote or while the window is minimised, and a very large one (over about 4 million pixels) stays on its first picture. Rex draws JPEG, PNG, WebP, GIF and SVG; one of another kind, such as AVIF, or one that can't be loaded, leaves its description and a link that opens it in your browser. Pictures are kept on the computer so a post opens quickly the next time, at most 200 MB of them, the oldest making way for new ones; one kept over a week is fetched again when you next see it. Sign out, or Start over, removes them. They are in the folder `Rex cache` under `%LOCALAPPDATA%` on Windows and in `~/.cache/rex` on Linux.

A table wider than the text scrolls sideways: drag the bar under it, or hold Shift and turn the wheel. A line of code too long for the text has the same bar. An expandable box opens and closes with a click on its first line. A video or sound is a card that opens where it plays, in your browser; that goes for a file in the post itself too.

A post opens where you left it, whatever size the window and the text have by then. Rex saves the place every 2 seconds while you scroll and when you leave the post. It is kept on this computer only: where you are in a post on your phone doesn't reach the computer, or the other way round, with Miniflux or without.

The bar at the bottom is the phone's, without Listen, and so are Not for me and the link to the blog's page at the end of each post. Point at an icon to see its name. **Full article** works as on Android: through your Miniflux server, or from the post's own page, fetched by the computer. **Copy link** is the desktop's Share: it puts the post's address on the clipboard. To open the post in your browser, click its title.

## On iPhone

Rex for iPhone needs iOS 16 or later. It isn't in the App Store: each release has an unsigned file, rex-<version>-ios-unsigned.ipa, that you install yourself ("sideload") with SideStore or AltStore, which sign it with your own Apple ID.

- **First,** set up SideStore (or AltStore) on the iPhone, following its own instructions.
- **Then,** on the iPhone, download the .ipa from the Releases page of github.com/reo-sam/rex-rss.
- **Last,** in SideStore's My Apps, tap + and choose the file.

With a free Apple ID, the signature lasts 7 days. Open SideStore and refresh Rex (My Apps → Refresh All) at least once a week. If a week passes, Rex won't open until you refresh it; your blogs, levels and settings are kept. A free Apple ID allows three sideloaded apps at a time, SideStore itself among them.

Rex on iPhone has the same screens as on Android: both first-screen choices, Home, levels, Digest, search, filters, settings and the reader, with footnotes, the image viewer, the Aa panel, Next post, Star, Mark unread and Not for me. The image viewer shows JPEG, PNG, WebP, GIF (its first frame) and SVG; for other kinds, such as HEIC or AVIF, it offers Safari. Export and import use the Files app, so an OPML file or a settings file from another device works the same way. Your Miniflux API key is kept in the iPhone's Keychain. Pull down on Home to fetch; long-press a post for its menu. Use the back arrow at the top left; swiping from the screen's edge doesn't go back yet.

Rex isn't in the iPhone's share sheet: a share extension counts as a second app, and a free Apple ID can sign only a few app IDs a week, so it would use up one of yours. Copy the blog's address and paste it into Settings → Add a blog instead.

On iPhone, new posts arrive mostly when you open Rex. iOS, not Rex, decides when an app may fetch in the background: Rex asks for one every hour, and iOS allows it now and then (often a few times a day, more for apps you use daily) and never once you've swiped Rex away in the app switcher (until you open it again). So Rex also fetches whenever you open it after 15 minutes away, and when you pull down on Home. A background fetch, like any other, sends what you've read to Miniflux and, on this phone, keeps to Wi-Fi when Fetch on mobile data is off. If Background App Refresh is off for Rex (iPhone Settings → General → Background App Refresh), or Low Power Mode is on, it fetches only while open.

## For testers and volunteers

When something looks wrong, a useful report says what you did, what you expected and what happened, ideally with a screenshot. If Rex crashed, share the crash report from Settings. The design and the reasons behind it are in docs/SPEC.md in the repository, and each stage of work is described in docs/tasks/.

Debug builds show, under the last line of a post, how long it took to open at your saved place ("Rendered in 320 ms"). It counts from the moment you open the post until the screen shows the place where you left off, or the top for a new post. Rex aims for half a second for a long post with many images. Release builds don't show it.

## Supporting Rex

Rex is free software and will stay free: no paid version, no advertising, nothing held back. If it's useful to you and you'd like to say thanks, Settings → About has a link to sponsor it on GitHub, once or monthly. Rex never asks, and nothing in the app changes either way.
