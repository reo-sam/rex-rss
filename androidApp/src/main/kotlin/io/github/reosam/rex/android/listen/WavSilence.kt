package io.github.reosam.rex.android.listen

import java.io.File
import java.io.RandomAccessFile

/**
 * Appends [ms] milliseconds of silence to the PCM WAV file the text-to-speech engine wrote, fixing its
 * header's sizes, so the player pauses between sentences without a gap in its playlist. Leaves the file
 * as it was, and returns false, if it isn't a plain PCM WAV with its data chunk last.
 */
fun appendSilence(file: File, ms: Int): Boolean {
    if (ms <= 0) return true
    return runCatching {
        RandomAccessFile(file, "rw").use { f ->
            val head = ByteArray(minOf(f.length(), 4096L).toInt())
            f.readFully(head)
            if (String(head, 0, 4, Charsets.US_ASCII) != "RIFF" || String(head, 8, 4, Charsets.US_ASCII) != "WAVE") return false
            var at = 12
            var channels = 0
            var sampleRate = 0
            var bits = 0
            var dataAt = -1
            while (at + 8 <= head.size) {
                val id = String(head, at, 4, Charsets.US_ASCII)
                val size = le32(head, at + 4)
                if (id == "fmt ") {
                    if (le16(head, at + 8) != 1) return false   // PCM only
                    channels = le16(head, at + 10)
                    sampleRate = le32(head, at + 12)
                    bits = le16(head, at + 22)
                } else if (id == "data") {
                    dataAt = at
                    break
                }
                at += 8 + size + (size and 1)
            }
            if (dataAt < 0 || channels <= 0 || sampleRate <= 0 || bits <= 0) return false
            val dataStart = dataAt + 8L
            val dataSize = f.length() - dataStart   // the engine may leave the size field unset; the file says
            val block = channels * (bits / 8)
            val frames = sampleRate.toLong() * ms / 1000
            val extra = frames * block
            f.seek(f.length())
            f.write(ByteArray(extra.toInt()))   // zeros: silence for signed 16-bit PCM
            if (bits == 8) {   // unsigned 8-bit: silence is 128
                f.seek(f.length() - extra)
                f.write(ByteArray(extra.toInt()) { 0x80.toByte() })
            }
            writeLe32(f, dataAt + 4L, dataSize + extra)
            writeLe32(f, 4L, f.length() - 8)
            true
        }
    }.getOrDefault(false)
}

private fun le16(b: ByteArray, at: Int) = (b[at].toInt() and 0xff) or ((b[at + 1].toInt() and 0xff) shl 8)

private fun le32(b: ByteArray, at: Int) =
    (b[at].toInt() and 0xff) or ((b[at + 1].toInt() and 0xff) shl 8) or
        ((b[at + 2].toInt() and 0xff) shl 16) or ((b[at + 3].toInt() and 0xff) shl 24)

private fun writeLe32(f: RandomAccessFile, at: Long, value: Long) {
    f.seek(at)
    val v = value.toInt()
    f.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
}
