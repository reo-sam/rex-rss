package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.article.PostNote

/**
 * A footnote in a sheet over the post, laid out like the reader. Swiping down, Back or a tap outside
 * closes it, and the post under it doesn't move. Links in the note go to [onLink], as in the reader.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteSheet(
    note: PostNote,
    html: String,
    baseUrl: String,
    background: Color,
    onLink: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = background,
        modifier = Modifier.testTag("noteSheet"),
    ) {
        NoteBody(note, html, baseUrl, background, onLink,
            Modifier.fillMaxWidth().heightIn(min = 48.dp, max = 520.dp).navigationBarsPadding())
    }
}

/** The note's page: the reader's stylesheet, with "Note 1" above the text and less space around it. */
fun noteHtml(note: PostNote, colors: ReaderColors, text: TextOptions): String = """
    <!DOCTYPE html>
    <html><head><meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <style>${readerCss(colors, text)}
    body { padding: 0 20px 20px; }
    .rex-note-label { margin: 0 0 .6em; }
    main > :last-child { margin-bottom: 0; }
    </style></head>
    <body><main>
    <div class="rex-byline rex-note-label">Note ${escapeHtml(note.label)}</div>
""".trimIndent() + "\n" + note.html + "\n</main></body></html>"

/** The note's text: [html] in a small web view with JavaScript off on the phones, [note] drawn from its blocks on the desktop. */
@Composable
expect fun NoteBody(note: PostNote, html: String, baseUrl: String, background: Color, onLink: (String) -> Unit, modifier: Modifier = Modifier)
