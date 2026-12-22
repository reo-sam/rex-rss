package io.github.reosam.rex.ios

import io.github.reosam.rex.RexApp
import io.github.reosam.rex.article.RewrittenPost
import io.github.reosam.rex.listen.ListenPost
import io.github.reosam.rex.listen.SAMPLE_ENTRY
import io.github.reosam.rex.listen.speechScript
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import platform.MediaPlayer.MPMediaItemPropertyArtwork
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.posix.fflush
import platform.posix.getenv
import platform.posix.stdout
import kotlin.experimental.ExperimentalNativeApi
import kotlin.time.TimeSource

/*
 * The simulator check of listening CI runs on debug builds (REX_LISTEN_CHECK=1 in the app's environment):
 * the app as it starts for anyone, with "Play a sample" pressed for it, then a longer made-up post that CI
 * sends to the background while it plays. iOS's own voices and player do the work; what plays when is
 * written to standard output, which CI reads. Nothing is fetched.
 */

/** True in a debug build started for the listening check. */
@OptIn(ExperimentalNativeApi::class, ExperimentalForeignApi::class)
internal fun listenCheckRequested(): Boolean = Platform.isDebugBinary && getenv("REX_LISTEN_CHECK")?.toKString() == "1"

@OptIn(ExperimentalForeignApi::class)
private fun say(line: String) {
    println("RexListenCheck $line")
    fflush(stdout)
}

internal fun runListenCheck(rex: RexApp, listening: IosListening) {
    CoroutineScope(Dispatchers.Main).launch {
        delay(3_000)
        say("voices ${listening.voices().size}")
        val clock = TimeSource.Monotonic.markNow()
        launch {
            rex.listening.now.collect { now ->
                val at = "${clock.elapsedNow().inWholeMilliseconds} ms"
                if (now == null) say("nothing playing, $at")
                else say("sentence ${now.sentence} of ${now.title}, playing ${now.playing}, live ${now.live}, $at")
            }
        }
        listening.playSample()
        delay(1_000)
        val info = MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo
        say("lock screen title ${info?.get(MPMediaItemPropertyTitle)}, picture ${info?.get(MPMediaItemPropertyArtwork) != null}")
        rex.listening.now.first { it == null }
        say("sample finished, problem ${rex.listening.problem.value}")
        listening.play(LONG_POST)
    }
}

private val LONG_POST = ListenPost(SAMPLE_ENTRY, "A longer post", "Rex", speechScript("A longer post", "", "",
    RewrittenPost((1..40).joinToString("") { "<p>This is paragraph $it. It has two short sentences.</p>" }), readFootnotes = false))
