package dev.notune.transcribe

import dev.notune.transcribe.audio.*
import kotlin.math.abs
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class MicProcessingTest {
    @Test fun originalPathIsExact() {
        val defaults = MicOptions()
        assertEquals(MicSource.AUTO, defaults.source)
        assertFalse(defaults.source.stereo)
        val input = ShortArray(65536) { it.toShort() }
        val output = input.copyOf()
        MicFilter(defaults).apply(output)
        assertArrayEquals(input, output)
    }

    @Test fun gainSaturatesWithoutWrapping() {
        val pcm = shortArrayOf(32767, -32768, 100, -100, 0)
        MicFilter(MicOptions(gainDb = 12)).apply(pcm)
        assertArrayEquals(shortArrayOf(32767, -32768, 398, -398, 0), pcm)
    }

    @Test fun rumbleFilterCarriesStateAcrossReads() {
        val filter = MicFilter(MicOptions(lowCut = true))
        repeat(3) { filter.apply(ShortArray(512) { 1000 }) }
        val tail = ShortArray(512) { 1000 }
        filter.apply(tail)
        assertTrue(tail.all { it.toInt() == 0 })
    }

    @Test fun channelChoicesAreDistinct() {
        val stereo = ShortArray(1920) { if (it%2 == 0) 30000 else -10000 }
        for ((mode, expected) in listOf(MicMix.FIRST to 30000f, MicMix.SECOND to -10000f, MicMix.AVERAGE to 10000f)) {
            assertTrue(StereoMixer(mode).process(stereo).all { it == expected })
        }
    }

    @Test fun alignmentTracksEitherDirectionWithoutChunkGaps() {
        for (lag in listOf(-22, -11, 0, 13, 22)) {
            val random = Random(52)
            val signal = ShortArray(5000) { random.nextInt(-8000, 8000).toShort() }
            val mixer = StereoMixer(MicMix.ALIGN)
            repeat(5) { block ->
                val start = 40 + block*960
                val pcm = ShortArray(1920) { signal[start + it/2 + if (it%2 == 0) 0 else lag] }
                val output = mixer.process(pcm)
                if (block >= 2) {
                    assertEquals(lag, mixer.lag)
                    for (i in output.indices) assertEquals(signal[start+i-22].toFloat(), output[i], 0f)
                }
            }
        }
    }

    @Test fun silenceDoesNotSteerOrCreateSound() {
        val mixer = StereoMixer(MicMix.ALIGN)
        repeat(10) {
            assertTrue(mixer.process(ShortArray(1920)).all { it == 0f })
            assertEquals(0, mixer.lag)
        }
    }

    @Test fun steadyDirectionSurvivesQuietPauses() {
        val random = Random(98)
        val mixer = StereoMixer(MicMix.STEADY)
        fun blocks(lag: Int, amplitude: Int) {
            repeat(12) {
                val signal = ShortArray(1100) { random.nextInt(-amplitude, amplitude).toShort() }
                val output = mixer.process(ShortArray(1920) { signal[30+it/2+if (it%2==0) 0 else lag] })
                assertTrue(output.any { sample -> sample != 0f })
            }
        }
        blocks(-11, 8000)
        assertEquals(-11, mixer.lag)
        blocks(13, 18)
        assertEquals(-11, mixer.lag)
        blocks(13, 8000)
        assertEquals(13, mixer.lag)
        assertEquals(2, mixer.changes)
    }

    @Test fun resamplerRejectsUltrasonicAliasAndPreservesLength() {
        val mixer = StereoMixer(MicMix.AVERAGE)
        val resampler = Resampler(48000, 16000)
        var samples = 0
        repeat(10) {
            val pcm = ShortArray(1920) { (24000 * sin(2 * PI * 12000 * (it/2) / 48000)).toInt().toShort() }
            val out = resampler.process(mixer.process(pcm), 960)
            samples += out.size
            if (it > 0) assertTrue(out.all { value -> abs(value) < 100 })
        }
        samples += resampler.flush().size
        assertEquals(3200, samples)
    }
}
