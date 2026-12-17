package io.github.reosam.rex.ui

import androidx.compose.runtime.Composable

/** The address a tap on the image in the viewer goes to; the viewer closes on it. */
internal const val CLOSE_VIEWER = "rex-close:"

/**
 * The page the viewer shows: only the image, fitted whole to the screen at first. Zooming and panning are
 * the WebView's own, so no script is needed; a tap on the image follows its link, which closes.
 *
 * The image's box is the whole screen and `object-fit: contain` fits the picture inside it. That gives an
 * SVG with no size of its own (charts often have only a viewBox) a size; in a centring flex box it would
 * collapse to nothing. The background is the reader's own, not black: many charts are dark lines on a
 * transparent background and would vanish on black, while on the reader's background they look as they
 * did in the post.
 */
internal fun imageViewerHtml(url: String, background: String = "#000"): String {
    val src = url.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")
    val bg = background.filter { it.isLetterOrDigit() || it == '#' }
    return """<!DOCTYPE html><html><head><meta charset="utf-8">""" +
        """<meta name="viewport" content="width=device-width, initial-scale=1, minimum-scale=1, maximum-scale=10, user-scalable=yes">""" +
        """<style>html,body{margin:0;width:100%;height:100%;background:$bg}""" +
        """a{display:block;width:100%;height:100%;-webkit-tap-highlight-color:transparent}""" +
        """img{display:block;width:100%;height:100%;object-fit:contain}</style></head>""" +
        """<body><a href="$CLOSE_VIEWER"><img src="$src" alt=""></a></body></html>"""
}

/**
 * An image full screen on the reader's background ([background], a CSS colour), with pinch-to-zoom and
 * panning. Back or a tap on the image closes it. If the image can't be loaded it says so and offers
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
