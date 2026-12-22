package io.github.reosam.rex.listen

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.usePinned
import platform.AVFAudio.AVAudioBuffer
import platform.AVFAudio.AVAudioPCMBuffer
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.fwrite

// Listening's audio files on iPhone (M7 Part 4): 16-bit mono WAV, written from the buffers the speech
// synthesizer hands over. Rex writes the files itself rather than with AVAudioFile, which finishes a file only
// when the object is freed, and Kotlin decides when that is.

/** Speech as 16-bit mono samples, little end first, at [rate] samples a second. */
internal class Samples(val rate: Int, val bytes: ByteArray) {
    val count: Int get() = bytes.size / 2
}

/** The buffer's first channel as 16-bit samples; null when it holds none or isn't plain samples. */
@OptIn(ExperimentalForeignApi::class)
internal fun AVAudioBuffer.samples(): Samples? {
    val pcm = this as? AVAudioPCMBuffer ?: return null
    val count = pcm.frameLength.toInt()
    val rate = pcm.format.sampleRate.toInt()
    if (count == 0 || rate <= 0) return null
    val step = pcm.stride.toInt()
    val out = ByteArray(count * 2)
    fun put(i: Int, value: Int) {
        out[i * 2] = value.toByte()
        out[i * 2 + 1] = (value shr 8).toByte()
    }
    pcm.int16ChannelData?.get(0)?.let { from ->
        for (i in 0 until count) put(i, from[i * step].toInt())
        return Samples(rate, out)
    }
    pcm.floatChannelData?.get(0)?.let { from ->
        for (i in 0 until count) put(i, (from[i * step].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt())
        return Samples(rate, out)
    }
    pcm.int32ChannelData?.get(0)?.let { from ->
        for (i in 0 until count) put(i, from[i * step] shr 16)
        return Samples(rate, out)
    }
    return null
}

private const val HEADER = 44

private fun header(rate: Int, dataBytes: Int): ByteArray {
    val h = ByteArray(HEADER)
    fun text(at: Int, s: String) = s.forEachIndexed { i, c -> h[at + i] = c.code.toByte() }
    fun number(at: Int, value: Int, bytes: Int) = repeat(bytes) { h[at + it] = (value shr (8 * it)).toByte() }
    text(0, "RIFF"); number(4, 36 + dataBytes, 4); text(8, "WAVE")
    text(12, "fmt "); number(16, 16, 4); number(20, 1, 2); number(22, 1, 2)
    number(24, rate, 4); number(28, rate * 2, 4); number(32, 2, 2); number(34, 16, 2)
    text(36, "data"); number(40, dataBytes, 4)
    return h
}

/** Writes [parts], one after another, to a WAV file at [path]. */
@OptIn(ExperimentalForeignApi::class)
internal fun writeWav(path: String, rate: Int, parts: List<ByteArray>): Boolean {
    val file = fopen(path, "wb") ?: return false
    var ok = true
    fun put(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        bytes.usePinned { if (fwrite(it.addressOf(0), 1u, bytes.size.convert(), file).toInt() != bytes.size) ok = false }
    }
    put(header(rate, parts.sumOf { it.size }))
    parts.forEach(::put)
    // The last of it reaches the disk as the file closes, so a full disk can show only here
    if (fclose(file) != 0) ok = false
    return ok
}

/** Adds [ms] of silence to the end of a file [writeWav] wrote; false, leaving it as it was, if it isn't one. */
@OptIn(ExperimentalForeignApi::class)
internal fun appendSilence(path: String, ms: Int): Boolean {
    if (ms <= 0) return true
    val file = fopen(path, "r+b") ?: return false
    try {
        val head = ByteArray(HEADER)
        val read = head.usePinned { fread(it.addressOf(0), 1u, HEADER.convert(), file) }.toInt()
        if (read != HEADER || head.decodeToString(0, 4) != "RIFF" || head.decodeToString(36, 40) != "data") return false
        fun number(at: Int) = (0 until 4).fold(0) { sum, i -> sum or ((head[at + i].toInt() and 0xff) shl (8 * i)) }
        val rate = number(24)
        fseek(file, 0, SEEK_END)
        val data = ftell(file).toInt() - HEADER
        val silence = ByteArray((rate.toLong() * ms / 1000).toInt() * 2)
        if (silence.isEmpty()) return true
        silence.usePinned { fwrite(it.addressOf(0), 1u, silence.size.convert(), file) }
        fseek(file, 0, SEEK_SET)
        header(rate, data + silence.size).usePinned { fwrite(it.addressOf(0), 1u, HEADER.convert(), file) }
        return true
    } finally {
        fclose(file)
    }
}
