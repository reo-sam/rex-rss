package io.github.reosam.rex.ui

import io.github.reosam.rex.data.DigestPeriod
import io.github.reosam.rex.data.Level
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.SyncStatus
import io.github.reosam.rex.data.ageLabel

@Composable
fun SettingsScreen(
    /** Phone-only mode: no server or key; "Start over" in place of "Sign out". */
    phoneOnly: Boolean = false,
    /** "phone", or "computer" on the desktop, for "On this phone". */
    deviceName: String = "phone",
    serverUrl: String,
    username: String,
    postsPerBlog: Int,
    onPostsPerBlog: (Int) -> Unit,
    newBlogLevel: Level = Level.Shelf,
    onNewBlogLevel: (Level) -> Unit = {},
    digestPeriod: DigestPeriod = DigestPeriod.Weekly,
    onDigestPeriod: (DigestPeriod) -> Unit = {},
    lastSync: Long?,
    now: Long,
    status: SyncStatus,
    onSyncNow: () -> Unit,
    onChangeServer: () -> Unit,
    onSignOut: () -> Unit,
    onCrashReports: () -> Unit = {},
    /** Settings → Filters, every rule; null hides it. */
    onFilters: (() -> Unit)? = null,
    theme: ThemeChoice = ThemeChoice.System,
    onTheme: (ThemeChoice) -> Unit = {},
    onAbout: () -> Unit = {},
    onHelp: () -> Unit = {},
    /** Phone-only mode: whether blogs are fetched on mobile data; null (and hidden) with Miniflux. */
    fetchOnMobileData: Boolean? = null,
    onFetchOnMobileData: (Boolean) -> Unit = {},
    /** Add a blog, and Import OPML in phone-only mode, at the top. */
    blogs: (@Composable () -> Unit)? = null,
    /** Settings → Listening, where the platform reads aloud (Android). */
    listening: (@Composable () -> Unit)? = null,
    /** Export and import of settings, where the platform can save and open files. */
    transfer: (@Composable () -> Unit)? = null,
    /** Saves the settings file before signing out or starting over; null where files can't be saved. */
    onExportFirst: (((Boolean) -> Unit) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var confirmSignOut by remember { mutableStateOf(false) }
    var exported by remember { mutableStateOf(false) }
    val leave = if (phoneOnly) "Start over" else "Sign out"
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (blogs != null) {
            blogs()
            HorizontalDivider()
        }
        Section("Mode") {
            if (phoneOnly) {
                Text("On this $deviceName", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("mode"))
                Text("Rex fetches every blog itself, with no server. Each blog's server sees this device's internet address.",
                    style = MaterialTheme.typography.bodySmall)
            } else {
                Text("Miniflux", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("mode"))
                Text(serverUrl, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("serverUrl"))
                if (username.isNotEmpty()) Text("Signed in as $username", style = MaterialTheme.typography.bodySmall)
                if (needsUnencryptedWarning(serverUrl)) {
                    Text("This address isn't encrypted.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton(onClick = onChangeServer, modifier = Modifier.testTag("changeServer")) { Text("Change server or key") }
            }
        }
        HorizontalDivider()
        Section("Posts per blog on Home") {
            SingleChoiceSegmentedButtonRow(Modifier.testTag("postsPerBlog")) {
                listOf(2, 3).forEachIndexed { i, n ->
                    SegmentedButton(
                        selected = postsPerBlog == n,
                        onClick = { onPostsPerBlog(n) },
                        shape = SegmentedButtonDefaults.itemShape(i, 2),
                    ) { Text("$n") }
                }
            }
        }
        HorizontalDivider()
        Section("New blogs start on") {
            Text("Applies to blogs you subscribe to from now on. Quiet keeps them on their own pages until you move them.",
                style = MaterialTheme.typography.bodySmall)
            SingleChoiceSegmentedButtonRow(Modifier.testTag("newBlogLevel")) {
                Level.entries.forEachIndexed { i, level ->
                    SegmentedButton(
                        selected = newBlogLevel == level,
                        onClick = { onNewBlogLevel(level) },
                        shape = SegmentedButtonDefaults.itemShape(i, Level.entries.size),
                        modifier = Modifier.testTag("newBlogLevel-${level.name}"),
                    ) { Text(level.label, maxLines = 1) }
                }
            }
        }
        HorizontalDivider()
        Section("Digest comes out") {
            SingleChoiceSegmentedButtonRow(Modifier.testTag("digestPeriod")) {
                DigestPeriod.entries.forEachIndexed { i, period ->
                    SegmentedButton(
                        selected = digestPeriod == period,
                        onClick = { onDigestPeriod(period) },
                        shape = SegmentedButtonDefaults.itemShape(i, DigestPeriod.entries.size),
                        modifier = Modifier.testTag("digestPeriod-${period.key}"),
                    ) {
                        Text(when (period) {
                            DigestPeriod.Weekly -> "Weekly"
                            DigestPeriod.Fortnightly -> "2 weeks"
                            DigestPeriod.Monthly -> "Monthly"
                        }, maxLines = 1)
                    }
                }
            }
        }
        HorizontalDivider()
        if (onFilters != null) {
            Section("Filters") {
                Text("Rules that hide posts, every blog's first. Hidden posts stay on their blog's page.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onFilters, modifier = Modifier.testTag("filtersButton")) { Text("Filters") }
            }
            HorizontalDivider()
        }
        Section("Theme") {
            Text("For every screen, the reader and the status bar. Also in the reader's Aa sheet.",
                style = MaterialTheme.typography.bodySmall)
            ThemePicker(theme, onTheme)
        }
        HorizontalDivider()
        listening?.let {
            it()
            HorizontalDivider()
        }
        Section("Sync") {
            val last = when {
                status.running -> "Syncing now"
                lastSync == null -> "Not synced yet"
                else -> "Last synced ${ageLabel(now, lastSync)} ago"
            }
            Text(last, modifier = Modifier.testTag("lastSync"))
            status.lastError?.let {
                Text("Last attempt failed: $it", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
            OutlinedButton(onClick = onSyncNow, enabled = !status.running) { Text("Sync now") }
            if (fetchOnMobileData != null) {
                Row(
                    Modifier.fillMaxWidth()
                        .toggleable(value = fetchOnMobileData, role = Role.Switch) { onFetchOnMobileData(it) }
                        .padding(vertical = 4.dp)
                        .testTag("fetchOnMobileData"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Fetch on mobile data", style = MaterialTheme.typography.bodyLarge)
                        Text("Off: blogs are fetched only on Wi-Fi.", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = fetchOnMobileData, onCheckedChange = null)
                }
            }
        }
        HorizontalDivider()
        Section("Crash reports") {
            Text("Kept on this device; nothing is sent unless you share a report.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onCrashReports, modifier = Modifier.testTag("crashReportsButton")) {
                Text("Crash reports")
            }
        }
        HorizontalDivider()
        transfer?.let {
            it()
            HorizontalDivider()
        }
        Section("Help") {
            Text("What every screen and option does, and why Rex works the way it does.",
                style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onHelp, modifier = Modifier.testTag("helpButton")) { Text("Read the manual") }
        }
        HorizontalDivider()
        Section("About") {
            OutlinedButton(onClick = onAbout, modifier = Modifier.testTag("aboutButton")) { Text("About Rex and its fonts") }
        }
        HorizontalDivider()

        Section(leave) {
            Text(
                if (phoneOnly) "Deletes every blog and post on this device and goes back to the first screen."
                else "Removes the server, the key and every post stored on this device, and goes back to the first screen.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = { confirmSignOut = true; exported = false }, modifier = Modifier.testTag("signOut")) {
                Text(leave)
            }
        }
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("$leave?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (phoneOnly) {
                            "Rex deletes from this device the blogs you subscribe to, their posts, your levels, each " +
                                "blog's choices, reading positions and the posts you've opened. The settings file keeps " +
                                "your subscriptions, levels and choices, to set Rex up again here or on another device."
                        } else {
                            "Rex forgets the server and key and deletes from this device its copy of your posts, your " +
                                "levels, each blog's choices, reading positions and the posts you've opened. Nothing " +
                                "changes on the server. The settings file keeps your subscriptions, levels and choices, " +
                                "to set Rex up again with Miniflux or on this phone alone."
                        },
                        modifier = Modifier.testTag("signOutText"),
                    )
                    if (onExportFirst != null) {
                        OutlinedButton(
                            onClick = { onExportFirst { exported = it } },
                            modifier = Modifier.testTag("exportFirst"),
                        ) { Text(if (exported) "Settings exported" else "Export settings first") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { confirmSignOut = false; onSignOut() }, modifier = Modifier.testTag("confirmSignOut")) {
                    Text(leave)
                }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        content()
    }
}
