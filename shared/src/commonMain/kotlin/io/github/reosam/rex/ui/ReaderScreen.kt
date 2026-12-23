package io.github.reosam.rex.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.size
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import io.github.reosam.rex.listen.ListenStart
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.article.IMAGE_SCHEME
import io.github.reosam.rex.article.JUMP_SCHEME
import io.github.reosam.rex.article.NOTE_SCHEME
import io.github.reosam.rex.article.PostNote
import io.github.reosam.rex.article.RewrittenPost
import io.github.reosam.rex.article.decodeRexPart
import io.github.reosam.rex.article.rewritePost
import androidx.compose.runtime.rememberUpdatedState
import io.github.reosam.rex.data.ReaderOrigin
import io.github.reosam.rex.data.ReaderPost
import io.github.reosam.rex.data.RuleSuggestion
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Everything the platform's post view needs. */
class PostBodyState(
    val post: ReaderPost,
    /** Where the reader left off, 0 to 1; null the first time. */
    val initialFraction: Double?,
    val savePosition: (Double) -> Unit,
    val openLink: (String) -> Unit,
    /** Called as the reader scrolls: [dy] positive going down; [atEnd] once the end of the post is on screen. */
    val onScroll: (dy: Int, atEnd: Boolean) -> Unit = { _, _ -> },
    /** A footnote reference was tapped: the note's id, a key of [RewrittenPost.notes]. */
    val openNote: (String) -> Unit = {},
    /** An image was tapped: the address of its largest version, to show full screen. */
    val openImage: (String) -> Unit = {},
    /** A link at the end of the post was tapped: thumbs-down, the blog's page, or an answer to a suggestion. */
    val action: (String) -> Unit = {},
    /** When the reader started on this post, before the rewriting; the render time counts from here. */
    val startedAt: TimeMark = TimeSource.Monotonic.markNow(),
    /** The post rewritten for the reader, for the desktop, which draws it itself; the phones' page holds the same. */
    val article: RewrittenPost = RewrittenPost(""),
    /** Closes the text options if they're open, or else leaves the post: the desktop's Esc key. */
    val back: () -> Unit = {},
    /** Makes the text a step larger (1) or smaller (-1), as the `Aa` panel does: the desktop's Ctrl+plus and Ctrl+minus. */
    val resizeText: (Int) -> Unit = {},
) {
    /** A footnote or a picture is showing over the post, which then leaves the keyboard to it. */
    var covered by mutableStateOf(false)

    /** How long the post took to show at its saved place, in milliseconds; null until it has. */
    var renderMs by mutableStateOf<Long?>(null)
        private set

    /** Debug builds: what the last listening find matched ("2 of 3", or "none"), shown above the reader's bar. */
    var findResult by mutableStateOf<String?>(null)

    /** The post is on screen at its saved place (or its top): records the render time, once. */
    fun shown() {
        if (renderMs == null) renderMs = startedAt.elapsedNow().inWholeMilliseconds
    }

    /** A place in the post to jump to (an element's id), asked for from outside the post: a link in a note. */
    var pendingJump by mutableStateOf<String?>(null)

    // Listening (M7 Part 3). The reader's JavaScript is off, so the sentence being read is shown with the web
    // view's own find, as "find in page" does: it highlights the text and scrolls to it.

    /** The sentence being read aloud as the page shows it; null when this post isn't playing or Rex is speaking its own words. */
    var highlight by mutableStateOf<String?>(null)

    /** Found once the page has loaded, instead of restoring the scroll position: where listening stopped. */
    var openAt: String? = null

    /** The screen shows where listening is or stopped: it followed a find and hasn't been scrolled by hand since. */
    var followsListening by mutableStateOf(false)

    /** The share of the page above the top of the screen, 0 at the top; where Listen starts when not resuming. */
    var viewTop = 0.0

    /**
     * How far down the page the top of the screen is, and how wide the page is, in CSS pixels; null where
     * the reader doesn't say (then Listen goes by [viewTop]). Unlike [viewTop], the distance doesn't depend
     * on pictures further down that haven't loaded yet (M7 Part 3.1).
     */
    var viewTopPx: Double? = null
    var viewWidthPx: Double? = null

    /** Debug builds: where Listen chose to start, shown above the reader's bar ("Start: paragraph 12"). */
    var startNote by mutableStateOf<String?>(null)
}

/**
 * Where a tapped link in a post or a note goes. Footnote references and links within the post use the
 * `rex-note:` and `rex-jump:` addresses that [rewritePost] put there.
 */
fun routeReaderLink(url: String, state: PostBodyState, jump: (String) -> Unit) {
    when {
        url.startsWith(NOTE_SCHEME) -> state.openNote(decodeRexPart(url.removePrefix(NOTE_SCHEME)))
        url.startsWith(JUMP_SCHEME) -> jump(decodeRexPart(url.removePrefix(JUMP_SCHEME)))
        url.startsWith(IMAGE_SCHEME) -> state.openImage(decodeRexPart(url.removePrefix(IMAGE_SCHEME)))
        url.startsWith(ACTION_SCHEME) -> state.action(url.removePrefix(ACTION_SCHEME))
        // Only web and mail addresses leave the reader; a post can't open another app through a link
        isOpenableLink(url) -> state.openLink(url)
    }
}

/** True for the links the reader hands to the browser or mail app: http, https and mailto. */
fun isOpenableLink(url: String): Boolean {
    val u = url.trim()
    return u.startsWith("https://", true) || u.startsWith("http://", true) || u.startsWith("mailto:", true)
}

/**
 * The post itself: [html] in a web view on the phones, [PostBodyState.article] drawn by Rex on the desktop.
 * When the text options or the theme change it is shown anew in the same view, keeping the reader's place.
 */
@Composable
expect fun PostBody(state: PostBodyState, html: String, background: Color, modifier: Modifier = Modifier)

/**
 * How many characters of text stand above the top of the screen, for Listen's estimate (M7 Part 3.1):
 * [topPx] CSS pixels down a page [widthPx] wide, in the reader's [text] options. Null without a width.
 */
fun charsAbove(topPx: Double, widthPx: Double, text: TextOptions): Double? {
    if (widthPx <= 0.0 || topPx.isNaN()) return null
    val size = text.sizePx.toDouble()
    val lineHeight = text.lineHeight.toDoubleOrNull() ?: 1.6
    // The text column: the page less its side padding, at most 40em (readerCss)
    val column = minOf(widthPx - 2 * READER_SIDE_PADDING_PX, 40 * size).coerceAtLeast(size * 10)
    val perLine = column / (CHAR_WIDTH_EM * size)
    return (topPx - READER_TOP_PADDING_PX).coerceAtLeast(0.0) / (size * lineHeight) * perLine
}

/** An average character's width in the reader's fonts, in ems. */
private const val CHAR_WIDTH_EM = 0.47

fun bylineFor(post: ReaderPost): String {
    val date = if (post.published > 0) Instant.fromEpochMilliseconds(post.published).toString().take(10) else ""
    return listOf(post.feedTitle, post.author, date).filter { it.isNotBlank() }.distinct().joinToString(" · ")
}

/** Scrolling down this far hides the bar; scrolling up this far brings it back. In pixels. */
private const val BAR_SCROLL_SLOP = 24

/**
 * The scroll the bar follows, added up while it goes one way. A slow scroll comes as many small steps,
 * each a few pixels on a fast screen, so judged one step at a time it never hid the bar.
 */
internal class BarTravel(private val slop: Int = BAR_SCROLL_SLOP) {
    private var travel = 0

    /** True to hide the bar, false to show it, null to leave it; [end] is the post's last lines on screen. */
    fun step(dy: Int, end: Boolean): Boolean? {
        if (end) { travel = 0; return false }
        if (dy == 0) return null
        travel = if ((dy > 0) == (travel > 0) || travel == 0) travel + dy else dy
        return when {
            travel > slop -> { travel = 0; true }
            travel < -slop -> { travel = 0; false }
            else -> null
        }
    }
}

@Composable
fun ReaderScreen(
    rex: RexApp,
    entryId: Long,
    origin: ReaderOrigin,
    platform: RexPlatform,
    onOpenNext: (Long) -> Unit,
    showTextOptions: Boolean = false,
    onDismissTextOptions: () -> Unit = {},
    modifier: Modifier = Modifier,
    /** "More from this blog", at the end of the post. */
    onOpenBlog: (Long) -> Unit = {},
    /** A long press on the Listen button: the Listen next queue. */
    onListenQueue: (() -> Unit)? = null,
    /** Leaves the post (the desktop's Esc key). */
    onBack: () -> Unit = {},
) {
    val post = remember(entryId) { rex.repo.post(entryId) }
    if (post == null) {
        Box(modifier.fillMaxSize().padding(24.dp)) { Text("This post isn't on this device.") }
        return
    }
    var read by remember(entryId) { mutableStateOf(true) }
    var starred by remember(entryId) { mutableStateOf(post.starred) }
    var barVisible by remember(entryId) { mutableStateOf(true) }
    val barTravel = remember(entryId) { BarTravel() }
    val next = remember(entryId, origin) { rex.repo.nextPost(entryId, origin) }
    // Opening a post marks it read; the change goes through the outbox
    LaunchedEffect(entryId) {
        rex.repo.setRead(entryId, true)
        platform.pushStatusSoon()
    }
    // Each visit is recorded (ReadEvent): how far the post was read and for how long. Level suggestions
    // use these, not Miniflux's read status, which "mark all as read" sets too.
    val visit = remember(entryId) { ReaderVisit() }
    DisposableEffect(entryId) {
        visit.id = rex.repo.recordOpen(entryId)
        visit.openedAt = rex.now()
        onDispose { visit.save(rex) }
    }
    val palette = LocalRexPalette.current
    var text by remember { mutableStateOf(rex.repo.textOptions) }
    fun setText(options: TextOptions) {
        if (options == text) return
        text = options
        rex.repo.textOptions = options
    }
    val scope = rememberCoroutineScope()

    // Full article: the version the post was last read in, or the blog's "Always load full article"
    var fullContent by remember(entryId) { mutableStateOf(rex.repo.fullArticle(entryId)?.content) }
    var wantFull by remember(entryId) { mutableStateOf(rex.repo.opensFull(entryId, post.feedId)) }
    var loading by remember(entryId) { mutableStateOf(false) }
    var failed by remember(entryId) { mutableStateOf(0) }
    // Where Share copies the link: how often it has, and whether the last time worked
    var copies by remember(entryId) { mutableStateOf(0) }
    var copied by remember(entryId) { mutableStateOf(false) }
    // After a switch the other version starts at the top; on opening, each version reopens where it was left
    var switched by remember(entryId) { mutableStateOf(false) }
    val showingFull = wantFull && fullContent != null

    fun loadFull() {
        if (loading) return
        loading = true
        scope.launch {
            try {
                fullContent = rex.loadFullArticle(entryId)
                switched = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                wantFull = false
                failed++
            } finally {
                loading = false
            }
        }
    }
    LaunchedEffect(entryId) { if (wantFull && fullContent == null) loadFull() }

    // The render time (debug builds) counts from here, before the rewriting
    val openedAt = remember(entryId, showingFull) { TimeSource.Monotonic.markNow() }
    var atEnd by remember(entryId) { mutableStateOf(false) }
    // Footnotes, links within the post, embeds and images rewritten once per version
    val rewritten = remember(entryId, showingFull, fullContent) {
        rewritePost(if (showingFull) fullContent.orEmpty() else post.content, post.url)
    }
    val notes by rememberUpdatedState(rewritten.notes)
    var openNote by remember(entryId) { mutableStateOf<Pair<String, PostNote>?>(null) }
    var viewImage by remember(entryId) { mutableStateOf<String?>(null) }
    // The end of the post: thumbs-down, the blog's page, and a suggestion the thumbs-downs made
    var disliked by remember(entryId) { mutableStateOf(rex.repo.isDisliked(entryId)) }
    var suggestion by remember(entryId) { mutableStateOf<RuleSuggestion?>(null) }
    var suggestionNote by remember(entryId) { mutableStateOf<String?>(null) }
    val end = ReaderEnd(post.feedTitle, disliked, suggestion, suggestionNote)
    val html = remember(entryId, palette, text, rewritten, end) {
        readerHtml(post.copy(content = rewritten.body), palette.reader, bylineFor(post), text,
            readerEndHtml(end.blogTitle, end.disliked, end.suggestion, end.note))
    }
    fun endAction(action: String) {
        when {
            action == ACTION_DISLIKE -> {
                val (now, made) = rex.repo.toggleDislike(entryId)
                disliked = now
                if (made != null) { suggestion = made; suggestionNote = null }
            }
            action == ACTION_BLOG -> onOpenBlog(post.feedId)
            action.startsWith(ACTION_SUGGEST_HIDE) || action.startsWith(ACTION_SUGGEST_NO) -> {
                val hide = action.startsWith(ACTION_SUGGEST_HIDE)
                val id = action.removePrefix(if (hide) ACTION_SUGGEST_HIDE else ACTION_SUGGEST_NO).toLongOrNull() ?: return
                val made = rex.repo.answerSuggestion(id, hide)
                suggestion = null
                suggestionNote = when {
                    !hide -> "Rex won't suggest this again for this blog."
                    made == null -> null
                    made.second == 1 -> "Hidden 1 post. The rule is in Settings, Filters."
                    else -> "Hidden ${made.second} posts. The rule is in Settings, Filters."
                }
            }
        }
    }
    val escape by rememberUpdatedState(if (showTextOptions) onDismissTextOptions else onBack)
    // Listening stopped in this version more recently than the reader last scrolled it: open there
    val listenOpenAt = remember(entryId, showingFull) {
        if (switched || platform.listen == null) null else listenPlaceToOpen(rex, entryId, showingFull)
    }
    val state = remember(entryId, showingFull) {
        PostBodyState(
            post = post,
            initialFraction = if (switched || listenOpenAt != null) null else rex.repo.position(entryId, showingFull),
            savePosition = {
                rex.repo.savePosition(entryId, it, showingFull)
                visit.furthest = maxOf(visit.furthest, it)
                visit.save(rex)
            },
            openLink = platform::openUrl,
            onScroll = { dy, end ->
                atEnd = end
                barTravel.step(dy, end)?.let { hide -> barVisible = !hide }
            },
            openNote = { id -> notes[id]?.let { openNote = id to it } },
            openImage = { url -> viewImage = url },
            action = { endAction(it) },
            startedAt = openedAt,
            article = rewritten,
            back = { escape() },
            resizeText = { by -> setText(text.copy(size = (text.size + by).coerceIn(TextOptions.SIZES_PX.indices))) },
        ).also { it.openAt = listenOpenAt }
    }
    LaunchedEffect(state, openNote != null, viewImage != null) { state.covered = openNote != null || viewImage != null }
    // While this post is read aloud, its sentence is highlighted; cleared when listening stops or moves on
    val listen = platform.listen
    val listenOn by rex.listenButton.collectAsState()
    val now by rex.listening.now.collectAsState()
    val here = now?.takeIf { it.entryId == entryId }
    LaunchedEffect(state, here?.sentence, here?.pageText, here != null) {
        state.highlight = here?.pageText
    }
    Box(modifier.fillMaxSize()) {
        // A new post (Next) or the other version (full article) gets a new reader view. Without the key,
        // AndroidView keeps showing the first WebView after PostBody has created and loaded a new one,
        // and that first WebView has been destroyed, so it stops scrolling.
        key(state) {
            CompositionLocalProvider(LocalReaderText provides text, LocalReaderEnd provides end) {
                PostBody(state, html, palette.background, Modifier.fillMaxSize())
            }
        }
        if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter).testTag("fullArticleLoading"))
        }
        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ListenNote(rex, entryId, platform.listen)
            // Debug builds: how Listen chose where to start in this post (M7 Part 3.1)
            val startNote = state.startNote
            if (platform.isDebugBuild && here != null && startNote != null) {
                Text(
                    startNote,
                    color = palette.scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(bottom = 6.dp).testTag("listenStart"),
                )
            }
            // Debug builds: whether the highlight's find matched, while listening
            val findResult = state.findResult
            if (platform.isDebugBuild && here != null && findResult != null) {
                Text(
                    "Find: $findResult",
                    color = palette.scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(bottom = 6.dp).testTag("findResult"),
                )
            }
            BriefNote("Couldn't load the full article", failed, "fullArticleError")
            BriefNote(if (copied) "Link copied" else "Couldn't copy the link", copies, "linkCopied")
            // Debug builds: how long this post took to show at its saved place, under its last line
            val renderMs = state.renderMs
            if (platform.isDebugBuild && atEnd && renderMs != null) {
                Text(
                    "Rendered in $renderMs ms",
                    color = palette.scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(bottom = 6.dp).testTag("renderTime"),
                )
            }
            AnimatedVisibility(
                visible = barVisible && !showTextOptions,
                enter = slideInVertically { it * 2 },
                exit = slideOutVertically { it * 2 },
            ) {
                ReaderBar(
                    read = read,
                    starred = starred,
                    hasNext = next != null,
                    fullArticle = showingFull,
                    fullArticleEnabled = !loading && (fullContent != null || post.url.isNotBlank()),
                    canShare = post.url.isNotBlank(),
                    onToggleRead = {
                        read = !read
                        rex.repo.setRead(entryId, read)
                        platform.pushStatusSoon()
                    },
                    onToggleStar = {
                        starred = !starred
                        rex.repo.setStarred(entryId, starred)
                        platform.pushStatusSoon()
                    },
                    onNext = { next?.let(onOpenNext) },
                    onFullArticle = {
                        when {
                            showingFull -> { wantFull = false; switched = true; rex.repo.setShowingFull(entryId, false) }
                            fullContent != null -> { wantFull = true; switched = true; rex.repo.setShowingFull(entryId, true) }
                            else -> { wantFull = true; loadFull() }
                        }
                    },
                    onShare = {
                        val copy = platform.copyLink
                        if (copy == null) platform.share(post.title, post.url)
                        else { copied = copy(post.url.trim()); copies++ }
                    },
                    shareLabel = if (platform.copyLink == null) "Share" else "Copy link",
                    listen = if (listen != null && listenOn) ListenButton(
                        here = here != null,
                        playing = here?.playing == true,
                        onClick = {
                            // Paused and then scrolled by hand: start where the reader is looking, not where it
                            // stopped. Paused with the stopping place still on screen: carry on from there.
                            if (here != null && (here.playing || state.followsListening)) listen.setPlaying(!here.playing)
                            else rex.speechScriptFor(entryId, showingFull)?.let { p ->
                                val resume = if (state.followsListening) ListenStart.resumable(rex.repo.listenPosition(entryId), p) else null
                                val from = if (resume != null) null else {
                                    val above = state.viewTopPx?.let { top -> state.viewWidthPx?.let { charsAbove(top, it, text) } }
                                    ListenStart.fromScreen(p.script, state.viewTop, above)
                                }
                                listen.listen(entryId, resume ?: from!!.sentence, showingFull)
                                // Debug builds: also where the screen was, to check the estimate against
                                state.startNote = from?.let {
                                    "${it.note} · ${(state.viewTop * 100).toInt()}% down, ${state.viewTopPx?.toInt() ?: "?"} px"
                                } ?: "Start: where listening stopped"
                                // Started here: the screen shows where listening is until it's scrolled by hand
                                state.followsListening = true
                            }
                        },
                        onLongClick = onListenQueue,
                    ) else null,
                )
            }
        }
        openNote?.let { (_, note) ->
            val noteHtml = remember(note, palette, text) { noteHtml(note, palette.reader, text) }
            CompositionLocalProvider(LocalReaderText provides text) {
                NoteSheet(
                    note = note,
                    html = noteHtml,
                    baseUrl = post.url.ifBlank { "about:blank" },
                    background = palette.background,
                    onLink = { url ->
                        // The sheet lies over everything, so it makes way for the picture
                        if (url.startsWith(IMAGE_SCHEME)) openNote = null
                        // Another note replaces this one; a place in the post closes the sheet and goes there
                        routeReaderLink(url, state) { id -> openNote = null; state.pendingJump = id }
                    },
                    onDismiss = { openNote = null },
                )
            }
        }
        viewImage?.let { url ->
            ImageViewer(
                url = url,
                baseUrl = post.url.ifBlank { "about:blank" },
                background = palette.reader.background,
                onDismiss = { viewImage = null },
                onOpenInBrowser = { viewImage = null; platform.openUrl(it) },
                showReport = platform.isDebugBuild,
            )
        }
        if (showTextOptions) {
            val theme by rex.theme.collectAsState()
            TextOptionsPanel(
                options = text,
                onChange = ::setText,
                theme = theme,
                onTheme = rex::setTheme,
                onClose = onDismissTextOptions,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

/** One reader visit to a post, saved to its ReadEvent as the reader scrolls and when it closes. */
private class ReaderVisit {
    var id: Long? = null
    var openedAt = 0L
    var furthest = 0.0
    fun save(rex: RexApp) {
        id?.let { rex.repo.updateReadEvent(it, furthest, rex.now() - openedAt) }
    }
}

/** [words] over the bar for a few seconds, each time [times] goes up. */
@Composable
private fun BriefNote(words: String, times: Int, tag: String) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(times) {
        visible = times > 0
        if (times == 0) return@LaunchedEffect
        delay(BRIEF_NOTE_MS)
        visible = false
    }
    if (visible) {
        Surface(
            modifier = Modifier.padding(bottom = 8.dp).testTag(tag),
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        ) {
            Text(words, maxLines = 1,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
        }
    }
}

private const val BRIEF_NOTE_MS = 4_000L

/**
 * The reader's floating bar: one row of five icons, the same on every post whatever the blog's name.
 * Each icon names itself for screen readers and on long-press.
 */
@Composable
fun ReaderBar(
    read: Boolean,
    starred: Boolean,
    hasNext: Boolean,
    fullArticle: Boolean,
    fullArticleEnabled: Boolean,
    canShare: Boolean,
    onToggleRead: () -> Unit,
    onToggleStar: () -> Unit,
    onNext: () -> Unit,
    onFullArticle: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
    /** The Listen button (M7), between Full article and Share; null when Settings has it off or the platform can't read aloud. */
    listen: ListenButton? = null,
    /** What Share is called: "Copy link" where that is what it does. */
    shareLabel: String = "Share",
) {
    Surface(
        modifier = modifier.testTag("readerBar"),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
    ) {
        Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            BarIcon(if (read) RexIcons.Read else RexIcons.Unread,
                if (read) "Mark unread" else "Mark read", "readToggle", onClick = onToggleRead)
            BarIcon(if (starred) RexIcons.Star else RexIcons.StarOutline,
                if (starred) "Unstar" else "Star", "starToggle", onClick = onToggleStar)
            BarIcon(RexIcons.Next, "Next post", "nextPost", enabled = hasNext, onClick = onNext)
            BarIcon(if (fullArticle) RexIcons.ArticleFull else RexIcons.Article,
                if (fullArticle) "Show feed version" else "Load full article", "fullArticle",
                enabled = fullArticleEnabled, onClick = onFullArticle)
            listen?.let { ListenBarIcon(it) }
            BarIcon(RexIcons.Share, shareLabel, "share", enabled = canShare, onClick = onShare)
        }
    }
}

/** What the reader's Listen button shows and does. */
class ListenButton(
    /** Listening is on this post: [playing] says whether it plays or is paused. */
    val here: Boolean,
    val playing: Boolean,
    val onClick: () -> Unit,
    /** A long press: the Listen next queue. */
    val onLongClick: (() -> Unit)? = null,
)

/**
 * Listen, or pause and play while this post is read aloud. A long press shows the queue, so this button
 * names itself to screen readers but has no tooltip.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListenBarIcon(b: ListenButton) {
    val (icon, label) = when {
        b.here && b.playing -> RexIcons.Pause to "Pause"
        b.here -> RexIcons.Play to "Play"
        else -> RexIcons.Listen to "Listen"
    }
    Box(
        // As an IconButton: a 40 dp circle with a 48 dp touch target, so it lines up with the bar's other icons
        Modifier.minimumInteractiveComponentSize()
            .size(40.dp)
            .clip(CircleShape)
            .combinedClickable(onClick = b.onClick, onLongClick = b.onLongClick, onClickLabel = label,
                onLongClickLabel = if (b.onLongClick != null) "Listen next queue" else null, role = Role.Button)
            .testTag("listen")
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null) }
}

/** An icon button whose name shows on long-press and is read out by screen readers. */
@Composable
fun BarIcon(
    icon: ImageVector,
    label: String,
    tag: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) = BarIcon(label, tag, enabled, onClick) { Icon(icon, contentDescription = null) }

/** A button with any small content (like the "Aa" text) that names itself on long-press and to screen readers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BarIcon(
    label: String,
    tag: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.testTag(tag).semantics { contentDescription = label },
        ) { content() }
    }
}

/**
 * The page text of the sentence where listening stopped in [entryId]'s version ([full]), when that is newer
 * than the reader's scroll position there: the reader opens at it with find. Null otherwise, or when the
 * sentence is Rex's own words with none before it on the page.
 */
internal fun listenPlaceToOpen(rex: RexApp, entryId: Long, full: Boolean): String? {
    val saved = rex.repo.listenPosition(entryId)?.takeIf { it.full == full } ?: return null
    if (saved.at <= (rex.repo.positionUpdated(entryId, full) ?: Long.MIN_VALUE)) return null
    val items = rex.speechScriptFor(entryId, full)?.takeIf { it.full == full }?.script?.items ?: return null
    return items.take(saved.sentence + 1).lastOrNull { it.pageText != null }?.pageText
}
