package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fleeksoft.ksoup.Ksoup

/** iPhone until the reader comes (M6 Part 4): the note as plain text. */
@Composable
actual fun NoteBody(html: String, baseUrl: String, background: Color, onLink: (String) -> Unit, modifier: Modifier) {
    val text = remember(html) { Ksoup.parse(html).body().text() }
    Text(text, modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("noteText"))
}
