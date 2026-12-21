package io.github.reosam.rex.android.listen

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WavSilenceTest {
    /** A 16-bit mono PCM WAV at [rate] Hz holding [samples] samples of 1000. */
    private fun wav(rate: Int, samples: Int): File {
        val data = samples * 2
        val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(data)
        repeat(samples) { b.putShort(1000) }
        return File.createTempFile("rex-wav", ".wav").apply { writeBytes(b.array()); deleteOnExit() }
    }

    @Test
    fun appendsSilenceAndFixesTheHeader() {
        val f = wav(rate = 24000, samples = 100)
        assertTrue(appendSilence(f, ms = 500))
        val bytes = f.readBytes()
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val added = 24000 / 2 * 2   // half a second of 16-bit mono
        assertEquals(44 + 200 + added, bytes.size)
        assertEquals(bytes.size - 8, b.getInt(4))
        assertEquals(200 + added, b.getInt(40))
        assertEquals(1000.toShort(), b.getShort(44 + 198))   // the speech is untouched
        assertEquals(0.toShort(), b.getShort(bytes.size - 2))  // and silence follows
    }

    @Test
    fun leavesAnythingElseAlone() {
        val f = File.createTempFile("rex-wav", ".wav").apply { writeText("not a wav file"); deleteOnExit() }
        assertFalse(appendSilence(f, ms = 500))
        assertEquals("not a wav file", f.readText())
        val w = wav(rate = 16000, samples = 10)
        val before = w.readBytes()
        assertTrue(appendSilence(w, ms = 0))
        assertTrue(before.contentEquals(w.readBytes()))
    }
}
