package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A bundled font and where its licence file is. */
data class BundledFont(val name: String, val use: String, val copyright: String, val licenceFile: String)

/** The fonts in the app's assets/fonts folder, each under the SIL Open Font License 1.1. */
val BUNDLED_FONTS = listOf(
    BundledFont("Literata", "Reader font",
        "Copyright 2017 The Literata Project Authors", "fonts/Literata-OFL.txt"),
    BundledFont("Source Sans 3", "Reader font",
        "Copyright 2010-2020 Adobe, with Reserved Font Name 'Source'", "fonts/SourceSans3-OFL.txt"),
    BundledFont("Atkinson Hyperlegible Next", "Reader font",
        "Copyright 2020-2024 The Atkinson Hyperlegible Next Project Authors", "fonts/AtkinsonHyperlegibleNext-OFL.txt"),
    BundledFont("Source Code Pro", "Code blocks in the reader",
        "Copyright 2010, 2012 Adobe Systems Incorporated, with Reserved Font Name 'Source'", "fonts/SourceCodePro-OFL.txt"),
)

/** Where thanks can go: the maintainer's GitHub Sponsors page. */
const val SPONSOR_URL = "https://github.com/sponsors/reo-sam"

/** Other people's work in Rex, and its licence. */
private val CREDITS = listOf(
    "Gruvbox colours" to "Pavel Pertsev's Gruvbox palette, MIT licence",
    "Readability4J" to "Full article extraction, Apache License 2.0",
    "jsoup" to "HTML cleaning, MIT licence",
    "AndroidSVG" to "SVG images in the image viewer on Android, Apache License 2.0",
    "JSVG" to "SVG images on Windows and Linux, MIT licence",
)

/** About: Rex's licence, the bundled fonts with their licences, and other credits. */
@Composable
fun AboutScreen(
    licenceText: (String) -> String?,
    openUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** This copy's version, as "0.6.0"; nothing is shown when empty. */
    version: String = "",
) {
    var open by remember { mutableStateOf<String?>(null) }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Rex", style = MaterialTheme.typography.titleLarge)
        if (version.isNotBlank()) {
            Text("Version $version", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("aboutVersion"))
        }
        Text("A calm feed reader that works on its own or with your Miniflux server. Free software under the GNU General Public License, version 3 or later.",
            style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { openUrl("https://github.com/reo-sam/rex-rss") }) { Text("Source code") }
        HorizontalDivider()
        Text("Support Rex", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text("Rex is free and always will be. If it's useful to you and you'd like to say thanks, you can sponsor it on GitHub, once or monthly. Nothing changes in the app either way.",
            style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { openUrl(SPONSOR_URL) }, modifier = Modifier.testTag("sponsor")) { Text("Sponsor on GitHub") }
        HorizontalDivider()
        Text("Fonts", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text("Bundled with Rex under the SIL Open Font License 1.1.", style = MaterialTheme.typography.bodySmall)
        BUNDLED_FONTS.forEach { font ->
            Column(Modifier.fillMaxWidth().testTag("font-credit-${font.name}"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(font.name, style = MaterialTheme.typography.bodyLarge)
                Text("${font.use}. ${font.copyright}.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                val text = licenceText(font.licenceFile)
                if (text != null) {
                    val shown = open == font.licenceFile
                    TextButton(onClick = { open = if (shown) null else font.licenceFile },
                        modifier = Modifier.testTag("licence-${font.name}")) {
                        Text(if (shown) "Hide licence" else "Show licence")
                    }
                    if (shown) {
                        SelectionContainer {
                            Text(text, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)
                        }
                    }
                }
            }
        }
        HorizontalDivider()
        Text("Also thanks to", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        CREDITS.forEach { (name, what) ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, style = MaterialTheme.typography.bodyLarge)
                Text(what, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
