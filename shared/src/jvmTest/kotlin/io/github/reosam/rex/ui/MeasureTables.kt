package io.github.reosam.rex.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import io.github.reosam.rex.article.ReaderBlock

/** How the desktop lays out one table of a post in the reader's full width; [problem] never holds the post's words. */
class MeasuredTable(val parts: Int, val wide: Boolean, val problem: String?)

/** The resolver a scene has: outside one, Compose's text isn't set up. */
private val fonts: FontFamily.Resolver by lazy {
    var found: FontFamily.Resolver? = null
    val scene = ImageComposeScene(10, 10, Density(1f)) { found = LocalFontFamilyResolver.current }
    try { scene.render() } finally { scene.close() }
    found!!
}

/** The tables among [blocks], as the desktop's reader would draw them. For the tests over real posts. */
fun measureTables(blocks: List<ReaderBlock>): List<MeasuredTable> {
    val look = ReaderLook(LightReaderColors, TextOptions())
    return readerLines(blocks).filter { it.table != null }.groupBy { it.table!!.frame }.map { (frame, lines) ->
        val widths = frame.widths(look, READER_COLUMN, Density(1f), fonts)
        val rows = lines.sumOf { (it.block as ReaderBlock.Table).rows.size }
        val problem = when {
            rows != frame.rows -> "has ${frame.rows} rows and shows $rows"
            widths.size != frame.grid.columns || widths.any { !it.isFinite() || it <= 0f } -> "has a column of no width"
            else -> null
        }
        MeasuredTable(lines.size, widths.sum() > READER_COLUMN.value + 0.5f, problem)
    }
}
