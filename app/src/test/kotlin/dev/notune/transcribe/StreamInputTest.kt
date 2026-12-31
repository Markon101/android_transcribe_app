package dev.notune.transcribe

import dev.notune.transcribe.audio.DescriptorInput
import dev.notune.transcribe.models.ModelImport
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamInputTest {
    private class Fragmented(bytes: ByteArray) : ByteArrayInputStream(bytes) {
        override fun read(buffer: ByteArray, offset: Int, length: Int) =
            super.read(buffer, offset, minOf(1, length))
    }

    @Test fun modelHeaderCanSpanSeveralReads() {
        val bytes = "GGUFpayload".toByteArray()
        val source = Fragmented(bytes)
        val buffer = ByteArray(32)
        val count = ModelImport.readFirstBlock(source, buffer)
        assertEquals(4, count)
        assertArrayEquals(bytes, buffer.copyOf(count) + source.readBytes())
        assertEquals(2, ModelImport.readFirstBlock(Fragmented("GG".toByteArray()), buffer))
        assertEquals(-1, ModelImport.readFirstBlock(Fragmented(byteArrayOf()), buffer))
    }

    @Test fun lastResampledFramesSurviveAnExactBlockBoundary() {
        // At 48 kHz the filter holds back 36 input samples (12 at 16 kHz).
        val pcm = ByteBuffer.allocate(2 * (512 + 12) * 3).order(ByteOrder.LITTLE_ENDIAN)
        repeat(pcm.capacity() / 2) { pcm.putShort(12000) }
        DescriptorInput.PcmStream(Fragmented(pcm.array()), 48000, 1).use { stream ->
            val block = ShortArray(512)
            assertTrue(stream.read(block))
            assertTrue(stream.read(block))
            assertTrue(block.take(12).all { it > 0 })
            assertTrue(block.drop(12).all { it == 0.toShort() })
            assertFalse(stream.read(block))
            assertFalse(stream.read(block))
        }
    }

    @Test fun emptyAndNativeRateStreamsHaveNoExtraBlock() {
        val block = ShortArray(2)
        DescriptorInput.PcmStream(Fragmented(byteArrayOf()), 8000, 1).use {
            assertFalse(it.read(block))
        }
        DescriptorInput.PcmStream(Fragmented(byteArrayOf(0, 64, 0, 32)), 16000, 1).use {
            assertTrue(it.read(block))
            assertArrayEquals(shortArrayOf(16383, 8191), block)
            assertFalse(it.read(block))
        }
    }
}
