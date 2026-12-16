package io.github.reosam.rex.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.data.CrashReport
import io.github.reosam.rex.data.CrashReports
import kotlin.time.Instant

/** Thrown by "Crash now" in debug builds, to check the crash log end to end. */
class TestCrash : RuntimeException("Crash now, from Settings")

/**
 * Settings → Crash reports: the saved crashes, newest first. Each opens to its full text and can be
 * shared as plain text; Delete all empties the list. Nothing is sent anywhere unless shared.
 */
@Composable
fun CrashReportsScreen(
    reports: CrashReports,
    onShare: (subject: String, text: String) -> Unit,
    debugBuild: Boolean,
    modifier: Modifier = Modifier,
) {
    var list by remember { mutableStateOf(reports.list()) }
    var open by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    LazyColumn(modifier.fillMaxSize().testTag("crashReports")) {
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Reports stay on this device. Each holds the time, the app and Android versions, the device " +
                        "model and where in the code the crash happened; never posts, links, blogs, the server or the key.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (list.isEmpty()) {
                    Text("No crash reports.", modifier = Modifier.testTag("noCrashReports"))
                } else {
                    OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.testTag("deleteAllCrashes")) {
                        Text("Delete all")
                    }
                }
            }
            HorizontalDivider()
        }
        items(list, key = { it.id }) { report ->
            CrashRow(
                report = report,
                expanded = open == report.id,
                onToggle = { open = if (open == report.id) null else report.id },
                onShare = { onShare("Rex crash report ${timeLabel(report.time)}", report.text) },
            )
            HorizontalDivider()
        }
        if (debugBuild) {
            item {
                // Debug builds only: a real uncaught exception, to check the log on the phone
                TextButton(
                    onClick = { throw TestCrash() },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp).testTag("crashNow"),
                ) { Text("Crash now (debug build)") }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete all crash reports?") },
            confirmButton = {
                TextButton(
                    onClick = { reports.deleteAll(); list = reports.list(); confirmDelete = false },
                    modifier = Modifier.testTag("confirmDeleteCrashes"),
                ) { Text("Delete all") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CrashRow(report: CrashReport, expanded: Boolean, onToggle: () -> Unit, onShare: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 20.dp, vertical = 12.dp)
            .testTag("crash-${report.id}"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(timeLabel(report.time), style = MaterialTheme.typography.bodyLarge)
                Text(report.summary.substringAfterLast('.'), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onShare, modifier = Modifier.testTag("shareCrash-${report.id}")) { Text("Share") }
        }
        if (expanded) {
            SelectionContainer {
                Text(
                    report.text,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    softWrap = false,
                    modifier = Modifier.horizontalScroll(rememberScrollState()).testTag("crashText"),
                )
            }
        }
    }
}

/** "2026-12-16 11:42 UTC": the report's own time, in the form it is written in the report. */
private fun timeLabel(time: Long): String {
    val iso = Instant.fromEpochMilliseconds(time).toString()
    return iso.take(10) + " " + iso.drop(11).take(5) + " UTC"
}
