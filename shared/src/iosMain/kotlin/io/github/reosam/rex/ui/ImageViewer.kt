package io.github.reosam.rex.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** iPhone until the reader comes (M6 Part 4): images open in the browser. A tap elsewhere closes it. */
@Composable
actual fun ImageViewer(
    url: String,
    baseUrl: String,
    background: String,
    onDismiss: () -> Unit,
    onOpenInBrowser: (String) -> Unit,
    showReport: Boolean,
) {
    Column(
        Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onDismiss).padding(24.dp)
            .testTag("imageViewer"),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Rex on iPhone opens images in the browser for now.", color = Color.White)
        Button(onClick = { onOpenInBrowser(url) }) { Text("Open in browser") }
    }
}
