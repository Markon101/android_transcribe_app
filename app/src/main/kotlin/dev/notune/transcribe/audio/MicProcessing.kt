package dev.notune.transcribe.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class MicSource(val stereo: Boolean) {
    AUTO(false), MIC(false), STEREO(true), CAMCORDER(true), UNPROCESSED(true)
}

enum class MicMix { AVERAGE, ALIGN, FIRST, SECOND, STEADY }

data class MicOptions(
    val source: MicSource = MicSource.AUTO,
    val mix: MicMix = MicMix.AVERAGE,
    val lowCut: Boolean = false,
    val gainDb: Int = 0,
)

/** Optional processing after conversion to 16 kHz. Zero settings leave PCM untouched. */
internal class MicFilter(private val options: MicOptions) {
    private var previous = 0f
    private var filtered = 0f
    private val pole = exp(-2 * PI * 80 / 16000).toFloat()
    private val gain = 10.0.pow(options.gainDb.coerceIn(-12, 12) / 20.0).toFloat()

    fun apply(samples: ShortArray) {
        if (!options.lowCut && gain == 1f) return
        for (i in samples.indices) {
            val x = samples[i].toFloat()
            if (options.lowCut) {
                filtered = pole * (filtered + x - previous)
                previous = x
            }
            val y = if (options.lowCut) filtered else x
            samples[i] = (y * gain).roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }
}

/** 20 ms of stereo at 48 kHz. No assumption about the physical order of the mics. */
internal class StereoMixer(private val mix: MicMix) {
    companion object {
        const val FRAMES = 960
        private const val LIMIT = 22
        private const val HISTORY = 2 * LIMIT + 1
    }

    private val a = FloatArray(HISTORY + FRAMES)
    private val b = FloatArray(HISTORY + FRAMES)
    private val mono = FloatArray(FRAMES)
    var lag = 0
        private set
    var changes = 0
        private set
    private val dx = FloatArray(a.size)
    private val dy = FloatArray(b.size)
    private val scores = DoubleArray(2 * LIMIT + 1)
    private var noisePower = 4096.0
    private var candidate = 0
    private var streak = 0

    // Correlate first differences to reduce low-frequency bias. Require two
    // agreeing blocks before steering. Weak evidence keeps the previous delay.
    private fun estimate(): Int {
        val steady = mix == MicMix.STEADY
        if (steady) {
            var power = 0.0
            for (i in HISTORY until a.size) power += a[i]*a[i] + b[i]*b[i]
            power /= 2 * FRAMES
            // Pause direction updates near the ambient floor. Never mute audio.
            noisePower = minOf(power, noisePower * 1.003).coerceAtLeast(256.0)
            if (power < 2 * noisePower) {
                streak = 0
                return lag
            }
        }
        // Channel A energy is identical for every offset. Reuse differences
        // and energy across the entire lag search, including the r4 mode.
        var xx = 0.0
        for (i in HISTORY until a.size - LIMIT) {
            dx[i] = a[i] - a[i-1]
            xx += dx[i]*dx[i]
        }
        for (i in HISTORY-LIMIT until b.size) dy[i] = b[i] - b[i-1]
        var best = if (steady) .25 else .35
        var next = lag
        for (offset in -LIMIT..LIMIT) {
            var xy = 0.0
            var yy = 0.0
            for (i in HISTORY until a.size - LIMIT) {
                val y = dy[i-offset]
                xy += dx[i]*y
                yy += y*y
            }
            val correlation = if (xx < 1e6 || yy < 1e6) 0.0 else xy / sqrt(xx * yy)
            val index = offset + LIMIT
            val score = if (steady) .75 * scores[index] + .25 * correlation else correlation
            scores[index] = score
            if (score > best) {
                best = score
                next = offset
            }
        }
        if (steady && best < scores[lag + LIMIT] + .045) next = lag
        streak = if (next == candidate) streak + 1 else 1
        candidate = next
        return if (streak >= 2) next else lag
    }

    /** The returned array is reused by the next call. */
    fun process(pcm: ShortArray): FloatArray {
        require(pcm.size == FRAMES * 2)
        for (j in 0 until FRAMES) {
            a[HISTORY+j] = pcm[2*j].toFloat()
            b[HISTORY+j] = pcm[2*j+1].toFloat()
        }
        val next = if (mix == MicMix.ALIGN || mix == MicMix.STEADY) estimate() else 0
        for (j in 0 until FRAMES) {
            val i = HISTORY + j
            mono[j] = when (mix) {
                MicMix.FIRST -> a[i]
                MicMix.SECOND -> b[i]
                MicMix.AVERAGE -> (a[i] + b[i]) * .5f
                MicMix.ALIGN, MicMix.STEADY -> {
                    // Fixed lookahead covers either sign. Fade changes over 5 ms.
                    val k = i - LIMIT
                    val old = b[k-lag]
                    val shifted = old + (b[k-next] - old) * minOf(1f, j / 240f)
                    (a[k] + shifted) * .5f
                }
            }
        }
        if (lag != next) changes++
        lag = next
        a.copyInto(a, 0, FRAMES)
        b.copyInto(b, 0, FRAMES)
        return mono
    }
}
