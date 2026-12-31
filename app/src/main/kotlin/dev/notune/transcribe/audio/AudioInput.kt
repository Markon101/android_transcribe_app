package dev.notune.transcribe.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A source of 16 kHz mono sound. */
fun interface AudioInput {
    /** Starts recording. Throws [IOException] when that is not possible. */
    fun open(): Stream

    interface Stream : Closeable {
        /** Fills [buffer] completely and returns true, or returns false at the end. */
        fun read(buffer: ShortArray): Boolean
    }
}

/** [context] may carry the identity of an app that we record for. */
class Microphone(private val context: Context, private val options: MicOptions = MicOptions()) : AudioInput {
    @SuppressLint("MissingPermission")
    override fun open(): MicStream {
        val stereo = options.source.stereo
        val rate = if (stereo) 48000 else RATE
        val mask = if (stereo) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val channels = if (stereo) 2 else 1
        val format = AudioFormat.Builder()
            .setSampleRate(rate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(mask)
            .build()
        val smallest = AudioRecord.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
        val sources = when (options.source) {
            MicSource.AUTO -> intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
            MicSource.MIC, MicSource.STEREO -> intArrayOf(MediaRecorder.AudioSource.MIC)
            MicSource.CAMCORDER -> intArrayOf(MediaRecorder.AudioSource.CAMCORDER)
            MicSource.UNPROCESSED -> intArrayOf(MediaRecorder.AudioSource.UNPROCESSED)
        }
        for (source in sources) {
            val record = try {
                AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(maxOf(smallest, 2 * rate * channels))
                    .apply { if (Build.VERSION.SDK_INT >= 31) setContext(context) }
                    .build()
            } catch (_: Exception) {
                continue
            }
            try {
                if (record.state == AudioRecord.STATE_INITIALIZED &&
                    record.sampleRate == rate && record.channelCount == channels
                ) {
                    record.startRecording()
                    if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        return MicStream(record, options)
                    }
                }
            } catch (_: IllegalStateException) {
                // Only Auto has an alternate source.
            } catch (_: SecurityException) {
                // The permission may change while opening.
            }
            record.release()
        }
        throw IOException("The microphone is not available")
    }

    companion object {
        const val RATE = 16_000
    }
}

/** Owns one AudioRecord. External audio, file input and subtitles bypass these settings. */
class MicStream internal constructor(private val record: AudioRecord, options: MicOptions) : AudioInput.Stream {
    private val input = RecordStream(record)
    private val filter = MicFilter(options)
    private val stereo = if (options.source.stereo) StereoInput(options.mix) else null

    private class StereoInput(val mix: MicMix) {
        val mixer = StereoMixer(mix)
        val resampler = Resampler(48000, Microphone.RATE)
        val interleaved = ShortArray(StereoMixer.FRAMES * 2)
        val ready = SampleQueue()
        var different = false

        fun read(input: RecordStream, buffer: ShortArray): Boolean {
            while (ready.size < buffer.size) {
                if (!input.read(interleaved)) return false
                if (!different) {
                    different = (0 until StereoMixer.FRAMES).any { interleaved[2*it] != interleaved[2*it+1] }
                }
                val mono = mixer.process(interleaved)
                val pcm = resampler.process(mono, mono.size)
                ready.add(ShortArray(pcm.size) { pcm[it].toInt().coerceIn(-32768, 32767).toShort() }, pcm.size)
            }
            ready.take(buffer)
            return true
        }
    }

    override fun read(buffer: ShortArray): Boolean {
        if (!(stereo?.read(input, buffer) ?: input.read(buffer))) return false
        filter.apply(buffer)
        return true
    }

    /** For a user-initiated check only. No samples, device names or identifiers persist. */
    fun describe(): String {
        val source = when (record.audioSource) {
            MediaRecorder.AudioSource.MIC -> "MIC"
            MediaRecorder.AudioSource.VOICE_RECOGNITION -> "VOICE_RECOGNITION"
            MediaRecorder.AudioSource.CAMCORDER -> "CAMCORDER"
            MediaRecorder.AudioSource.UNPROCESSED -> "UNPROCESSED"
            else -> "Source ${record.audioSource}"
        }
        val mapping = if (Build.VERSION.SDK_INT >= 28) runCatching {
            val mics = record.activeMicrophones
            val maps = mics.flatMap { it.channelMapping }
            val kind = when {
                maps.isEmpty() -> "mapping unknown"
                maps.any { it.second == android.media.MicrophoneInfo.CHANNEL_MAPPING_PROCESSED } -> "processed"
                else -> "direct mapping reported"
            }
            if (mics.isEmpty()) null else "${mics.size} active · $kind"
        }.getOrNull() else null
        val pair = stereo?.let { if (it.different) "Channels differ" else "Identical channels" }
        val steering = stereo?.takeIf { it.mix == MicMix.ALIGN || it.mix == MicMix.STEADY }?.let {
            "Delay changes during check · ${it.mixer.changes}"
        }
        return listOfNotNull("$source · ${record.sampleRate} Hz · ${record.channelCount} ch", mapping, pair, steering).joinToString("\n")
    }

    override fun close() = input.close()
}

internal class RecordStream(private val record: AudioRecord) : AudioInput.Stream {
    override fun read(buffer: ShortArray): Boolean {
        var done = 0
        while (done < buffer.size) {
            val n = record.read(buffer, done, buffer.size - done)
            if (n <= 0) return false
            done += n
        }
        return true
    }

    override fun close() {
        runCatching { record.stop() }
        record.release()
    }
}

/** Sound that another app hands over instead of letting us use the microphone. */
class DescriptorInput(
    private val descriptor: ParcelFileDescriptor,
    private val sampleRate: Int,
    private val channels: Int,
) : AudioInput {
    override fun open(): AudioInput.Stream =
        PcmStream(ParcelFileDescriptor.AutoCloseInputStream(descriptor), sampleRate, channels)

    internal class PcmStream(
        private val source: InputStream,
        sampleRate: Int,
        private val channels: Int,
    ) : AudioInput.Stream {
        private val resampler = Resampler(sampleRate, Microphone.RATE)
        private val bytes = ByteArray(4096 * 2 * channels)
        private var kept = 0
        private val ready = SampleQueue()

        private var ended = false

        private fun enqueue(out: FloatArray) {
            ready.add(ShortArray(out.size) { (out[it] * 32767f).toInt().coerceIn(-32768, 32767).toShort() }, out.size)
        }

        override fun read(buffer: ShortArray): Boolean {
            while (!ended && ready.size < buffer.size) {
                val n = source.read(bytes, kept, bytes.size - kept)
                if (n < 0) {
                    // Drain the filter once, even when the queue ended on a block boundary.
                    ended = true
                    enqueue(resampler.flush())
                    break
                }
                val total = kept + n
                val frames = total / (2 * channels)
                val samples = ByteBuffer.wrap(bytes, 0, total).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val mono = FloatArray(frames) { frame ->
                    var sum = 0f
                    for (channel in 0 until channels) sum += samples[frame * channels + channel]
                    sum / channels / 32768f
                }
                kept = total - frames * 2 * channels
                System.arraycopy(bytes, total - kept, bytes, 0, kept)
                enqueue(resampler.process(mono, frames))
            }
            if (ready.size == 0) return false
            if (ready.size < buffer.size) {
                val padding = buffer.size - ready.size
                ready.add(ShortArray(padding), padding)
            }
            ready.take(buffer)
            return true
        }

        override fun close() = source.close()
    }
}

/** A first-in, first-out buffer of samples. */
internal class SampleQueue {
    private var data = ShortArray(8192)
    private var start = 0
    var size = 0
        private set

    fun add(samples: ShortArray, count: Int) {
        if (start + size + count > data.size) {
            val target = if (size + count > data.size) ShortArray(maxOf(data.size * 2, size + count)) else data
            System.arraycopy(data, start, target, 0, size)
            data = target
            start = 0
        }
        System.arraycopy(samples, 0, data, start + size, count)
        size += count
    }

    fun take(out: ShortArray) {
        require(out.size <= size)
        System.arraycopy(data, start, out, 0, out.size)
        start += out.size
        size -= out.size
    }
}
