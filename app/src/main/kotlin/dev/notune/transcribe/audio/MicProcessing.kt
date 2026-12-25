package dev.notune.transcribe.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class MicSource(val stereo: Boolean) {
    AUTO(false), MIC(false), STEREO(true), CAMCORDER(true), UNPROCESSED(true)
}

enum class MicMix { AVERAGE, ALIGN, FIRST, SECOND }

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
    private var candidate = 0
    private var streak = 0

    // Correlate first differences to reduce low-frequency bias. Require two
    // agreeing blocks before steering. Weak evidence keeps the previous delay.
    private fun estimate(): Int {
        var best = 0.35
        var next = lag
        for (offset in -LIMIT..LIMIT) {
            var xy = 0.0
            var xx = 0.0
            var yy = 0.0
            for (i in HISTORY until a.size - LIMIT) {
                val x = a[i] - a[i-1]
                val y = b[i-offset] - b[i-offset-1]
                xy += x*y
                xx += x*x
                yy += y*y
            }
            if (xx < 1e6 || yy < 1e6) continue
            val score = xy / sqrt(xx * yy)
            if (score > best) {
                best = score
                next = offset
            }
        }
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
        val next = if (mix == MicMix.ALIGN) estimate() else 0
        for (j in 0 until FRAMES) {
            val i = HISTORY + j
            mono[j] = when (mix) {
                MicMix.FIRST -> a[i]
                MicMix.SECOND -> b[i]
                MicMix.AVERAGE -> (a[i] + b[i]) * .5f
                MicMix.ALIGN -> {
                    // Fixed lookahead covers either sign. Fade changes over 5 ms.
                    val k = i - LIMIT
                    val old = b[k-lag]
                    val shifted = old + (b[k-next] - old) * minOf(1f, j / 240f)
                    (a[k] + shifted) * .5f
                }
            }
        }
        lag = next
        a.copyInto(a, 0, FRAMES)
        b.copyInto(b, 0, FRAMES)
        return mono
    }
}
