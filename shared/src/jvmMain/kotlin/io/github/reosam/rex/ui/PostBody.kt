package io.github.reosam.rex.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.article.readerBlocks
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

/**
 * The desktop's reader (M9): the post drawn by Rex itself from its blocks, with no web view. The title and
 * byline, then a list that lays out only the blocks near the window, in the `Aa` panel's font, size and
 * spacing and the theme's colours. [html], the phones' page, isn't used.
 */
@Composable
actual fun PostBody(state: PostBodyState, html: String, background: Color, modifier: Modifier) {
    val colors = LocalRexPalette.current.reader
    val text = LocalReaderText.current
    val look = remember(colors, text) { ReaderLook(colors, text) }
    // The space under the byline is the first block's (readerCss: header)
    val lines = remember(state) { readerLines(readerBlocks(state.article.body, state.post.url), above = 1.6f) }
    val places = remember(lines) { ReaderPlaces(listOf(HEADER_EMS) + lines.map(::roughHeight) + END_EMS) }
    val list = rememberLazyListState(remember(state) { state.initialFraction?.let { places.itemAt(it) } ?: 0 })
    // The place the post opens at, and the one it keeps while its text is set anew
    val keeper = remember(state) { PlaceKeeper(places, list, state.initialFraction) }
    val clock = remember(state) { TimeSource.Monotonic.markNow() }
    val saver = remember(state) { PositionSaver(state.savePosition) { clock.elapsedNow().inWholeMilliseconds } }
    val density = LocalDensity.current
    val jumps = remember(state) { Jumps(lines, list, with(density) { READER_TOP_PADDING_PX.dp.toPx() }) }
    val scope = rememberCoroutineScope()

    /** What a click on a link or a picture does. */
    val open: (String) -> Unit = remember(state, look, density) {
        { url ->
            routeReaderLink(url, state) { id -> keeper.letGo(); scope.launch { jumps.to(id, with(density) { look.ems(1f).roundToPx() }) } }
        }
    }

    val pictures = rememberPostPictures(state.post.url, look, state)
    SideEffect { pictures.covered = state.covered }
    // Pictures are fetched a few ahead of the reader and, for the way back up, behind: each has its right height
    // by the time it's on screen, and a long gallery isn't fetched whole for its first page
    LaunchedEffect(pictures, lines) {
        val places = lines.flatMapIndexed { i, line -> line.block.pictures().map { i to pictures.source(it).url } }
        if (places.isEmpty()) return@LaunchedEffect
        snapshotFlow { list.firstVisibleItemIndex - 1 }.collectLatest { top ->
            val at = places.indexOfFirst { it.first >= top }.let { if (it < 0) places.size else it }
            val near = places.subList(at, minOf(at + PICTURES_AHEAD, places.size)) +
                places.subList(maxOf(at - PICTURES_BEHIND, 0), at).asReversed()
            coroutineScope { for ((_, url) in near) launch { pictures.find(url) } }
        }
    }

    val keyboard = remember { FocusRequester() }
    val line by rememberUpdatedState(with(density) { look.lineHeight.toPx() })
    val keys = remember(state) {
        ReaderKeys(list, scope, line = { line }, back = state.back, resizeText = state.resizeText, moving = keeper::letGo)
    }
    // The post isn't seen anywhere but at its place
    var placed by remember(state) { mutableStateOf(keeper.aim == null) }
    // Taken while the text still stands as it was; at the very end, a suggestion that appears there comes into view
    val end = LocalReaderEnd.current
    val here = remember(look, end) { keeper.here() }
    LaunchedEffect(state, look, end) {
        if (!placed) {
            try {
                withFrameNanos { }
                keeper.keep(state.initialFraction ?: 0.0) { placed = true; state.shown() }
            } finally {
                placed = true
            }
        } else {
            withFrameNanos { }
            state.shown()
            if (here != null && here > 0) keeper.keep(here)
        }
    }
    // The post has the keyboard as soon as it opens, and again when a note or a picture over it closes
    LaunchedEffect(state, state.covered) {
        withFrameNanos { }
        if (!state.covered) keyboard.requestFocus()
    }
    DisposableEffect(state) {
        val handler = { e: KeyEvent -> !state.covered && keys.handle(e) }
        DesktopKeys.post = handler
        onDispose { if (DesktopKeys.post === handler) DesktopKeys.post = null }
    }
    // The bar hides on the way down and comes back on the way up and at the end, as on the phone, and the place is
    // saved every 2 seconds; neither while Rex itself is finding the place
    LaunchedEffect(state) {
        var before = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        // How far it has gone the way it is going: an arrow key's line is several small steps
        var run = 0
        snapshotFlow { Triple(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, !list.canScrollForward) }
            .collect { (item, offset, atEnd) ->
                val dy = if (item == before.first) offset - before.second else (item - before.first) * FAR
                before = item to offset
                if (keeper.aim != null) return@collect
                run = if (run > 0 == dy > 0) run + dy else dy
                state.onScroll(run, atEnd)
                places.fraction(list)?.let(saver::onScroll)
            }
    }
    // And once the reader stops, so that a computer switched off with the post open has the place too
    LaunchedEffect(state) {
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.drop(1).collectLatest {
            delay(ReadingPosition.SAVE_EVERY_MS)
            keeper.here()?.let(saver::onScroll)
            saver.flush()
        }
    }
    DisposableEffect(state) {
        onDispose {
            keeper.here()?.let(saver::onScroll)
            saver.flush()
        }
    }
    // A link in a note's sheet that goes to a place in the post
    LaunchedEffect(state.pendingJump) {
        val id = state.pendingJump ?: return@LaunchedEffect
        state.pendingJump = null
        keeper.letGo()
        jumps.to(id, with(density) { look.ems(1f).roundToPx() })
    }
    // The Back chip stays a few seconds after each jump
    LaunchedEffect(jumps.count) {
        if (jumps.count == 0) return@LaunchedEffect
        delay(BACK_CHIP_MS)
        jumps.backTo = null
    }

    BoxWithConstraints(
        // Before anything inside takes the key: a list scrolls by whole screens on its own, losing the place
        modifier.background(background).onPointerInput(state, keeper::letGo).onPreviewKeyEvent { !state.covered && keys.handle(it) }
            .focusRequester(keyboard).focusable().testTag("reader"),
    ) {
        val side = READER_SIDE_PADDING_PX.dp
        val width = minOf(maxWidth - side * 2, look.columnWidth())
        CompositionLocalProvider(LocalPostPictures provides pictures, LocalSpots provides jumps.spots, LocalBoxes provides jumps.boxes) { SelectionContainer {
            LazyColumn(
                Modifier.fillMaxSize().graphicsLayer { alpha = if (placed) 1f else 0f }.onPlaced { jumps.spots.window = it }.testTag("postBody"),
                state = list,
                contentPadding = PaddingValues(start = side, end = side, top = READER_TOP_PADDING_PX.dp, bottom = READER_BOTTOM_PADDING_PX.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                item { PostHeader(state, look, Modifier.width(width), open) }
                itemsIndexed(lines) { i, item ->
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        ReaderLineView(item, lines.getOrNull(i - 1), look, width, open)
                    }
                }
                item { end?.let { ReaderEndView(it, look, Modifier.width(width), open) } }
            }
        } }
        AnimatedVisibility(
            visible = jumps.backTo != null,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
        ) {
            Surface(
                onClick = { scope.launch { jumps.back() } },
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 4.dp,
                modifier = Modifier.testTag("jumpBack"),
            ) {
                Text("Back", modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
            }
        }
    }
}

private const val BACK_CHIP_MS = 6_000L

/** About the height of the title and byline, for [ReaderPlaces]. */
private const val HEADER_EMS = 4f

/** And of the post's end, with its links. */
private const val END_EMS = 5f

/** Calls [then] when a mouse button goes down or the wheel turns over this, whatever is under the pointer. */
private fun Modifier.onPointerInput(key: Any, then: () -> Unit) = pointerInput(key) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Press || event.type == PointerEventType.Scroll) then()
        }
    }
}

/** How many pictures are fetched before they are reached, below the top of the window and above it. */
private const val PICTURES_AHEAD = 10
private const val PICTURES_BEHIND = 4

/** The pictures of what [key] stands for, a post or a note at [address], as large as the text is wide. */
@Composable
internal fun rememberPostPictures(address: String, look: ReaderLook, key: Any): PostPictures {
    val store = LocalPictureStore.current
    val density = LocalDensity.current
    val column = look.columnWidth()
    return remember(key, store, density, column) {
        PostPictures(store, address, with(density) { column.roundToPx() }, density.density)
    }
}

/** What moving on by one block counts as, in pixels, when telling the bar which way the post scrolls. */
private const val FAR = 1_000

/** The title, which opens the original in the browser, and the byline. */
@Composable
private fun PostHeader(state: PostBodyState, look: ReaderLook, modifier: Modifier, open: (String) -> Unit) {
    val post = state.post
    val title = remember(post, open) {
        buildAnnotatedString {
            val words = post.title.ifBlank { "(untitled)" }
            val url = post.url.trim()
            if (isOpenableLink(url)) withLink(LinkAnnotation.Clickable("title", TextLinkStyles()) { open(url) }) { append(words) }
            else append(words)
        }
    }
    Column(modifier) {
        Text(title, style = look.plain(1.45f, 1.25f).copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.fillMaxWidth().testTag("postTitle").semantics { heading() })
        Text(bylineFor(post), style = look.plain(0.8f, 1.4f, look.muted), modifier = Modifier.padding(top = look.ems(0.5f)))
    }
}

/** A box just opened has what it holds laid out by then. */
private const val FRAMES_TO_OPEN = 3

/** Jumps to a place in the post, and the place to go Back to. */
private class Jumps(private val lines: List<ReaderLine>, private val list: LazyListState, private val top: Float) {
    val spots = Spots()
    val boxes = Boxes()

    /** Where the reader was before the first of a run of jumps. */
    var backTo by mutableStateOf<Pair<Int, Int>?>(null)
    var count by mutableStateOf(0)
        private set

    private val places: Map<String, Int> by lazy {
        buildMap { lines.forEachIndexed { i, line -> line.places().forEach { if (it !in this) put(it, i + 1) } } }
    }

    /** Shows [id]'s line at the top of the window, [space] pixels of its gap at most above it. */
    suspend fun to(id: String, space: Int) {
        val item = places[id] ?: return
        if (backTo == null) backTo = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        count++
        boxes.openTo(id, lines[item - 1].block)
        // Every line begins with the space above it
        list.scrollToItem(item)
        val gap = lines[item - 1].gap
        if (gap > 1f) list.scrollToItem(item, ((gap - 1f) * space).toInt())
        // A place inside a table or a box: down to it, now that it's laid out
        if (id in lines[item - 1].anchors) return
        repeat(FRAMES_TO_OPEN) {
            withFrameNanos { }
            val down = spots.below(id) ?: return@repeat
            list.scrollBy(down - top)
            return
        }
    }

    suspend fun back() {
        backTo?.let { (item, offset) -> list.scrollToItem(item, offset) }
        backTo = null
    }
}
