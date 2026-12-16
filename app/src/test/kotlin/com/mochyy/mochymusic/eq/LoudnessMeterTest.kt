package com.mochyy.mochymusic.eq

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.mochyy.mochymusic.eq.audio.LoudnessAudioProcessor
import com.mochyy.mochymusic.eq.audio.LoudnessMeter
import com.mochyy.mochymusic.eq.audio.ReplayGainParams
import com.mochyy.mochymusic.eq.audio.TrackLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

class LoudnessMeterTest {

    private val rate = 48_000

    private fun sine(amplitude: Double, frames: Int, offset: Int = 0) = ShortArray(frames * 2) { i ->
        val f = offset + i / 2
        (amplitude * 32767 * sin(2 * PI * 1000 * f / rate)).toInt().toShort()
    }

    @Test
    fun `a -20 dbfs 1 khz sine in both channels reads about -20 lufs`() {
        val meter = LoudnessMeter().apply { configure(rate, 2) }
        repeat(50) { meter.add(sine(0.1, 4800, it * 4800), 4800) }
        assertEquals(-20f, meter.lufs, 0.5f)
    }

    @Test
    fun `silence stays unmeasured`() {
        val meter = LoudnessMeter().apply { configure(rate, 2) }
        meter.add(ShortArray(9600), 4800)
        assertTrue(meter.lufs.isNaN())
    }

    private fun autoGainPeak(amplitude: Double): Float {
        val fx = AudioFxService().apply {
            normalize = true
            replayGain = ReplayGainParams(preampDb = 4f, autoGain = true) // -14 lufs
        }
        val processor = LoudnessAudioProcessor(fx, TrackLevel())
        processor.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        var peak = 0f
        repeat(120) { chunk -> // 12 s
            val pcm = sine(amplitude, 4800, chunk * 4800)
            val input = ByteBuffer.allocateDirect(pcm.size * 2).order(ByteOrder.nativeOrder())
            input.asShortBuffer().put(pcm)
            processor.queueInput(input)
            val out = processor.getOutput().asShortBuffer()
            if (chunk == 119) while (out.hasRemaining()) peak = max(peak, abs(out.get() / 32767f))
        }
        return peak
    }

    @Test
    fun `auto-gain lifts a quiet song by its 9 db limit`() {
        // -40 lufs wants +26 db, held to +9: 0.01 -> ~0.028
        assertEquals(0.028f, autoGainPeak(0.01), 0.004f)
    }

    @Test
    fun `auto-gain brings a loud song down to the target`() {
        // -1 lufs (amplitude 0.9) to -14 lufs: 13 db down -> ~0.2
        assertEquals(0.2f, autoGainPeak(0.9), 0.025f)
    }
}
