package io.github.reosam.rex.listen

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlinx.cinterop.set
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioPCMFormatFloat32
import platform.AVFAudio.AVAudioPCMFormatInt16
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.Foundation.dataWithContentsOfFile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Listening's files on iPhone (M7 Part 4): the synthesizer's buffers as WAV files, the silence after each, and the cache. */
@OptIn(ExperimentalForeignApi::class)
class IosSpeechFilesTest {
    private val root = NSTemporaryDirectory().trimEnd('/') + "/speech-test-" + NSUUID().UUIDString
    private val cache = IosSpeechCache(root)

    @AfterTest
    fun cleanUp() = cache.deleteAll()

    private fun exists(path: String) = NSFileManager.defaultManager.fileExistsAtPath(path)
    private fun size(path: String) = NSData.dataWithContentsOfFile(path)!!.length.toInt()

    /** A buffer of [values], in the format iOS's voices use on one version or another. */
    private fun buffer(values: List<Float>, float: Boolean): AVAudioPCMBuffer {
        val format = AVAudioFormat(commonFormat = if (float) AVAudioPCMFormatFloat32 else AVAudioPCMFormatInt16,
            sampleRate = 22_050.0, channels = 1u, interleaved = false)
        val buffer = AVAudioPCMBuffer(pCMFormat = format, frameCapacity = maxOf(1, values.size).toUInt())
        buffer.frameLength = values.size.toUInt()
        values.forEachIndexed { i, v ->
            if (float) buffer.floatChannelData!![0]!![i] = v
            else buffer.int16ChannelData!![0]!![i] = (v * Short.MAX_VALUE).toInt().toShort()
        }
        return buffer
    }

    @Test
    fun buffersOfEitherKindGiveTheSameSamples() {
        val values = listOf(0f, 0.5f, -0.5f, 1f, -1f)
        val whole = buffer(values, float = false).samples()
        val float = buffer(values, float = true).samples()
        assertNotNull(whole); assertNotNull(float)
        assertEquals(22_050, whole.rate)
        assertEquals(5, whole.count)
        assertContentEquals(whole.bytes, float.bytes)
        assertEquals(0x3fff, (whole.bytes[2].toInt() and 0xff) or (whole.bytes[3].toInt() shl 8), "a half, low byte first")
        assertNull(buffer(emptyList(), float = true).samples(), "the empty buffer iOS ends with")
    }

    @Test
    fun aFileIsWrittenAndTheSilenceAdded() {
        val path = cache.path(7, 0)
        assertTrue(writeWav(path, 22_050, listOf(ByteArray(200) { 1 }, ByteArray(100) { 2 })))
        assertEquals(44 + 300, size(path))
        assertTrue(appendSilence(path, 500))
        assertEquals(44 + 300 + 22_050, size(path), "half a second of two-byte samples")
        assertTrue(appendSilence(path, 0))
        assertEquals(44 + 300 + 22_050, size(path))
        assertFalse(appendSilence("$root/7/none.wav", 500), "no file, no silence")
    }

    @Test
    fun theCacheKeepsAPostsFilesTogetherAndCountsThem() {
        val one = cache.path(7, 0)
        val two = cache.path(7, 1)
        val other = cache.path(8, 0)
        listOf(one, two, other).forEach { assertTrue(writeWav(it, 22_050, listOf(ByteArray(56)))) }
        assertEquals(300, cache.totalBytes())
        cache.delete(one)
        assertFalse(exists(one))
        assertEquals(200, cache.totalBytes())
        cache.deleteEntry(7)
        assertFalse(exists(two))
        assertTrue(exists(other))
        cache.deleteAll()
        assertEquals(0, cache.totalBytes())
    }

    @Test
    fun jokeVoicesAreLeftOut() {
        assertTrue(isNovelty("com.apple.speech.synthesis.voice.Zarvox"))
        assertFalse(isNovelty("com.apple.voice.compact.en-GB.Daniel"))
    }

    @Test
    fun theLiveRateFollowsTheSpeed() {
        val rates = ListenSettings.SPEEDS.map { IosSpeechEngine.liveRate(it) }
        assertEquals(rates.sorted(), rates)
        assertEquals(0.5f, IosSpeechEngine.liveRate(1f))
        assertTrue(rates.all { it in 0f..1f })
    }
}
