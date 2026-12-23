package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.CopyState
import io.github.reosam.rex.data.ImportPreview
import io.github.reosam.rex.data.SettingsFileException
import io.github.reosam.rex.data.SharingTrouble
import io.github.reosam.rex.data.WeeklyCopy
import io.github.reosam.rex.data.agoInWords
import io.github.reosam.rex.data.daysAgo
import io.github.reosam.rex.data.localDate

/**
 * Settings → Move or back up: export this device's settings to a JSON file, or import one. Importing
 * shows what would change and asks first. [onImported] lets the screen pick up the new values.
 */
@Composable
fun SettingsTransferSection(rex: RexApp, platform: RexPlatform, onImported: () -> Unit, onSubscribed: () -> Unit = {}) {
    var message by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<ImportPreview?>(null) }
    var subscribeMissing by remember { mutableStateOf(true) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Move or back up", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text(
            if (rex.isPhoneOnly) {
                "A file with the blogs you subscribe to, your levels, each blog's choices, text and theme, " +
                    "and the posts you've opened in Rex."
            } else {
                "A file with your levels, each blog's choices, text and theme, and the posts you've opened in Rex. " +
                    "It never holds your key, and nothing in it goes to Miniflux."
            },
            style = MaterialTheme.typography.bodySmall,
        )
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
                            subscribeMissing = true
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
        platform.weeklyCopy?.let { WeeklyCopySwitch(rex, it) }
    }
    pending?.let { p ->
        val (y, m, d) = localDate(p.file.exportedAt, null)
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Import settings?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(buildString {
                    append("From a file saved on $d ${MONTHS[m - 1]} $y. ")
                    append(when (p.blogsFound) {
                        0 -> "None of its blogs are subscribed here, so only text, theme and posts per blog change."
                        1 -> "1 of its blogs is subscribed here and takes its level and choices."
                        else -> "${p.blogsFound} of its blogs are subscribed here and take their levels and choices."
                    })
                    append(" Text, theme and posts per blog are replaced. Blogs not in the file keep theirs.")
                    if (p.rulesToAdd > 0) append(if (p.rulesToAdd == 1) " 1 rule is added; rules here stay."
                        else " ${p.rulesToAdd} rules are added; rules here stay.")
                }, modifier = Modifier.testTag("importSummary"))
                val missing = p.toSubscribe.size
                if (missing > 0) {
                    Row(
                        Modifier.fillMaxWidth().toggleable(subscribeMissing, role = Role.Checkbox) { subscribeMissing = it }
                            .testTag("subscribeMissing"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = subscribeMissing, onCheckedChange = null)
                        Text(if (missing == 1) "Also subscribe to the 1 blog in the file that this ${platform.deviceName} lacks"
                            else "Also subscribe to the $missing blogs in the file that this ${platform.deviceName} lacks")
                    }
                }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val r = rex.importSettings(p, subscribeMissing)
                    pending = null
                    message = buildString {
                        if (r.subscribed > 0) append(if (r.subscribed == 1) "Subscribed to 1 blog. " else "Subscribed to ${r.subscribed} blogs. ")
                        append(if (r.blogsApplied == 1) "Imported settings for 1 blog." else "Imported settings for ${r.blogsApplied} blogs.")
                        if (r.blogsMissing > 0) append(if (r.blogsMissing == 1) " 1 blog in the file isn't subscribed here." else " ${r.blogsMissing} blogs in the file aren't subscribed here.")
                        if (r.rulesAdded > 0) append(if (r.rulesAdded == 1) " Added 1 rule." else " Added ${r.rulesAdded} rules.")
                    }
                    onImported()
                    if (r.subscribed > 0) onSubscribed()
                }, modifier = Modifier.testTag("confirmImport")) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
    }
}

/** "Keep a weekly copy": the switch, and under it when the last copy was made, or that it couldn't be. */
@Composable
private fun WeeklyCopySwitch(rex: RexApp, copies: WeeklyCopyControls) {
    val state by rex.weeklyCopy.state.collectAsState()
    val s = state
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = s != null, role = Role.Switch) { on -> if (on) copies.start() else copies.stop() }
            .padding(vertical = 4.dp)
            .testTag("weeklyCopy"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Keep a weekly copy", style = MaterialTheme.typography.bodyLarge)
            Text(
                "The same settings file, saved by itself once a week as ${WeeklyCopy.FILE_NAME} in " +
                    (s?.folderName?.ifEmpty { null } ?: copies.where) + ". The copy before it is kept too.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Switch(checked = s != null, onCheckedChange = null)
    }
    if (s != null) {
        val last = s.last?.let { "Last copy: ${daysAgo(rex.now(), it, null)}" }
        if (s.failed) {
            Text(
                "Rex couldn't write the copy." + (last?.let { " $it." } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("weeklyCopyStatus"),
            )
            OutlinedButton(onClick = { copies.start() }, modifier = Modifier.testTag("weeklyCopyAgain")) {
                Text(if (copies.choosesFolder) "Choose the folder again" else "Try again")
            }
        } else {
            Text(last ?: "Writing the first copy", style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("weeklyCopyStatus"))
        }
        SharingSwitch(rex, copies, s)
    }
}

/** "Share levels and rules through this folder", under the copy's switch, and how it stands. */
@Composable
private fun SharingSwitch(rex: RexApp, copies: WeeklyCopyControls, s: CopyState) {
    val sharing = s.sharing
    Row(
        Modifier.fillMaxWidth()
            .toggleable(value = sharing != null, role = Role.Switch) { on -> if (on) copies.startSharing() else copies.stopSharing() }
            .padding(vertical = 4.dp)
            .testTag("shareSettings"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Share levels and rules through this folder", style = MaterialTheme.typography.bodyLarge)
            Text(
                "Your other devices that share through the same folder get the same levels, rules, Not for me, " +
                    "theme, posts per blog, level for new blogs and Digest timing" +
                    (if (rex.isPhoneOnly) ", and follow the same blogs" else "") +
                    "; the later change wins. " + copies.sharedThrough,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Switch(checked = sharing != null, onCheckedChange = null)
    }
    if (sharing == null) return
    val now = rex.now()
    val said = listOfNotNull(
        when (sharing.trouble) {
            SharingTrouble.Folder -> "Rex can't use the folder just now."
            SharingTrouble.Damaged -> "Rex can't read a file in the folder. It may still be arriving; Rex tries again."
            SharingTrouble.Newer -> "A file in the folder is from a newer Rex. Update Rex here to go on sharing."
            null -> null
        },
        sharing.last?.let { "Shared ${agoInWords(now, it)}." } ?: if (sharing.trouble == null) "Sharing for the first time." else null,
        sharing.taken?.let { "Changes from another device taken ${agoInWords(now, it)}." },
    )
    Text(said.joinToString(" "), style = MaterialTheme.typography.bodySmall,
        color = if (sharing.trouble == null) Color.Unspecified else MaterialTheme.colorScheme.error,
        modifier = Modifier.testTag("sharingStatus"))
    if (sharing.trouble == SharingTrouble.Folder && !s.failed) {
        OutlinedButton(onClick = { copies.start() }, modifier = Modifier.testTag("sharingAgain")) { Text("Choose the folder again") }
    }
}

private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August",
    "September", "October", "November", "December")
