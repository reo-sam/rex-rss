package io.github.reosam.rex.ui

import androidx.compose.runtime.Composable

/**
 * An image full screen on the reader's background ([background], a CSS colour), with pinch-to-zoom,
 * panning and double-tap zoom. Back or a tap on the image closes it. If the image can't be loaded it says so and offers
 * [onOpenInBrowser]. With [showReport] (debug builds) it lists what happened while loading, at the top.
 */
@Composable
expect fun ImageViewer(
    url: String,
    baseUrl: String,
    background: String,
    onDismiss: () -> Unit,
    onOpenInBrowser: (String) -> Unit = {},
    showReport: Boolean = false,
)
