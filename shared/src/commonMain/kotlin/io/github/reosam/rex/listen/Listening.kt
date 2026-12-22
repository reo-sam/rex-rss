package io.github.reosam.rex.listen

import io.github.reosam.rex.article.RewrittenPost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// What the shared screens know of Listening (M7 Part 2): what is playing, set by the platform's player, and
// what the platform offers (ListenControls). Desktop has none, so it shows no Listening at all.

/** The post being read aloud: [sentence] is the script item playing, for the reader's highlight. */
data class NowListening(
    val entryId: Long,
    val title: String,
    val sentence: Int,
    val playing: Boolean,
    /** Speaking live because the engine couldn't write audio files. */
    val live: Boolean = false,
    /** The sentence as the page shows it, for the reader's find highlight; null for Rex's own words. */
    val pageText: String? = null,
    /** Read from the full article (true) or the feed's version. */
    val full: Boolean = false,
)

/**
 * Listening's state, one per app: the platform's player writes it and the screens read it. [missingVoices]
 * holds the languages in the post playing that no installed voice speaks, read by the default voice.
 */
class ListenState {
    private val _now = MutableStateFlow<NowListening?>(null)
    val now: StateFlow<NowListening?> = _now.asStateFlow()

    private val _missingVoices = MutableStateFlow<Set<SpeechLanguage>>(emptySet())
    val missingVoices: StateFlow<Set<SpeechLanguage>> = _missingVoices.asStateFlow()

    fun update(now: NowListening?) {
        _now.value = now
        if (now == null) _missingVoices.value = emptySet()
    }

    fun setMissingVoices(languages: Set<SpeechLanguage>) {
        _missingVoices.value = languages
    }

    private val _problem = MutableStateFlow<String?>(null)

    /** Why listening stopped when nothing could speak (no engine, say); null once listening starts again. */
    val problem: StateFlow<String?> = _problem.asStateFlow()

    fun setProblem(problem: String?) {
        _problem.value = problem
    }
}

/** An installed voice offered in Settings → Listening. */
data class SpeechVoice(
    /** The engine's name for it, stored in the settings. */
    val name: String,
    /** How Settings shows it, such as "English (United Kingdom) · 3". */
    val label: String,
)

/** What a platform that reads aloud offers the shared screens (Android from M7 Part 2, iPhone from Part 4). */
interface ListenControls {
    /** Starts reading post [entryId] aloud from script item [sentence]; [full] picks the version, or the reader's own. */
    fun listen(entryId: Long, sentence: Int = 0, full: Boolean? = null)

    /** Reads a few sentences about Listening with the chosen voice and speed, through the same player. */
    fun playSample()

    /** Stops listening, wherever it is. */
    fun stop()

    /** Plays ([play] true) or pauses the post listening is on. */
    fun setPlaying(play: Boolean) {}

    /** The installed voices that need no network, for Settings; empty while the engine starts or when it has none. */
    suspend fun voices(): List<SpeechVoice>

    /** Opens the phone's own text-to-speech settings, where voices are installed. */
    fun openVoiceSettings()

    /** Where voices are installed, in words, on a phone that lets no app open those settings; null where [openVoiceSettings] does. */
    val voicesWhere: String? get() = null
}

/** The entry id the sample plays under; no post has it, so nothing is marked read. */
const val SAMPLE_ENTRY = -1L

/** What "Play a sample" in Settings → Listening reads. */
fun sampleScript(): SpeechScript = speechScript(
    title = "Listening in Rex",
    author = "",
    blogTitle = "",
    shown = RewrittenPost(
        "<p>This is the voice Rex reads posts with, at the speed you chose. Rex reads one sentence at a time, " +
            "so you can go back or forward a sentence from the lock screen or your headphones.</p>",
    ),
    readFootnotes = false,
)

/** How a language is named in the reader's note about a missing voice. */
val SpeechLanguage.label: String
    get() = when (this) {
        SpeechLanguage.Default -> "default"
        SpeechLanguage.Hindi -> "Hindi"
        SpeechLanguage.Urdu -> "Urdu"
    }

/**
 * A post ready to read aloud: its script, and the title and blog the lock screen shows. [full] says which
 * version the script was made from, so a saved listening position is used only with the same version.
 */
data class ListenPost(val entryId: Long, val title: String, val blogTitle: String, val script: SpeechScript, val full: Boolean = false)

/** The sample as a post. */
fun samplePost(): ListenPost = ListenPost(SAMPLE_ENTRY, "Listening in Rex", "Rex", sampleScript())
