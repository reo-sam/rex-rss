package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.local.OpmlException

/**
 * Settings → Blogs: Add a blog, and in phone-only mode Import OPML where files can be opened (with Miniflux,
 * the server imports OPML).
 */
@Composable
fun BlogsSection(rex: RexApp, platform: RexPlatform, onAddBlog: () -> Unit, onImported: () -> Unit) {
    var message by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Blogs", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onAddBlog, modifier = Modifier.testTag("addBlog")) { Text("Add a blog") }
            if (rex.isPhoneOnly && platform.canUseFiles) {
                OutlinedButton(
                    onClick = {
                        message = null
                        platform.openFile(FileKind.Opml) { text ->
                            if (text == null) return@openFile
                            message = try {
                                importMessage(rex.importOpml(text)).also { onImported() }
                            } catch (e: OpmlException) {
                                e.message
                            }
                        }
                    },
                    modifier = Modifier.testTag("importOpml"),
                ) { Text("Import OPML") }
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("opmlMessage")) }
    }
}

/** "Added 41 blogs. 2 were already subscribed." */
fun importMessage(r: RexApp.OpmlImport): String = buildString {
    append(if (r.added == 1) "Added 1 blog." else "Added ${r.added} blogs.")
    if (r.skipped > 0) append(if (r.skipped == 1) " 1 was already subscribed." else " ${r.skipped} were already subscribed.")
    if (r.added > 0) append(" Their posts arrive as they're fetched.")
}
