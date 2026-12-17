package io.github.reosam.rex.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag

/** The desktop has no reader yet: a stand-in that names the image, so the way there can be tested. */
@Composable
actual fun ImageViewer(
    url: String,
    baseUrl: String,
    background: String,
    onDismiss: () -> Unit,
    onOpenInBrowser: (String) -> Unit,
    showReport: Boolean,
) {
    Box(
        Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onDismiss).testTag("imageViewer"),
        contentAlignment = Alignment.Center,
    ) {
        Text(url, color = Color.White)
    }
}
