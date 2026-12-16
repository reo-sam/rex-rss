package io.github.reosam.rex.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** One block of the manual: a heading (level 1 to 3), a paragraph, or a bullet. */
sealed interface ManualBlock {
    data class Heading(val level: Int, val text: String) : ManualBlock
    data class Paragraph(val text: String) : ManualBlock
    data class Bullet(val text: String) : ManualBlock
}

/**
 * The plain Markdown the manual uses: #, ## and ### headings, "- " bullets, and paragraphs, which may wrap
 * over several lines. Inline **bold** is kept in the text and styled by [inlineMarkdown].
 */
fun parseManual(markdown: String): List<ManualBlock> {
    val blocks = mutableListOf<ManualBlock>()
    val para = StringBuilder()
    fun flush() {
        if (para.isNotBlank()) blocks += ManualBlock.Paragraph(para.toString().trim())
        para.clear()
    }
    for (raw in markdown.lines()) {
        val line = raw.trimEnd()
        val heading = Regex("^(#{1,3}) +(.*)$").find(line)
        when {
            line.isBlank() -> flush()
            heading != null -> { flush(); blocks += ManualBlock.Heading(heading.groupValues[1].length, heading.groupValues[2]) }
            line.startsWith("- ") -> { flush(); blocks += ManualBlock.Bullet(line.removePrefix("- ").trim()) }
            blocks.lastOrNull() is ManualBlock.Bullet && para.isEmpty() && raw.startsWith("  ") -> {
                val last = blocks.removeAt(blocks.lastIndex) as ManualBlock.Bullet
                blocks += ManualBlock.Bullet(last.text + " " + line.trim())
            }
            else -> { if (para.isNotEmpty()) para.append(' '); para.append(line.trim()) }
        }
    }
    flush()
    return blocks
}

/** Text with each **bold** run in bold and the asterisks removed. */
fun inlineMarkdown(text: String): AnnotatedString = buildAnnotatedString {
    val parts = text.split("**")
    parts.forEachIndexed { i, part ->
        // An unmatched final ** stays as written
        if (i % 2 == 1 && i < parts.lastIndex) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(part) }
        else { if (i % 2 == 1) append("**"); append(part) }
    }
}

/** Help: the manual from docs/MANUAL.md, with its sections listed first so a tap jumps to one. */
@Composable
fun HelpScreen(modifier: Modifier = Modifier, markdown: String = MANUAL_MARKDOWN) {
    val blocks = remember(markdown) { parseManual(markdown) }
    val sections = remember(blocks) { blocks.filterIsInstance<ManualBlock.Heading>().filter { it.level == 2 } }
    val tops = remember(blocks) { mutableMapOf<String, Int>() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    SelectionContainer {
        Column(
            modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 12.dp).testTag("help"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            blocks.forEachIndexed { index, block ->
                when (block) {
                    is ManualBlock.Heading -> {
                        val style = when (block.level) {
                            1 -> MaterialTheme.typography.headlineSmall
                            2 -> MaterialTheme.typography.titleLarge
                            else -> MaterialTheme.typography.titleMedium
                        }
                        if (block.level == 2) HorizontalDivider(Modifier.padding(top = 8.dp))
                        Text(block.text, style = style,
                            modifier = Modifier.onGloballyPositioned { tops[block.text] = it.positionInParent().y.toInt() })
                    }
                    is ManualBlock.Paragraph -> Text(inlineMarkdown(block.text), style = MaterialTheme.typography.bodyLarge)
                    is ManualBlock.Bullet -> Row(Modifier.fillMaxWidth()) {
                        Text("•", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.width(18.dp))
                        Text(inlineMarkdown(block.text), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                // After the opening paragraphs, before the first section: the contents
                if (index == 1 && sections.isNotEmpty()) {
                    Text("Contents", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                    sections.forEach { s ->
                        Text(s.text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.fillMaxWidth().clickable {
                                tops[s.text]?.let { y -> scope.launch { scroll.animateScrollTo(y) } }
                            }.padding(vertical = 6.dp).testTag("helpContents-${s.text}"))
                    }
                }
            }
        }
    }
}
