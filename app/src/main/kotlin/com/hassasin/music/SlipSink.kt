package com.hassasin.music

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The output of [Crossfade]'s second player. To line it up with the first one to the millisecond it can leave out a bit
 * of the song, or put a bit of silence in between ([Crossfade.slip]). Up to 0.2 s, the player's clock takes no notice.
 */
@OptIn(UnstableApi::class)
class SlipSink(inner: AudioSink) : ForwardingAudioSink(inner) {
    private var frame = 0; private var rate = 0
    private var drop = 0; private var pad: ByteBuffer? = null
    /** The last piece was taken in full: only then may the next one be changed. */
    private var fresh = true

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        frame = if (inputFormat.sampleMimeType == androidx.media3.common.MimeTypes.AUDIO_RAW) Util.getPcmFrameSize(inputFormat.pcmEncoding, inputFormat.channelCount) else 0; rate = inputFormat.sampleRate
        super.configure(inputFormat, specifiedBufferSize, outputChannels)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (fresh && frame > 0) {
            val ms = Crossfade.slip.getAndSet(0)
            if (ms > 0) drop += bytes(ms) else if (ms < 0) pad = ByteBuffer.allocateDirect(bytes(-ms)).order(ByteOrder.nativeOrder())
            pad?.let { if (!super.handleBuffer(it, presentationTimeUs, 1)) return false; pad = null }
            if (drop > 0) { val n = minOf(drop, buffer.remaining()); buffer.position(buffer.position() + n); drop -= n; if (!buffer.hasRemaining()) return true }
        }
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount).also { fresh = it }
    }
    private fun bytes(ms: Int) = (ms.toLong() * rate / 1000).toInt() * frame

    override fun flush() { clear(); super.flush() }
    override fun reset() { clear(); super.reset() }
    private fun clear() { drop = 0; pad = null; fresh = true }
}
