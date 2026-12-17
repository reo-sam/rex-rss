package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.ImportPreview
import io.github.reosam.rex.data.SettingsFileException
import io.github.reosam.rex.data.localDate

/**
 * Settings → Move or back up: export this device's settings to a JSON file, or import one. Importing
 * shows what would change and asks first. [onImported] lets the screen pick up the new values.
 */
@Composable
fun SettingsTransferSection(rex: RexApp, platform: RexPlatform, onImported: () -> Unit) {
    var message by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<ImportPreview?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Move or back up", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text("A file with your levels, each blog's choices, text and theme, and the posts you've opened in Rex. " +
            "It never holds your key, and nothing in it goes to Miniflux.",
            style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    message = null
                    platform.saveFile(rex.settingsFileName(), rex.exportSettings()) { saved ->
                        message = if (saved) "Settings exported." else null
                    }
                },
                modifier = Modifier.testTag("exportSettings"),
            ) { Text("Export") }
            OutlinedButton(
                onClick = {
                    message = null
                    platform.openFile(FileKind.Settings) { text ->
                        if (text == null) return@openFile
                        try {
                            pending = rex.previewSettings(text)
                        } catch (e: SettingsFileException) {
                            message = e.message
                        }
                    }
                },
                modifier = Modifier.testTag("importSettings"),
            ) { Text("Import") }
        }
        OutlinedButton(
            onClick = {
                message = null
                platform.saveFile(rex.opmlFileName(), rex.exportOpml(), FileKind.Opml) { saved ->
                    message = if (saved) "Subscriptions exported." else null
                }
            },
            modifier = Modifier.testTag("exportOpml"),
        ) { Text("Export subscriptions") }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("transferMessage")) }
    }
    pending?.let { p ->
        val (y, m, d) = localDate(p.file.exportedAt, null)
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Import settings?") },
            text = {
                Text(buildString {
                    append("From a file saved on $d ${MONTHS[m - 1]} $y. ")
                    append(when (p.blogsFound) {
                        0 -> "None of its blogs are subscribed here, so only text, theme and posts per blog change."
                        1 -> "1 of its blogs is subscribed here and takes its level and choices."
                        else -> "${p.blogsFound} of its blogs are subscribed here and take their levels and choices."
                    })
                    append(" Text, theme and posts per blog are replaced. Blogs not in the file keep theirs.")
                }, modifier = Modifier.testTag("importSummary"))
            },
            confirmButton = {
                TextButton(onClick = {
                    val r = rex.importSettings(p)
                    pending = null
                    message = buildString {
                        append(if (r.blogsApplied == 1) "Imported settings for 1 blog." else "Imported settings for ${r.blogsApplied} blogs.")
                        if (r.blogsMissing > 0) append(if (r.blogsMissing == 1) " 1 blog in the file isn't subscribed here." else " ${r.blogsMissing} blogs in the file aren't subscribed here.")
                    }
                    onImported()
                }, modifier = Modifier.testTag("confirmImport")) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
    }
}

private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August",
    "September", "October", "November", "December")
