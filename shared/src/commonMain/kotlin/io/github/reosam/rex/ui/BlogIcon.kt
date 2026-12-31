package io.github.reosam.rex.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The icons the lists have shown, decoded once and kept for as long as the app's screens are. */
class BlogIcons(private val read: (Long) -> ByteArray?) {
    /** Only the screens' own thread touches it. An id never means another picture, even after signing out. */
    private val decoded = mutableMapOf<Long, IconPicture?>()

    internal fun isReady(icon: Long) = icon in decoded
    internal fun ready(icon: Long): IconPicture? = decoded[icon]

    internal suspend fun load(icon: Long): IconPicture? {
        if (icon !in decoded) decoded[icon] = withContext(Dispatchers.Default) { read(icon)?.let { iconPicture(it) } }
        return decoded[icon]
    }
}

/** Where [BlogIcon] gets its pictures; without it every blog has its letter. */
val LocalBlogIcons = staticCompositionLocalOf<BlogIcons?> { null }

/**
 * What stands before a blog's name: its own [icon] (see [io.github.reosam.rex.data.HomeBlog.icon]), or else a
 * quiet tile of the same size with the first letter of its [name], so the names keep one edge. It is a little
 * lower than a line of the name's text and grows with it. Nothing is said for it: the name is right beside it.
 */
@Composable
fun BlogIcon(name: String, icon: Long?, modifier: Modifier = Modifier) {
    val icons = LocalBlogIcons.current
    val size = with(LocalDensity.current) { ICON_SIZE.toDp() }
    val shape = RoundedCornerShape(size / 5)
    val here = if (icons == null) null else icon
    var coming by remember(here, icons) { mutableStateOf(here != null && !icons!!.isReady(here)) }
    var picture by remember(here, icons) { mutableStateOf(here?.let { icons!!.ready(it) }) }
    LaunchedEffect(here, icons) {
        if (here != null && coming) {
            picture = icons!!.load(here)
            coming = false
        }
    }
    val shown = picture
    when {
        shown != null -> {
            val background = MaterialTheme.colorScheme.background
            val text = MaterialTheme.colorScheme.onBackground
            val filter = remember(shown, background, text) { if (shown.showsOn(background)) null else towards(text) }
            Image(shown.bitmap, contentDescription = null, colorFilter = filter,
                modifier = modifier.size(size).clip(shape).testTag("blogIcon"))
        }
        // Its place, for the moment the first look at it takes; a letter would only flash by
        coming -> Box(modifier.size(size))
        else -> Box(
            modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)
                .clearAndSetSemantics { testTag = "blogLetter" },
            contentAlignment = Alignment.Center,
        ) {
            Text(tileLetter(name), fontSize = ICON_SIZE * 0.65f, lineHeight = ICON_SIZE, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
        }
    }
}

/** In the text's own unit, so it follows the phone's text size. */
private val ICON_SIZE = 16.sp

/** The space between a blog's icon and its name. */
val BLOG_ICON_GAP = 8.dp

/**
 * The letter or digit a blog's tile shows: the first in its name, in any script, past quotes, emoji and other
 * signs; a name with neither gives its first sign, and one that is blank gives nothing.
 */
internal fun tileLetter(name: String): String {
    name.firstOrNull { it.isLetterOrDigit() }?.let { return it.titlecaseChar().toString() }
    val at = name.indexOfFirst { !it.isWhitespace() }
    if (at < 0) return ""
    // An emoji is two of Kotlin's characters
    val two = name[at].isHighSurrogate() && at + 1 < name.length && name[at + 1].isLowSurrogate()
    return name.substring(at, at + if (two) 2 else 1)
}
