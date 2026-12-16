package io.github.reosam.rex.ui

import androidx.compose.runtime.Composable

/** The address a tap on the image in the viewer goes to; the viewer closes on it. */
internal const val CLOSE_VIEWER = "rex-close:"

/**
 * The page the viewer shows: only the image, on black, fitted to the screen at first. Zooming and panning
 * are the WebView's own, so no script is needed; a tap on the image follows its link, which closes.
 */
internal fun imageViewerHtml(url: String): String {
    val src = url.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")
    return """<!DOCTYPE html><html><head><meta charset="utf-8">""" +
        """<meta name="viewport" content="width=device-width, initial-scale=1, minimum-scale=1, maximum-scale=10, user-scalable=yes">""" +
        """<style>html,body{margin:0;height:100%;background:#000}""" +
        """body{display:flex;align-items:center;justify-content:center}""" +
        """a{display:flex;align-items:center;justify-content:center;width:100%;height:100%;-webkit-tap-highlight-color:transparent}""" +
        """img{max-width:100%;max-height:100%;object-fit:contain}</style></head>""" +
        """<body><a href="$CLOSE_VIEWER"><img src="$src" alt=""></a></body></html>"""
}

/** An image full screen on black, with pinch-to-zoom and panning. Back or a tap on the image closes it. */
@Composable
expect fun ImageViewer(url: String, baseUrl: String, onDismiss: () -> Unit)
