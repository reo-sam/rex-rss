package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.listen.ListenControls
import io.github.reosam.rex.listen.ListenSettings
import io.github.reosam.rex.listen.SpeechLanguage
import io.github.reosam.rex.listen.SpeechVoice
import io.github.reosam.rex.listen.label
import io.github.reosam.rex.listen.speedLabel
import io.github.reosam.rex.listen.SentencePause

/**
 * Settings → Listening (M7): the voice, the speed, whether footnotes are read and whether the reader shows a
 * Listen button, each saved at once, and a sample to hear them. Shown only where the platform reads aloud.
 */
@Composable
fun ListeningSection(rex: RexApp, listen: ListenControls) {
    var settings by remember { mutableStateOf(rex.repo.listenSettings) }
    var voices by remember { mutableStateOf<List<SpeechVoice>?>(null) }
    var choosing by remember { mutableStateOf(false) }
    val problem by rex.listening.problem.collectAsState()
    LaunchedEffect(Unit) { voices = runCatching { listen.voices() }.getOrDefault(emptyList()) }
    fun save(new: ListenSettings) {
        rex.repo.listenSettings = new
        settings = new
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Listening", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text("Rex reads posts aloud with this phone's own voices, without the network. Hindi and Urdu lines " +
            "are read by a Hindi or Urdu voice when one is installed.", style = MaterialTheme.typography.bodySmall)

        Text("Voice", style = MaterialTheme.typography.bodyLarge)
        val chosen = settings.voice
        val installed = voices
        val chosenLabel = when {
            chosen == null -> "The phone's default voice"
            installed == null -> chosen
            else -> installed.firstOrNull { it.name == chosen }?.label ?: "The phone's default voice"
        }
        Box {
            OutlinedButton(onClick = { choosing = true }, enabled = !installed.isNullOrEmpty(),
                modifier = Modifier.testTag("listenVoice")) { Text(chosenLabel, maxLines = 1) }
            DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                DropdownMenuItem(
                    text = { Text("The phone's default voice") },
                    onClick = { save(settings.copy(voice = null)); choosing = false },
                    modifier = Modifier.testTag("listenVoice-default"),
                )
                installed.orEmpty().forEach { v ->
                    DropdownMenuItem(
                        text = { Text(v.label) },
                        onClick = { save(settings.copy(voice = v.name)); choosing = false },
                        modifier = Modifier.testTag("listenVoice-${v.name}"),
                    )
                }
            }
        }
        when {
            installed == null -> Text("Looking for the phone's voices…", style = MaterialTheme.typography.bodySmall)
            installed.isEmpty() -> Text("No voices are installed for use without the network. Add one in the " +
                "phone's text-to-speech settings.", style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("noVoices"))
            chosen != null && installed.none { it.name == chosen } -> Text("The voice chosen before isn't on " +
                "this phone, so its default voice reads.", style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("voiceNotHere"))
        }

        Text("Speed", style = MaterialTheme.typography.bodyLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().testTag("listenSpeed")) {
            ListenSettings.SPEEDS.forEachIndexed { i, speed ->
                SegmentedButton(
                    selected = settings.speed == speed,
                    onClick = { save(settings.copy(speed = speed)) },
                    shape = SegmentedButtonDefaults.itemShape(i, ListenSettings.SPEEDS.size),
                    icon = {},
                    modifier = Modifier.testTag("listenSpeed-$speed"),
                ) { Text(speedLabel(speed).removeSuffix("×"), maxLines = 1, style = MaterialTheme.typography.labelMedium) }
            }
        }

        Text("Pause between sentences", style = MaterialTheme.typography.bodyLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().testTag("listenPause")) {
            SentencePause.entries.forEachIndexed { i, pause ->
                SegmentedButton(
                    selected = settings.pause == pause,
                    onClick = { save(settings.copy(pause = pause)) },
                    shape = SegmentedButtonDefaults.itemShape(i, SentencePause.entries.size),
                    icon = {},
                    modifier = Modifier.testTag("listenPause-${pause.key}"),
                ) { Text(pause.label, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
            }
        }

        Row(
            Modifier.fillMaxWidth()
                .toggleable(value = settings.readFootnotes, role = Role.Switch) { save(settings.copy(readFootnotes = it)) }
                .padding(vertical = 4.dp)
                .testTag("readFootnotes"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Read footnotes", style = MaterialTheme.typography.bodyLarge)
                Text("Each after the paragraph that cites it. Off: footnotes are skipped.",
                    style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = settings.readFootnotes, onCheckedChange = null)
        }

        val listenButton by rex.listenButton.collectAsState()
        Row(
            Modifier.fillMaxWidth()
                .toggleable(value = listenButton, role = Role.Switch) { rex.setListenButton(it) }
                .padding(vertical = 4.dp)
                .testTag("listenButtonSwitch"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Listen button", style = MaterialTheme.typography.bodyLarge)
                Text("In the reader's bar and the post menu.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = listenButton, onCheckedChange = null)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = listen::playSample, modifier = Modifier.testTag("playSample")) { Text("Play a sample") }
            if (listen.voicesWhere == null) {
                OutlinedButton(onClick = listen::openVoiceSettings, modifier = Modifier.testTag("voiceSettings")) { Text("Voice settings") }
            }
        }
        listen.voicesWhere?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("voicesWhere")) }
        problem?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("listenProblem"))
        }
    }
}

/**
 * The reader's note while its post is read aloud: the languages in it that no installed voice speaks, said
 * once per language on this phone, or why nothing could read it. Its button opens the phone's
 * text-to-speech settings, where voices are installed.
 */
@Composable
fun ListenNote(rex: RexApp, entryId: Long, listen: ListenControls?, modifier: Modifier = Modifier) {
    if (listen == null) return
    val now by rex.listening.now.collectAsState()
    val missing by rex.listening.missingVoices.collectAsState()
    val problem by rex.listening.problem.collectAsState()
    var note by remember(entryId) { mutableStateOf<String?>(null) }
    val listeningHere = now?.entryId == entryId
    LaunchedEffect(listeningHere, missing) {
        if (!listeningHere) return@LaunchedEffect
        val said = rex.repo.voiceNotesSaid
        val fresh = missing.filter { it.tag != null && it.tag !in said }
        if (fresh.isEmpty()) return@LaunchedEffect
        rex.repo.voiceNotesSaid = said + fresh.mapNotNull { it.tag }
        note = missingVoiceNote(fresh)
    }
    LaunchedEffect(problem) { problem?.let { note = it } }
    val text = note ?: return
    Surface(
        modifier = modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp).testTag("listenNote"),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp)) {
            Text(listOfNotNull(text, listen.voicesWhere).joinToString(" "), style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.align(Alignment.End)) {
                if (listen.voicesWhere == null) {
                    TextButton(onClick = { listen.openVoiceSettings() }, modifier = Modifier.testTag("listenNoteSettings")) {
                        Text("Voice settings", color = MaterialTheme.colorScheme.inversePrimary)
                    }
                }
                TextButton(onClick = { note = null }, modifier = Modifier.testTag("listenNoteOk")) {
                    Text("OK", color = MaterialTheme.colorScheme.inversePrimary)
                }
            }
        }
    }
}

/** "No Hindi voice is installed, so Hindi lines are read by the default voice." */
fun missingVoiceNote(languages: List<SpeechLanguage>): String {
    val names = languages.map { it.label }
    val joined = if (names.size <= 1) names.joinToString() else names.dropLast(1).joinToString(", ") + " or " + names.last()
    val lines = if (names.size == 1) "${names.single()} lines are" else "those lines are"
    return "No $joined voice is installed on this phone, so $lines read by the default voice."
}
