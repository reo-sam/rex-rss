package io.github.reosam.rex.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.reosam.rex.article.Inline
import io.github.reosam.rex.article.PictureSource
import io.github.reosam.rex.article.ReaderBlock
import io.github.reosam.rex.article.RichText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/** A picture on its own line, centred, with its caption. A click opens it in the viewer, or the page it links to. */
@Composable
internal fun PictureView(image: ReaderBlock.Image, look: ReaderLook, width: Dp, open: (String) -> Unit) {
    val pictures = LocalPostPictures.current
    val source = remember(image, pictures) { pictures.source(image) }
    LaunchedEffect(pictures, source) { pictures.find(source.url) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        val state = pictures.state(source.url)
        if (state == PictureState.Missing) MissingPicture(image, source, look, open)
        else Box(Modifier.opens(image, open).testTag("picture")) { Picture(image, source, width, look) }
        image.caption?.let { Rich(it, look, captionStyle(look), open, Modifier.fillMaxWidth().padding(top = look.ems(0.4f)), width = width) }
    }
}

/** As a link, but without the shade that a button gets under the pointer, which would dull the picture. */
private fun Modifier.opens(image: ReaderBlock.Image, open: (String) -> Unit): Modifier {
    val link = image.link ?: return this
    return clickable(interactionSource = null, indication = null) { open(link) }.pointerHoverIcon(PointerIcon.Hand)
}

/** The size [image] is drawn at in a column [width] wide, before it is here as after. */
@Composable
private fun boxOf(image: ReaderBlock.Image, source: PictureSource, width: Dp): Size {
    val own = (LocalPostPictures.current.state(source.url) as? PictureState.Here)?.size
    return pictureBox(image.width, image.height, own?.let { it / (source.density ?: 1.0).toFloat() }, width.value)
}

/** The picture itself, on a quiet ground of its size until it is here. */
@Composable
private fun Picture(image: ReaderBlock.Image, source: PictureSource, width: Dp, look: ReaderLook) {
    val box = boxOf(image, source, width)
    Bitmap(source.url, box.width.dp, look, Modifier.size(box.width.dp, box.height.dp), image.alt)
}

/** The picture at [url], decoded to be drawn [width] wide, filling [modifier]'s size. One that moves plays while it can be seen. */
@Composable
internal fun Bitmap(url: String, width: Dp, look: ReaderLook, modifier: Modifier, alt: String, scale: ContentScale = ContentScale.Fit) {
    val pictures = LocalPostPictures.current
    val px = with(LocalDensity.current) { width.toPx() }.roundToInt().coerceAtLeast(1)
    var bitmap by remember(pictures, url) { mutableStateOf(pictures.ready(url, px)) }
    val state = pictures.state(url)
    val here = state is PictureState.Here
    val lifecycle = if (state is PictureState.Here && state.mayMove) LocalLifecycleOwner.current.lifecycle else null
    var inWindow by remember(pictures, url) { mutableStateOf(false) }
    LaunchedEffect(pictures, url, px, here) {
        if (!here) return@LaunchedEffect
        // While the window is being made wider or narrower, the one there is will do
        if (bitmap != null && pictures.ready(url, px) == null) delay(150)
        bitmap = pictures.bitmap(url, px) ?: return@LaunchedEffect
        if (lifecycle == null) return@LaunchedEffect
        pictures.play(url, px, seen = {
            combine(snapshotFlow { inWindow && !pictures.covered }, lifecycle.currentStateFlow) { seen, window ->
                seen && window.isAtLeast(Lifecycle.State.STARTED)
            }.first { it }
        }) { bitmap = it }
    }
    val drawn = bitmap
    val place = if (lifecycle == null) modifier else modifier.onGloballyPositioned { inWindow = !it.boundsInWindow().isEmpty }
    if (drawn == null) Box(place.background(look.rule.copy(alpha = 0.5f)).semantics { contentDescription = alt }.testTag("pictureComing"))
    else Image(drawn, alt, place.testTag("pictureDrawn"), contentScale = scale)
}

/** What a picture that can't be had or drawn leaves: its description, and the way to it in the browser. */
@Composable
private fun MissingPicture(image: ReaderBlock.Image, source: PictureSource, look: ReaderLook, open: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().box(look).padding(horizontal = look.ems(0.9f), vertical = look.ems(0.7f)).testTag("pictureMissing"),
    ) {
        Text(image.alt.ifBlank { "Picture" }, style = look.plain(0.85f, 1.4f, look.muted))
        // Where it leads, when it's a link of the post's own: the picture isn't there to be clicked
        val page = image.link?.takeIf(::isOpenableLink)
        if (page != null) LinkWords("Open its link", look) { open(page) }
        if (isOpenableLink(source.url)) LinkWords("Open image in browser", look) { open(source.url) }
    }
}

@Composable
private fun LinkWords(words: String, look: ReaderLook, onClick: () -> Unit) {
    Text(words, style = look.plain(0.85f, 1.4f, look.link).copy(fontWeight = FontWeight.Medium),
        modifier = Modifier.opens("") { onClick() }.padding(top = look.ems(0.3f)))
}

/**
 * The pictures inside [text], such as an emoji, or a formula sent as one, as content for `Text` in the order they
 * come. Null for one that isn't measured yet or can't be had, which shows as its description.
 */
@Composable
internal fun inlinePictures(text: RichText, look: ReaderLook, width: Dp, open: (String) -> Unit): List<InlineTextContent?> {
    val images = remember(text) { text.parts.mapNotNull { (it as? Inline.Picture)?.image } }
    if (images.isEmpty()) return emptyList()
    val pictures = LocalPostPictures.current
    return images.map { image ->
        val source = remember(image, pictures) { pictures.source(image) }
        LaunchedEffect(pictures, source) { pictures.find(source.url) }
        val state = pictures.state(source.url)
        val sized = image.width != null && image.height != null
        if (state == PictureState.Missing || (state == null && !sized)) return@map null
        val box = boxOf(image, source, width)
        val (w, h) = with(LocalDensity.current) { box.width.dp.toSp() to box.height.dp.toSp() }
        remember(image, source, box, look, open) {
            InlineTextContent(Placeholder(w, h, PlaceholderVerticalAlign.AboveBaseline)) {
                Box(Modifier.opens(image, open).testTag("inlinePicture")) { Picture(image, source, width, look) }
            }
        }
    }
}
