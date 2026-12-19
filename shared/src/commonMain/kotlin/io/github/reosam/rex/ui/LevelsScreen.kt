package io.github.reosam.rex.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.Level
import io.github.reosam.rex.data.LevelBlog
import io.github.reosam.rex.data.LevelSuggestion
import io.github.reosam.rex.data.ageLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** What each band means, under its name. */
private fun bandNote(level: Level) = when (level) {
    Level.Front -> "Pinned at the top of Home, in this order"
    Level.Shelf -> "On Home by when they last posted"
    Level.Digest -> "Collected into the Digest"
    Level.Quiet -> "Only on the blog's page"
}

/**
 * The four levels as bands, each listing its blogs. Long-press and drag moves a blog to another band (or
 * along Front's order); tapping a blog opens a menu of the four levels; tapping its name opens its page.
 * Suggestions sit at the top, accepted moves with Undo at the foot. No counts anywhere.
 */
@Composable
fun LevelsScreen(rex: RexApp, onOpenBlog: (Long) -> Unit, modifier: Modifier = Modifier) {
    var blogs by remember { mutableStateOf<List<LevelBlog>?>(null) }
    var suggestions by remember { mutableStateOf<List<LevelSuggestion>>(emptyList()) }
    var accepted by remember { mutableStateOf<List<LevelSuggestion>>(emptyList()) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { rex.repo.refreshSuggestions() }
        rex.repo.levelChanges().collect {
            val (b, s, a) = withContext(Dispatchers.IO) {
                Triple(rex.repo.levels(), rex.repo.waitingSuggestions(), rex.repo.acceptedMoves())
            }
            blogs = b; suggestions = s; accepted = a
        }
    }
    val list = blogs ?: return
    // Each blog's last post is aged from the moment the screen opened; it doesn't tick
    val now = remember { rex.now() }

    val scroll = rememberScrollState()
    val density = LocalDensity.current
    // Where everything is on screen, for working out where a dragged blog is dropped
    val rowBounds = remember { HashMap<Long, Rect>() }
    val rowCoords = remember { HashMap<Long, LayoutCoordinates>() }
    val bandBounds = remember { mutableStateMapOf<Level, Rect>() }
    var viewport by remember { mutableStateOf(Rect.Zero) }
    var dragging by remember { mutableStateOf<LevelBlog?>(null) }
    var pointerY by remember { mutableFloatStateOf(0f) }

    fun targetBand(y: Float): Level =
        Level.entries.lastOrNull { level -> bandBounds[level]?.let { it.top <= y } == true } ?: Level.Front

    fun drop(blog: LevelBlog, y: Float) {
        val target = targetBand(y)
        if (target == Level.Front) {
            val index = list.filter { it.level == Level.Front && it.feedId != blog.feedId }
                .count { other -> rowBounds[other.feedId]?.let { it.center.y < y } == true }
            if (blog.level == Level.Front) rex.repo.moveInFront(blog.feedId, index)
            else rex.repo.setLevel(blog.feedId, Level.Front, frontIndex = index)
        } else if (target != blog.level) {
            rex.repo.setLevel(blog.feedId, target)
        }
    }

    // Scrolls while a dragged blog is held near the top or bottom edge
    LaunchedEffect(dragging) {
        val edge = with(density) { 56.dp.toPx() }
        while (dragging != null) {
            when {
                pointerY < viewport.top + edge -> scroll.scrollBy(-with(density) { 8.dp.toPx() })
                pointerY > viewport.bottom - edge -> scroll.scrollBy(with(density) { 8.dp.toPx() })
            }
            delay(16)
        }
    }

    Box(modifier.fillMaxSize().onGloballyPositioned { viewport = it.boundsInRoot() }) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).testTag("levelsList").padding(bottom = 24.dp)) {
            for (s in suggestions) {
                SuggestionCard(s, onAccept = { rex.repo.acceptSuggestion(s.id) }, onDismiss = { rex.repo.dismissSuggestion(s.id) })
            }
            val dropBand = dragging?.let { targetBand(pointerY) }
            for (level in Level.entries) {
                Column(
                    Modifier.fillMaxWidth()
                        .onGloballyPositioned { bandBounds[level] = it.unclippedBounds() }
                        .background(if (dropBand == level) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
                        .testTag("band-${level.name}"),
                ) {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp)) {
                        Text(level.label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        Text(bandNote(level), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val inBand = list.filter { it.level == level }
                    if (inBand.isEmpty()) {
                        Text("No blogs here", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                    }
                    for (blog in inBand) {
                        LevelRow(
                            blog = blog,
                            now = now,
                            beingDragged = dragging?.feedId == blog.feedId,
                            onOpenBlog = onOpenBlog,
                            onPick = { rex.repo.setLevel(blog.feedId, it) },
                            modifier = Modifier
                                .onGloballyPositioned { rowBounds[blog.feedId] = it.unclippedBounds(); rowCoords[blog.feedId] = it }
                                .pointerInput(blog.feedId, blog.level) {
                                    fun rootY(local: androidx.compose.ui.geometry.Offset) =
                                        rowCoords[blog.feedId]?.localToRoot(local)?.y ?: 0f
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { pointerY = rootY(it); dragging = blog },
                                        onDrag = { change, _ -> change.consume(); pointerY = rootY(change.position) },
                                        onDragEnd = { dragging?.let { drop(it, pointerY) }; dragging = null },
                                        onDragCancel = { dragging = null },
                                    )
                                },
                        )
                    }
                }
            }
            if (accepted.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(top = 16.dp))
                Text("Moved on Rex's suggestion", style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
                for (move in accepted) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp).testTag("acceptedMove-${move.feedId}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(move.acceptedLine, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { rex.repo.undoAccepted(move.id) }, modifier = Modifier.testTag("undo-${move.feedId}")) {
                            Text("Undo")
                        }
                    }
                }
            }
        }
        // The blog being dragged, following the finger
        dragging?.let { blog ->
            val half = with(density) { 24.dp.toPx() }
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                    .offset { IntOffset(0, (pointerY - viewport.top - half).roundToInt()) }
                    .testTag("dragGhost"),
                shape = RoundedCornerShape(8.dp),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
            ) {
                Text(blog.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp))
            }
        }
    }
}

@Composable
private fun SuggestionCard(s: LevelSuggestion, onAccept: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).testTag("suggestion-${s.feedId}"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(s.sentence, style = MaterialTheme.typography.bodyLarge)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("dismiss-${s.feedId}")) { Text("Dismiss") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onAccept, modifier = Modifier.testTag("accept-${s.feedId}")) { Text("Accept") }
            }
        }
    }
}

/** One blog in a band: tapping the row opens the level menu, tapping the name opens the blog's page. */
@Composable
private fun LevelRow(
    blog: LevelBlog,
    now: Long,
    beingDragged: Boolean,
    onOpenBlog: (Long) -> Unit,
    onPick: (Level) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().height(48.dp).graphicsLayer { alpha = if (beingDragged) 0.3f else 1f }
                .clickable { menuOpen = true }.padding(horizontal = 16.dp).testTag("levelRow-${blog.feedId}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                Text(
                    blog.title.ifBlank { "(untitled)" },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { onOpenBlog(blog.feedId) }
                        .padding(vertical = 12.dp).testTag("levelName-${blog.feedId}"),
                )
            }
            Spacer(Modifier.width(12.dp))
            // When the blog last posted, in Home's format, then its level: "2w · Quiet"
            val age = blog.lastPublished?.let { ageLabel(now, it) } ?: "no posts"
            Text(
                buildAnnotatedString {
                    withStyle(MaterialTheme.typography.labelMedium.toSpanStyle()) { append("$age · ") }
                    append(blog.level.label)
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.testTag("levelLabel-${blog.feedId}"),
            )
        }
        LevelMenu(blog.level, menuOpen, onDismiss = { menuOpen = false }, onPick = { menuOpen = false; onPick(it) })
    }
}

/** The four levels to choose from; used on the Levels screen and on each blog's page. */
@Composable
fun LevelMenu(current: Level, open: Boolean, onDismiss: () -> Unit, onPick: (Level) -> Unit) {
    DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
        for (level in Level.entries) {
            DropdownMenuItem(
                text = { Text(if (level == current) "${level.label} (now)" else level.label) },
                onClick = { onPick(level) },
                modifier = Modifier.testTag("levelOption-${level.name}"),
            )
        }
    }
}

/**
 * Where a band or row really is, in root coordinates, even when it is scrolled out of view.
 * `boundsInRoot()` clips to what is visible, so a band below the screen reads as an empty rectangle at
 * the top, and every drop landed in Quiet once the list was longer than the screen.
 */
private fun LayoutCoordinates.unclippedBounds(): Rect = Rect(positionInRoot(), size.toSize())
