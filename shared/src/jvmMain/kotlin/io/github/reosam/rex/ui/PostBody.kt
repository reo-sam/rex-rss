package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Desktop in M1: title and byline, and the post opens in the browser. */
@Composable
actual fun PostBody(state: PostBodyState, html: String, background: Color, modifier: Modifier) {
    Column(modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(state.post.title, style = MaterialTheme.typography.headlineSmall)
        Text(bylineFor(state.post), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("The desktop app opens posts in your browser for now.", style = MaterialTheme.typography.bodyMedium)
        Button(onClick = { state.openLink(state.post.url) }, enabled = state.post.url.isNotBlank(),
            modifier = Modifier.testTag("openInBrowser")) { Text("Open in browser") }
    }
}

/** The desktop reader shows no page: no paragraph marks. */
internal actual val readerFindsParagraphMarks: Boolean = false
