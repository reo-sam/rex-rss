package io.github.reosam.rex.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** "Rex" with its crown, for the title bar of Home and Digest. The letters take the bar's text colour. */
@Composable
fun RexWordmark(crown: Color, modifier: Modifier = Modifier, height: Dp = 30.dp) {
    val letters = remember { WORDMARK_LETTERS.map { PathParser().parsePathString(it).toPath() } }
    val crownPaths = remember { WORDMARK_CROWN.map { PathParser().parsePathString(it).toPath() } }
    val ink = LocalContentColor.current
    Canvas(
        modifier.height(height).width(height * (WORDMARK_WIDTH / WORDMARK_HEIGHT))
            .semantics { contentDescription = "Rex" },
    ) {
        val s = size.height / WORDMARK_HEIGHT
        scale(s, s, pivot = Offset.Zero) {
            letters.forEach { drawPath(it, ink) }
            crownPaths.forEach { drawPath(it, crown) }
        }
    }
}
