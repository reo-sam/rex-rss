package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.article.PostNote
import io.github.reosam.rex.article.readerBlocks

/** A footnote on the desktop: drawn from its blocks, as the post is. */
@Composable
actual fun NoteBody(note: PostNote, html: String, baseUrl: String, background: Color, onLink: (String) -> Unit, modifier: Modifier) {
    val colors = LocalRexPalette.current.reader
    val text = LocalReaderText.current
    val look = remember(colors, text) { ReaderLook(colors, text) }
    val blocks = remember(note) { readerBlocks(note.html, baseUrl) }
    BoxWithConstraints(modifier) {
        val width = maxWidth - 40.dp
        CompositionLocalProvider(LocalPostPictures provides rememberPostPictures(baseUrl, look, note), LocalBoxes provides remember(note) { Boxes() }) { SelectionContainer {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp).testTag("noteText")) {
                Text("Note ${note.label}", style = look.plain(0.8f, 1.4f, look.muted), modifier = Modifier.padding(bottom = look.ems(0.5f)))
                BlockColumn(blocks, look, width, onLink)
            }
        } }
    }
}
