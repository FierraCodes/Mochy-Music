package com.mochyy.mochymusic.eq.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

/** a running short-term loudness in lufs (bs.1770 k-weighting, about a 3 s window), for auto-gain; NaN until it has heard something above the gate */
class LoudnessMeter {
    var lufs: Float = Float.NaN
        private set

    private var sampleRate = 0
    private var channels = 0
    private var meanSquare = 0.0
    private val shelf = Array(2) { Biquad() }
    private val highPass = Array(2) { Biquad() }

    fun configure(sampleRate: Int, channels: Int) {
        this.sampleRate = sampleRate
        this.channels = channels
        val fs = sampleRate.toDouble()
        // stage 1: the head's +4 db shelf above ~1.7 khz
        run {
            val k = tan(PI * 1681.974450955533 / fs)
            val q = 0.7071752369554196
            val vh = 10.0.pow(3.999843853973347 / 20.0)
            val vb = vh.pow(0.4996667741545416)
            val a0 = 1 + k / q + k * k
            shelf.forEach {
                it.set((vh + vb * k / q + k * k) / a0, 2 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
            }
        }
        // stage 2: drop the deep bass below ~38 hz
        run {
            val k = tan(PI * 38.13547087602444 / fs)
            val q = 0.5003270373238773
            val a0 = 1 + k / q + k * k
            highPass.forEach { it.set(1.0, -2.0, 1.0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0) }
        }
        reset()
    }

    fun reset() {
        lufs = Float.NaN
        meanSquare = 0.0
        shelf.forEach(Biquad::clear)
        highPass.forEach(Biquad::clear)
    }

    /** feeds frames of interleaved 16 bit pcm, starting at the buffer's first sample */
    fun add(pcm: ShortArray, frames: Int) {
        if (sampleRate == 0 || frames == 0) return
        val scale = 1.0 / 32768.0
        var sum = 0.0
        var idx = 0
        for (f in 0 until frames) {
            for (c in 0 until channels) {
                val y = highPass[c].run(shelf[c].run(pcm[idx++] * scale))
                sum += y * y
            }
        }
        val block = sum / frames
        // quiet passages (silence, fades) don't count, so they never pull the gain up to full
        if (block < GateMeanSquare) return
        if (lufs.isNaN()) meanSquare = block
        else meanSquare += (block - meanSquare) * (1 - exp(-frames / (WindowSeconds * sampleRate)))
        lufs = (-0.691 + 10 * log10(meanSquare)).toFloat()
    }

    private class Biquad {
        var b0 = 1.0; var b1 = 0.0; var b2 = 0.0; var a1 = 0.0; var a2 = 0.0
        var z1 = 0.0; var z2 = 0.0

        fun set(b0: Double, b1: Double, b2: Double, a1: Double, a2: Double) {
            this.b0 = b0; this.b1 = b1; this.b2 = b2; this.a1 = a1; this.a2 = a2
        }

        fun clear() { z1 = 0.0; z2 = 0.0 }

        fun run(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    companion object {
        private const val WindowSeconds = 3.0
        /** -50 lufs */
        private val GateMeanSquare = 10.0.pow((-50.0 + 0.691) / 10.0)
    }
}
