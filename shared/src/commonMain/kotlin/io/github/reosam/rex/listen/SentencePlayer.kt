package io.github.reosam.rex.listen

import io.github.reosam.rex.RexApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// The iPhone's player (M7 Part 4), apart from what only iOS can do: which sentence plays, what is made ready,
// when it speaks live, and what follows the end of a post. It is common code so its tests run everywhere.
// Android has its own (ListenPlayer), built into Media3's session; both queue files through SpeechPlaylist.

/**
 * The platform's audio player, holding a queue of sentences' files that play one after another
 * (AVQueuePlayer on iPhone). Used from one thread, on which [listener] is called too.
 */
interface SentenceAudio {
    var listener: Listener?

    /** 1 for the voice's own speed; the pitch stays the same. */
    var speed: Float

    /** How far into the sentence playing it is. */
    val positionMs: Long

    /** Takes the phone's sound for Rex, before anything plays or is spoken live. */
    fun activate()

    /** Gives the sound back to other apps, when listening ends. */
    fun deactivate()

    /** Adds sentence [sentence]'s file after those it holds, followed by [silenceMs] of silence. */
    fun add(sentence: Int, path: String, silenceMs: Int)

    /** Plays or pauses; while it holds nothing, what is added next plays or waits accordingly. */
    fun setPlaying(playing: Boolean)

    /** Starts the sentence playing again. */
    fun restart()

    /** Goes forward to [sentence], one it holds, dropping those before it. */
    fun skipTo(sentence: Int)

    /** Drops every file it holds. */
    fun clear()

    interface Listener {
        /** [sentence] played to its end; the next one it holds, if any, is already playing. */
        fun ended(sentence: Int)

        /** A file couldn't be played. */
        fun failed()

        /** The phone paused the sound: a call or an alarm ([mayResume]), or headphones unplugged. */
        fun interrupted(mayResume: Boolean)

        /** The call or alarm is over and listening may go on. */
        fun interruptionOver()
    }
}

/**
 * Plays posts aloud: one post at a time, a sentence at a time, its audio made a few sentences ahead by
 * [SpeechPlaylist] and queued in [audio]. When the engine can't write files, or a file won't play, the rest
 * of the post is spoken live from that sentence; pausing then stops the voice, and playing starts the
 * sentence again. At the end of a post, the next one plays on ([RexApp.nextToListen]).
 *
 * Every call is made from one thread, which [scope] runs on too. [rex] learns what plays (its ListenState),
 * the sentence reached and that a post was started; [onChange] is called after each change, for the lock
 * screen.
 */
class SentencePlayer(
    private val rex: RexApp,
    private val engine: SpeechEngine,
    private val files: SpeechFiles,
    private val audio: SentenceAudio,
    private val scope: CoroutineScope,
    /** A post was started and so marked read: its read status can be sent. */
    private val onStarted: (entryId: Long) -> Unit = {},
    private val onChange: () -> Unit = {},
) : SentenceAudio.Listener {
    /** The post playing or paused, if any. */
    var post: ListenPost? = null
        private set

    /** The sentence playing, or waiting to. */
    var sentence = 0
        private set

    /** Playing, or about to once the sentence's file is ready; false while paused. */
    var playing = false
        private set

    /** Speaking live: the engine couldn't write files. */
    var live = false
        private set

    /** The sentence to play has no file yet. */
    var waiting = false
        private set

    var speed = 1f
        private set

    private var pause = SentencePause.MEDIUM
    private var playlist: SpeechPlaylist? = null

    /** A call or an alarm paused listening, which goes on after it. */
    private var resumeLater = false

    /** Raised whenever live speech is stopped or restarted, so a late "done" from the engine is ignored. */
    private var liveGeneration = 0

    /** The sentence last saved as where listening stopped, so each is saved once. */
    private var savedSentence = -1

    init {
        audio.listener = this
    }

    /** Starts reading post [entryId] from [from]; [full] picks the version, or as the reader would open it. */
    fun listen(entryId: Long, from: Int = 0, full: Boolean? = null) {
        val chosen = rex.speechScriptFor(entryId, full) ?: return
        start(chosen, from)
    }

    private fun start(chosen: ListenPost, from: Int) {
        rex.startedListening(chosen.entryId)
        onStarted(chosen.entryId)
        open(chosen, from)
    }

    /** Reads [chosen] aloud from sentence [from], at the speed and with the voice in Settings. */
    fun open(chosen: ListenPost, from: Int = 0) {
        close()
        if (chosen.script.size == 0) return stop()
        val settings = rex.repo.listenSettings
        rex.listening.setProblem(null)
        post = chosen
        savedSentence = -1
        sentence = from.coerceIn(0, chosen.script.size - 1)
        speed = ListenSettings.speedOf(settings.speed)
        pause = settings.pause
        engine.voiceName = settings.voice
        playing = true
        waiting = true
        audio.activate()
        audio.speed = speed
        audio.setPlaying(true)
        val list = SpeechPlaylist(chosen.entryId, chosen.script, engine, files, scope,
            onReady = { n, path -> fileReady(n, path) },
            onFailed = { n -> if (n == sentence && waiting) goLive() })
        playlist = list
        changed()
        // Languages in the post that no installed voice speaks: the reader says so once
        val languages = chosen.script.items.map { it.language }.toSet()
        scope.launch {
            if (engine.ready() && post === chosen) rex.listening.setMissingVoices(engine.missingVoices(languages))
        }
        list.start(sentence)
    }

    private fun fileReady(n: Int, path: String) {
        val script = post?.script ?: return
        if (live) return
        audio.add(n, path, script.pauseAfterMs(n, pause))
        if (waiting && n == sentence) {
            waiting = false
            changed()
        }
    }

    override fun ended(sentence: Int) {
        val p = post ?: return
        if (live || sentence != this.sentence) return
        val next = sentence + 1
        if (next >= p.script.size) return finish()
        moveTo(next)
        changed()
    }

    /** The audio player has moved on to [next], or has nothing more to play until its file is made. */
    private fun moveTo(next: Int) {
        val list = playlist ?: return
        sentence = next
        waiting = next !in list.ready
        list.played(next)
        if (waiting && list.failedAt == next) goLive()
    }

    override fun failed() {
        if (post != null && !live) goLive()
    }

    /** Speaks the rest of the post live, from the sentence listening is at. */
    private fun goLive() {
        live = true
        waiting = false
        audio.clear()
        playlist?.stop()
        if (playing) speakSentence()
        changed()
    }

    private fun speakSentence() {
        val p = post ?: return
        val gen = ++liveGeneration
        engine.speak(p.script.items[sentence], speed,
            done = { scope.launch { if (gen == liveGeneration) liveDone(gen) } },
            failed = { scope.launch { if (gen == liveGeneration) liveFailed() } })
    }

    private suspend fun liveDone(gen: Int) {
        val p = post ?: return
        if (sentence + 1 >= p.script.size) return finish()
        val silence = p.script.pauseAfterMs(sentence, pause)
        sentence++
        changed()
        if (!playing) return
        // The same pause between sentences as the files carry, scaled to the speed
        delay((silence / speed).toLong())
        if (gen == liveGeneration && post === p && playing) speakSentence()
    }

    /** Nothing can speak, not even live: listening stops and says why. */
    private fun liveFailed() {
        rex.listening.setProblem("The phone's text-to-speech couldn't read this post.")
        stop()
    }

    /** The end of the post: a post queued with Listen next plays on, or the blog's next unread one; else it stops. */
    private fun finish() {
        val finished = post ?: return
        val next = if (finished.entryId == SAMPLE_ENTRY) null else rex.nextToListen(finished.entryId)
        if (next == null) stop() else start(next.first, next.second)
    }

    /** Plays or pauses the post, from Rex's own buttons, the lock screen or headphones. */
    fun setPlaying(play: Boolean) {
        resumeLater = false
        if (post == null || play == playing) return
        playing = play
        when {
            play -> {
                audio.activate()
                if (live) speakSentence() else audio.setPlaying(true)
            }
            live -> silence()
            else -> audio.setPlaying(false)
        }
        changed()
    }

    override fun interrupted(mayResume: Boolean) {
        val was = playing
        setPlaying(false)
        resumeLater = was && mayResume
    }

    override fun interruptionOver() {
        if (resumeLater) setPlaying(true)
    }

    /** Forward a sentence; at the last one, nothing. */
    fun next() {
        val p = post ?: return
        if (sentence + 1 < p.script.size) seek(sentence + 1)
    }

    /** Back a sentence, or to the start of this one when it has played longer than [RESTART_SENTENCE_AFTER_MS]. */
    fun previous() {
        if (post == null) return
        val intoIt = if (live || waiting) 0 else audio.positionMs
        seek(if (intoIt > RESTART_SENTENCE_AFTER_MS) sentence else maxOf(0, sentence - 1))
    }

    private fun seek(n: Int) {
        val list = playlist ?: return
        when {
            live -> {
                silence()
                sentence = n
                if (playing) speakSentence()
            }
            n == sentence && !waiting -> audio.restart()
            n > sentence && n in list.ready -> {
                audio.skipTo(n)
                moveTo(n)
            }
            else -> {
                audio.clear()
                sentence = n
                waiting = true
                list.start(n)
            }
        }
        changed()
    }

    /** Changes the speed, as the car or Siri may ask, and keeps it as the choice in Settings. */
    fun changeSpeed(to: Float) {
        speed = ListenSettings.speedOf(to)
        audio.speed = speed
        rex.repo.listenSettings = rex.repo.listenSettings.copy(speed = speed)
        changed()
    }

    /** Stops listening, deleting the post's files; its place is kept. */
    fun stop() {
        close()
        audio.setPlaying(false)
        audio.deactivate()
        changed()
    }

    private fun silence() {
        liveGeneration++
        engine.stopSpeaking()
    }

    /** Ends the post playing. */
    private fun close() {
        if (live) silence() else liveGeneration++
        playlist?.stop()
        playlist = null
        audio.clear()
        post = null
        playing = false
        live = false
        waiting = false
        resumeLater = false
    }

    private fun changed() {
        val p = post
        if (p != null && sentence != savedSentence) {
            savedSentence = sentence
            rex.listened(p.entryId, sentence, p.full)
        }
        rex.listening.update(
            p?.let { NowListening(it.entryId, it.title, sentence, playing, live, it.script.items.getOrNull(sentence)?.pageText, it.full) },
        )
        onChange()
    }

    companion object {
        /**
         * Back within the first two seconds of a sentence goes to the sentence before; later, it starts the
         * sentence again, as on Android and as podcast players do with episodes.
         */
        const val RESTART_SENTENCE_AFTER_MS = 2_000L
    }
}
