package com.hassasin.music

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SurroundTest {
    private fun run(p: StereoDownmix, ch: Int, vararg s: Float): FloatArray {
        val f = p.configure(AudioProcessor.AudioFormat(44100, ch, C.ENCODING_PCM_16BIT))
        assertEquals(2, f.channelCount)
        p.flush()
        val b = ByteBuffer.allocateDirect(ch * 2).order(ByteOrder.nativeOrder())
        for (x in s) b.putShort((x * 32767).toInt().toShort())
        b.flip(); p.queueInput(b)
        val o = p.output.order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(2) { if (f.encoding == C.ENCODING_PCM_FLOAT) o.float else o.short / 32768f }
    }

    private fun engineMix(on: Boolean = true) = StereoDownmix(SoundEngine(forUsb = false)) { on }

    /** Every surround layout reaches the engine as two channels, each input channel is heard, and the front stays at full level. */
    @Test fun surroundBecomesStereoForTheEngine() {
        for (ch in 3..12) {
            assertArrayEquals("$ch front left", floatArrayOf(0.5f, 0f), run(engineMix(), ch, *FloatArray(ch) { if (it == 0) 0.5f else 0f }), 0.001f)
            for (c in 0 until ch) assertTrue("$ch channels, channel $c", run(engineMix(), ch, *FloatArray(ch) { if (it == c) 0.5f else 0f }).max() > 0.2f)
        }
        // All channels loud: over full scale on purpose, the engine's limiter brings it down.
        assertTrue(run(engineMix(), 8, *FloatArray(8) { 0.9f }).min() > 2f)
    }

    /** Stereo and mono are never touched there, and surround goes to Android as it is while the engine is not needed. */
    @Test fun leavesTheRestAlone() {
        for (ch in 1..2) { val p = engineMix(); p.configure(AudioProcessor.AudioFormat(44100, ch, C.ENCODING_PCM_16BIT)); p.flush(); assertTrue("$ch", !p.isActive) }
        val p = engineMix(on = false); p.configure(AudioProcessor.AudioFormat(44100, 8, C.ENCODING_PCM_24BIT)); p.flush(); assertTrue(!p.isActive)
    }

    /** The direct outputs' mix (no engine check, same format, can't clip) is as before. */
    @Test fun directOutputsUnchanged() {
        val o = run(StereoDownmix(), 8, *FloatArray(8) { 1f })
        assertEquals(1f, o[0], 0.001f); assertEquals(1f, o[1], 0.001f)
        assertArrayEquals(floatArrayOf(0.5f, 0.5f), run(StereoDownmix(), 1, 0.5f), 0.001f)
    }

    /**
     * The whole way, as when the volume goes above 100%: a tone in all eight channels through the mix and the real engine
     * comes out as stereo, as loud as asked and never past the ceiling. Also with Boost back at 0 (the engine stays in the chain).
     */
    @Test fun boostGivesLoudCleanStereo() {
        for ((boost, level, atLeast) in listOf(Triple(4.0, 0.8, 0.5), Triple(12.0, 0.8, 0.5), Triple(0.0, 0.8, 0.5), Triple(4.0, 0.05, 0.05 * 3.12 * 1.58 * 0.70))) {
            var db = 4.0
            val engine = SoundEngine(forUsb = false, boostDb = { db }); val mix = StereoDownmix(engine)
            val mid = mix.configure(AudioProcessor.AudioFormat(44100, 8, C.ENCODING_PCM_16BIT)); mix.flush()
            val end = engine.configure(mid); engine.flush()
            db = boost
            assertEquals(2, end.channelCount); assertEquals(C.ENCODING_PCM_16BIT, end.encoding)
            val n = 22050
            val b = ByteBuffer.allocateDirect(n * 16).order(ByteOrder.nativeOrder())
            for (i in 0 until n) { val x = (level * kotlin.math.sin(2 * Math.PI * 440 * i / 44100) * 32767).toInt().toShort(); repeat(8) { b.putShort(x) } }
            b.flip(); mix.queueInput(b); engine.queueInput(mix.output)
            val o = engine.output.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            assertEquals(n * 2, o.remaining())
            var sum = 0.0; var top = 0
            for (i in 0 until n * 2) { val v = o.get(i).toInt(); sum += v.toDouble() * v; top = maxOf(top, kotlin.math.abs(v)) }
            val rms = kotlin.math.sqrt(sum / (n * 2)) / 32767
            assertTrue("boost $boost level $level rms $rms", rms > atLeast)
            assertTrue("boost $boost peak $top", top <= 32767 * 0.98)
        }
    }

    @Test fun readsTheChannelsFromTheFile() {
        val f = File.createTempFile("surround", ".bin")
        try {
            for (ch in 1..8) {
                // STREAMINFO: 44.1 kHz (20 bits), channels - 1 (3 bits), 16 bits - 1 (5 bits).
                val v = (44100L shl 12) or ((ch - 1L) shl 9) or (15L shl 4)
                f.writeBytes("fLaC".toByteArray() + ByteArray(4) + ByteArray(10) + ByteArray(4) { (v shr (24 - 8 * it)).toByte() } + ByteArray(20))
                assertEquals(listOf(44100, 16, 0, ch), Library.readFormat(f.path))
            }
            for ((mode, ch) in listOf(0x00 to 2, 0x40 to 2, 0xC0 to 1)) {
                f.writeBytes("ID3".toByteArray() + byteArrayOf(4, 0, 0, 0, 0, 1, 0) + ByteArray(128) + byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), mode.toByte()) + ByteArray(400))
                assertEquals(ch, RandomAccessFile(f, "r").use { Library.mp3Channels(it) })
            }
        } finally { f.delete() }
    }

    @Test fun names() {
        assertEquals("7.1 surround (8 channels)", Channels.long(8)); assertEquals("5.1 surround (6 channels)", Channels.long(6)); assertEquals("Stereo (2 channels)", Channels.long(2))
        assertEquals(null, Channels.tag(2)); assertEquals("7.1", Channels.tag(8)); assertEquals("Mono", Channels.tag(1)); assertEquals(null, Channels.tag(0))
    }
}
