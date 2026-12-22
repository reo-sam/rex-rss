package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.data.Level
import io.github.reosam.rex.local.OpmlException
import io.github.reosam.rex.local.parseOpml

/** How "Start on this phone" begins: with an OPML file's blogs, or by adding one blog. */
sealed interface PhoneStart {
    data class Opml(val text: String) : PhoneStart
    /** A Rex settings file: its blogs, levels and choices, from this device or another. */
    data class Settings(val text: String) : PhoneStart
    data object AddBlog : PhoneStart
}

/** Said on the first screen and in the manual. */
fun privacyNote(device: String = "phone") = "With Miniflux, only your server fetches the blogs. On this $device, " +
    "the $device fetches every blog itself, so each blog's server sees your $device's internet address."

/** What each level means, for the first screen's choice. */
fun levelMeaning(level: Level): String = when (level) {
    Level.Front -> "Pinned at the top of Home."
    Level.Shelf -> "On Home, newest first."
    Level.Digest -> "Off Home, collected into the Digest."
    Level.Quiet -> "Only on the blog's own page, until you move it."
}

/**
 * The first screen when Rex has no mode yet: "Use my Miniflux" (the sign-in) or "Start on this phone",
 * which asks for the level new blogs start on, then offers Import OPML, Import Rex settings or Add a blog.
 * [checkSettings] says what is wrong with a chosen settings file, or null if Rex can use it. [sharedAddress] is
 * a page shared with Rex already; Add a blog opens with it once Rex is set up.
 */
@Composable
fun WelcomeScreen(
    platform: RexPlatform,
    initialUrl: String,
    onSignIn: suspend (url: String, key: String) -> Unit,
    onStartOnPhone: (Level, PhoneStart) -> Unit,
    modifier: Modifier = Modifier,
    checkSettings: (String) -> String? = { null },
    sharedAddress: String? = null,
) {
    var step by remember { mutableStateOf(0) } // 0 choose, 1 Miniflux, 2 level, 3 first blogs
    var level by remember { mutableStateOf(Level.Shelf) }
    var error by remember { mutableStateOf<String?>(null) }
    PlatformBackHandler(enabled = step != 0) { step = if (step == 3) 2 else 0 }

    if (step == 1) {
        Column(modifier.fillMaxSize()) {
            TextButton(onClick = { step = 0 }, modifier = Modifier.padding(8.dp).testTag("welcomeBack")) { Text("Back") }
            SignInScreen(initialUrl, onSignIn)
        }
        return
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (step != 0) {
                TextButton(onClick = { step -= 1; if (step == 1) step = 0; error = null },
                    modifier = Modifier.testTag("welcomeBack")) { Text("Back") }
            }
            Text("Rex", style = MaterialTheme.typography.headlineMedium)
            when (step) {
                0 -> {
                    if (sharedAddress != null) {
                        Text("First, set Rex up. Then it looks for the blog at $sharedAddress.",
                            style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("sharedWaiting"))
                    }
                    Text("Where should Rex get your blogs from?", style = MaterialTheme.typography.bodyLarge)
                    Button(onClick = { step = 1 }, modifier = Modifier.fillMaxWidth().testTag("useMiniflux")) {
                        Text("Use my Miniflux")
                    }
                    Text("Your Miniflux server fetches the blogs; Rex syncs with it.",
                        style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { step = 2 }, modifier = Modifier.fillMaxWidth().testTag("startOnPhone")) {
                        Text("Start on this ${platform.deviceName}")
                    }
                    Text("No server: Rex fetches each blog itself.", style = MaterialTheme.typography.bodySmall)
                    Text(privacyNote(platform.deviceName), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("privacyNote"))
                }
                2 -> {
                    Text("New blogs start on", style = MaterialTheme.typography.titleMedium)
                    Text("You can move any blog later, and change this in Settings.", style = MaterialTheme.typography.bodySmall)
                    Level.entries.forEach { l ->
                        Row(
                            Modifier.fillMaxWidth().selectable(selected = level == l, role = Role.RadioButton) { level = l }
                                .padding(vertical = 4.dp).testTag("startLevel-${l.name}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = level == l, onClick = null)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(l.label, style = MaterialTheme.typography.bodyLarge)
                                Text(levelMeaning(l), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Button(onClick = { step = 3 }, modifier = Modifier.fillMaxWidth().testTag("startLevelNext")) {
                        Text("Next")
                    }
                }
                3 -> {
                    Text("Your first blogs", style = MaterialTheme.typography.titleMedium)
                    if (platform.canUseFiles) {
                        Button(
                            onClick = {
                                error = null
                                platform.openFile(FileKind.Opml) { text ->
                                    if (text == null) return@openFile
                                    try {
                                        parseOpml(text.encodeToByteArray())
                                        onStartOnPhone(level, PhoneStart.Opml(text))
                                    } catch (e: OpmlException) {
                                        error = e.message
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().testTag("startImportOpml"),
                        ) { Text("Import OPML") }
                        Text("A subscription list exported from Miniflux or another feed reader.",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(
                            onClick = {
                                error = null
                                platform.openFile(FileKind.Settings) { text ->
                                    if (text == null) return@openFile
                                    val problem = checkSettings(text)
                                    if (problem != null) error = problem else onStartOnPhone(level, PhoneStart.Settings(text))
                                }
                            },
                            modifier = Modifier.fillMaxWidth().testTag("startImportSettings"),
                        ) { Text("Import Rex settings") }
                        Text("A settings file saved from Rex, here or on another device, with or without Miniflux: " +
                            "your blogs, levels and choices come back. Its own choice of where new blogs start is kept.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(onClick = { onStartOnPhone(level, PhoneStart.AddBlog) },
                        modifier = Modifier.fillMaxWidth().testTag("startAddBlog")) { Text("Add a blog") }
                    Text("By its site address or its feed address.", style = MaterialTheme.typography.bodySmall)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("welcomeError")) }
                }
            }
        }
    }
}
