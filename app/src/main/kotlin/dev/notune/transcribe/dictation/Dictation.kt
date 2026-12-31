package dev.notune.transcribe.dictation

import android.os.Process
import android.os.SystemClock
import android.util.Log
import dev.notune.transcribe.audio.AudioInput
import dev.notune.transcribe.engine.Engine
import dev.notune.transcribe.engine.EngineException
import dev.notune.transcribe.engine.TextJoiner
import dev.notune.transcribe.engine.Vad
import java.io.Closeable
import java.io.IOException
import kotlin.math.log10
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** How text arrives during a dictation. */
enum class StreamMode { OFF, HYBRID, PAUSE }

/** Live transcript while a streaming dictation is running. */
data class LiveText(
    /** Finalized clauses that will no longer change. */
    val chunks: List<String> = emptyList(),
    /** In-flight draft for the clause currently being spoken. */
    val draft: String = "",
) {
    val committed: String get() = TextJoiner.join(chunks)
    val combined: String get() = TextJoiner.join(chunks + draft)
}

internal interface SpeechBackend {
    fun hold(): Closeable
    fun warmUp()
    suspend fun transcribe(pcm: FloatArray, languageHint: String?, allowRetry: Boolean): String
    suspend fun openStream(languageHint: String?): StreamHandle?
    fun closeStream()

    interface StreamHandle {
        suspend fun feed(pcm: FloatArray): String
        suspend fun finish(): String
    }
}

internal interface VoiceDetector : Closeable {
    fun probability(frame: FloatArray): Float
}

private class EngineSpeechBackend(private val engine: Engine) : SpeechBackend {
    override fun hold(): Closeable = engine.hold(Engine.Priority.DICTATION)
    override fun warmUp() = engine.warmUp()
    override suspend fun transcribe(pcm: FloatArray, languageHint: String?, allowRetry: Boolean): String =
        engine.transcribe(pcm, Engine.Priority.DICTATION, languageHint, allowRetry = allowRetry)

    override suspend fun openStream(languageHint: String?): SpeechBackend.StreamHandle? {
        val stream = engine.openStream(Engine.Priority.DICTATION, languageHint) ?: return null
        return object : SpeechBackend.StreamHandle {
            override suspend fun feed(pcm: FloatArray): String = stream.feed(pcm)
            override suspend fun finish(): String = stream.finish()
        }
    }

    override fun closeStream() = engine.closeStream()
}

private class VadDetector(private val vad: Vad) : VoiceDetector {
    override fun probability(frame: FloatArray): Float = vad.probability(frame)
    override fun close() = vad.close()
}

/**
 * One dictation, from opening the microphone to the finished text.
 *
 * Speech is turned into text piece by piece while the user still talks, so a
 * long dictation is ready soon after it ends. When [Options.streamMode] is not
 * [StreamMode.OFF], clauses and optional live drafts are published through
 * [liveText] and [textSoFar] as the user speaks, using native streaming when
 * the active model supports it and adaptive windowed streaming on all other
 * models.
 */
class Dictation internal constructor(
    private val backend: SpeechBackend,
    private val openVad: () -> VoiceDetector,
    private val input: AudioInput,
    private val options: Options,
    private val scope: CoroutineScope,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    constructor(
        engine: Engine,
        openVad: () -> Vad,
        input: AudioInput,
        options: Options,
        scope: CoroutineScope,
    ) : this(EngineSpeechBackend(engine), { VadDetector(openVad()) }, input, options, scope)

    data class Options(
        /** Stop by itself after this much silence following speech. */
        val stopAfterSilence: Float? = null,
        /** Give up when nobody says anything for this long. */
        val giveUpAfter: Float? = null,
        val languageHint: String? = null,
        val dictionary: String = "",
        val streamMode: StreamMode = StreamMode.OFF,
    )

    enum class Problem { MICROPHONE, MICROPHONE_SILENT, NO_MODEL, MODEL, RECOGNITION }

    sealed interface State {
        data object Recording : State
        data object Transcribing : State
    }

    sealed interface Finished : State {
        data class Text(val text: String, val review: SpellingReview? = null) : Finished
        data object Nothing : Finished
        data object Cancelled : Finished

        /** [canRetry]: the recording is still in memory. */
        data class Failed(val problem: Problem, val canRetry: Boolean) : Finished
    }

    val streaming: Boolean get() = options.streamMode != StreamMode.OFF

    private val _state = MutableStateFlow<State>(State.Recording)
    val state: StateFlow<State> = _state

    private val _level = MutableStateFlow(0f)

    /** Loudness from 0 to 1, for the level display. */
    val level: StateFlow<Float> = _level

    private val _heardSpeech = MutableStateFlow(false)
    val heardSpeech: StateFlow<Boolean> = _heardSpeech

    private val _textSoFar = MutableStateFlow("")
    val textSoFar: StateFlow<String> = _textSoFar

    private val _liveText = MutableStateFlow(LiveText())
    val liveText: StateFlow<LiveText> = _liveText

    private val frames = Channel<ShortArray>(Channel.UNLIMITED)
    private val pieces = Channel<ShortArray>(Channel.UNLIMITED)
    private val texts = mutableListOf<String>()
    private val unfinished = ArrayDeque<ShortArray>()  // what a failed run left over
    private var hold: Closeable? = null
    private var work: Job? = null

    @Volatile private var stopping = false
    @Volatile private var cancelled = false
    @Volatile private var silent = true  // nothing but zeros so far
    @Volatile private var inputProblem: Problem? = null

    fun start() {
        hold = backend.hold()
        backend.warmUp()
        Thread({ record() }, "recorder").start()
        work = scope.launch(Dispatchers.Default) {
            if (streaming) {
                runStreaming()
            } else {
                launch { split() }
                transcribe()
            }
        }
    }

    /** The user is done speaking. */
    fun stop() {
        stopping = true
    }

    fun cancel() {
        cancelled = true
        stopping = true
        work?.cancel()
        finish(Finished.Cancelled)
    }

    /** Try again with the recording of a failed attempt. */
    fun retry() {
        if ((state.value as? Finished.Failed)?.canRetry != true) return
        _state.value = State.Transcribing
        hold = backend.hold()
        work = scope.launch(Dispatchers.Default) { transcribe() }
    }

    suspend fun await(): Finished = state.first { it is Finished } as Finished

    private fun record() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        try {
            input.open().use { stream ->
                var tail = TAIL_FRAMES
                while (!cancelled) {
                    // The last word is often still on its way when the user taps stop.
                    if (stopping && tail-- <= 0) break
                    val frame = ShortArray(Vad.FRAME)
                    if (!stream.read(frame)) break
                    if (silent && frame.any { it.toInt() != 0 }) silent = false
                    _level.value = loudness(frame)
                    frames.trySend(frame)
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "recording: ${e.message}")
            inputProblem = Problem.MICROPHONE
        } finally {
            _level.value = 0f
            _state.compareAndSet(State.Recording, State.Transcribing)
            frames.close()
        }
    }

    private suspend fun split() {
        val recording = Recording()
        val segmenter = Segmenter(Vad.FRAME)
        val samples = FloatArray(Vad.FRAME)
        // Without the detector, loudness has to do: words matter more than neat cuts.
        val detector = try {
            openVad()
        } catch (e: Exception) {
            Log.e(TAG, "voice detection: ${e.message}")
            null
        }
        try {
            detector.use { vad ->
                for (frame in frames) {
                    recording.add(frame)
                    for (i in frame.indices) samples[i] = frame[i] / 32768f
                    val probability = vad?.probability(samples) ?: if (loudness(frame) > 0.2f) 1f else 0f
                    segmenter.add(probability)?.let { pieces.send(recording.copy(it.ranges)) }
                    recording.dropBefore(segmenter.neededFrom)
                    if (segmenter.heardSpeech) _heardSpeech.value = true

                    val silence = segmenter.silentFrames * Vad.FRAME / 16_000f
                    val limit = if (segmenter.heardSpeech) options.stopAfterSilence else options.giveUpAfter
                    if (limit != null && silence >= limit) stop()
                }
                segmenter.finish()?.let { pieces.send(recording.copy(it.ranges)) }
            }
        } finally {
            pieces.close()
        }
    }

    private suspend fun transcribe() {
        var problem: Problem? = null
        try {
            while (unfinished.isNotEmpty()) {
                val text = backend.transcribe(unfinished.first().toFloats(), options.languageHint, allowRetry = true)
                unfinished.removeFirst()
                commitChunk(text)
            }
            for (piece in pieces) {
                unfinished += piece  // safe until its text is there
                val text = backend.transcribe(piece.toFloats(), options.languageHint, allowRetry = true)
                unfinished.removeLast()
                commitChunk(text)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "transcribing: ${e.message}")
            problem = classifyProblem(e)
            // Keep listening; the user may be in the middle of a sentence.
            for (piece in pieces) unfinished += piece
        }
        complete(problem)
    }

    private suspend fun runStreaming() {
        val window = ArrayDeque<ShortArray>()
        val speech = ArrayDeque<Float>()
        val floats = FloatArray(Vad.FRAME)
        var speaking = false
        var hasSpeech = false
        var strongFrames = 0
        var voicedFrames = 0
        var silentFrames = 0
        var clauseFrames = 0
        var everHeardSpeech = false

        var stream: SpeechBackend.StreamHandle? = null
        var supportsStream: Boolean? = null
        var unfed = 0

        var lastPreviewFrames = 0
        var lastPreviewText = ""
        var nextPreviewAt = 0L
        var clauseLimit = STREAM_MAX_CLAUSE
        var problem: Problem? = null

        fun trimTo(keep: Int) {
            while (window.size > keep) {
                window.removeFirst()
                speech.removeFirst()
            }
        }

        fun resetClause() {
            trimTo(STREAM_PADDING)
            speaking = false
            hasSpeech = false
            strongFrames = 0
            voicedFrames = 0
            clauseFrames = 0
            unfed = window.size
            lastPreviewFrames = 0
            lastPreviewText = ""
        }

        fun dropFront(count: Int) {
            repeat(count.coerceIn(0, window.size)) {
                window.removeFirst()
                speech.removeFirst()
            }
            var spk = false
            var has = false
            var strong = 0
            var voiced = 0
            for (p in speech) {
                spk = if (spk) p >= Segmenter.STAY else p >= Segmenter.ENTER
                if (spk) {
                    has = true
                    voiced++
                    if (p >= Segmenter.STRONG) strong++
                }
            }
            speaking = spk
            hasSpeech = has
            strongFrames = strong
            voicedFrames = voiced
            clauseFrames = if (has) window.size else 0
            unfed = window.size
            lastPreviewFrames = 0
            lastPreviewText = ""
        }

        fun hasSpokenClause(): Boolean = strongFrames >= 2 || voicedFrames >= 10

        fun joinShorts(count: Int): ShortArray {
            val take = count.coerceIn(0, window.size)
            val out = ShortArray(take * Vad.FRAME)
            for (i in 0 until take) window[i].copyInto(out, i * Vad.FRAME)
            return out
        }

        fun joinTailFloats(count: Int): FloatArray {
            val take = count.coerceIn(0, window.size)
            val start = window.size - take
            val out = FloatArray(take * Vad.FRAME)
            for (i in 0 until take) {
                val frame = window[start + i]
                val base = i * Vad.FRAME
                for (j in frame.indices) out[base + j] = frame[j] / 32768f
            }
            return out
        }

        fun canReusePreview(count: Int): Boolean {
            if (lastPreviewText.isBlank() || lastPreviewFrames <= STREAM_PREVIEW_TAIL_MARGIN || lastPreviewFrames > count) {
                return false
            }
            val tailStart = lastPreviewFrames - STREAM_PREVIEW_TAIL_MARGIN
            for (i in tailStart until count) {
                if (speech[i] >= Segmenter.STAY) return false
            }
            return true
        }

        suspend fun commitWindow(count: Int): Boolean {
            if (canReusePreview(count)) {
                commitChunk(lastPreviewText)
                return true
            }
            val pcm = joinShorts(count)
            unfinished += pcm
            return try {
                val text = backend.transcribe(pcm.toFloats(), options.languageHint, allowRetry = true)
                unfinished.removeLast()
                commitChunk(text)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "streaming commit: ${e.message}")
                problem = classifyProblem(e)
                false
            }
        }

        fun accept(frame: ShortArray, vad: VoiceDetector?) {
            for (i in frame.indices) floats[i] = frame[i] / 32768f
            val probability = vad?.probability(floats) ?: if (loudness(frame) > 0.2f) 1f else 0f
            window += frame
            speech += probability
            unfed++
            speaking = if (speaking) probability >= Segmenter.STAY else probability >= Segmenter.ENTER
            if (speaking) {
                silentFrames = 0
                if (!hasSpeech) clauseFrames = window.size else clauseFrames++
                hasSpeech = true
                voicedFrames++
                if (probability >= Segmenter.STRONG && ++strongFrames >= 2) {
                    everHeardSpeech = true
                    _heardSpeech.value = true
                }
            } else {
                silentFrames++
                if (hasSpeech) clauseFrames++
            }
            if (!hasSpeech) {
                trimTo(STREAM_PADDING)
                unfed = window.size
            }
            val silence = silentFrames * Vad.FRAME / 16_000f
            val limit = if (everHeardSpeech) options.stopAfterSilence else options.giveUpAfter
            if (limit != null && silence >= limit) stop()
        }

        val detector = try {
            openVad()
        } catch (e: Exception) {
            Log.e(TAG, "voice detection: ${e.message}")
            null
        }
        try {
            detector.use { vad ->
                while (!cancelled) {
                    val first = frames.receiveCatching().getOrNull() ?: break
                    accept(first, vad)
                    while (true) {
                        val next = frames.tryReceive().getOrNull() ?: break
                        accept(next, vad)
                    }
                    if (!hasSpeech) continue

                    if (supportsStream == null || (supportsStream == true && stream == null)) {
                        try {
                            stream = backend.openStream(options.languageHint)
                            supportsStream = stream != null
                            unfed = window.size
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.e(TAG, "streaming open: ${e.message}")
                            problem = classifyProblem(e)
                            break
                        }
                    }

                    if (supportsStream == true) {
                        val live = stream ?: continue
                        val pause = silentFrames >= STREAM_PAUSE_FRAMES
                        val maxHit = clauseFrames >= STREAM_LIVE_MAX_CLAUSE
                        if (unfed < STREAM_LIVE_CHUNK && !pause && !maxHit) continue
                        try {
                            val partial = if (unfed > 0) {
                                val chunk = joinTailFloats(unfed)
                                unfed = 0
                                trimTo(STREAM_PADDING)
                                live.feed(chunk)
                            } else {
                                ""
                            }
                            if (pause || maxHit) {
                                val done = live.finish().ifBlank { partial }
                                commitChunk(done)
                                stream = null
                                resetClause()
                            } else if (options.streamMode == StreamMode.HYBRID && partial.isNotBlank()) {
                                setDraft(partial)
                            }
                        } catch (_: Engine.Lost) {
                            stream = null
                            supportsStream = null
                            setDraft("")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.e(TAG, "streaming feed: ${e.message}")
                            problem = classifyProblem(e)
                            break
                        }
                    } else {
                        val pause = silentFrames >= STREAM_PAUSE_FRAMES
                        val maxHit = window.size >= clauseLimit
                        val now = clock()
                        when {
                            pause -> {
                                if (hasSpokenClause()) {
                                    if (!commitWindow(window.size)) break
                                }
                                setDraft("")
                                resetClause()
                            }
                            maxHit -> {
                                val cut = weakestPoint(speech)
                                if (hasSpokenClause()) {
                                    if (!commitWindow(cut)) break
                                }
                                setDraft("")
                                dropFront(cut)
                            }
                            options.streamMode == StreamMode.HYBRID &&
                                !stopping &&
                                hasSpokenClause() &&
                                window.size >= STREAM_MIN_PREVIEW &&
                                window.size > lastPreviewFrames &&
                                now >= nextPreviewAt -> {
                                val count = window.size
                                val pcm = joinShorts(count).toFloats()
                                val started = clock()
                                try {
                                    val guess = backend.transcribe(pcm, options.languageHint, allowRetry = false)
                                    val took = (clock() - started).coerceAtLeast(1L)
                                    lastPreviewFrames = count
                                    lastPreviewText = guess.trim()
                                    nextPreviewAt = clock() + (took * 1.15f).toLong()
                                        .coerceIn(STREAM_MIN_PREVIEW_GAP_MS, STREAM_MAX_PREVIEW_GAP_MS)
                                    val affordable = count * 4000L / took
                                    clauseLimit = affordable.toInt().coerceIn(STREAM_MIN_CLAUSE, STREAM_MAX_CLAUSE)
                                    if (lastPreviewText.isNotEmpty() && !cancelled) setDraft(lastPreviewText)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    val p = classifyProblem(e)
                                    if (p == Problem.NO_MODEL || p == Problem.MODEL) {
                                        problem = p
                                        break
                                    }
                                    Log.w(TAG, "streaming preview skipped: ${e.message}")
                                    nextPreviewAt = clock() + STREAM_MIN_PREVIEW_GAP_MS
                                }
                            }
                        }
                    }
                }

                // Drain and commit the final clause once recording ends cleanly.
                if (!cancelled && problem == null && hasSpeech && hasSpokenClause()) {
                    val live = if (supportsStream == true) stream else null
                    if (live != null) {
                        try {
                            val partial = if (unfed > 0) live.feed(joinTailFloats(unfed)) else ""
                            val done = live.finish().ifBlank { partial }
                            commitChunk(done)
                            stream = null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.e(TAG, "streaming finish: ${e.message}")
                            problem = classifyProblem(e)
                        }
                    } else {
                        val trimSilence = maxOf(0, silentFrames - STREAM_PADDING)
                        val count = (window.size - trimSilence).coerceAtLeast(1)
                        commitWindow(count)
                    }
                }
            }
        } finally {
            if (supportsStream == true) backend.closeStream()
            setDraft("")
        }
        complete(problem)
    }

    private fun commitChunk(chunk: String) {
        val clean = chunk.trim()
        if (clean.isEmpty()) return
        texts += clean
        val live = LiveText(chunks = texts.toList(), draft = "")
        _liveText.value = live
        _textSoFar.value = live.combined
    }

    private fun setDraft(draft: String) {
        val clean = draft.trim()
        val live = LiveText(chunks = texts.toList(), draft = clean)
        _liveText.value = live
        _textSoFar.value = live.combined
    }

    private fun classifyProblem(e: Exception): Problem = when ((e as? EngineException)?.reason) {
        EngineException.Reason.NO_MODEL -> Problem.NO_MODEL
        EngineException.Reason.MODEL_DOES_NOT_LOAD -> Problem.MODEL
        else -> Problem.RECOGNITION
    }

    private fun complete(problem: Problem?) {
        if (cancelled) {
            finish(Finished.Cancelled)
            return
        }
        val text = TextJoiner.join(texts)
        val review = if (!streaming) PersonalDictionary.review(text, options.dictionary) else null
        finish(
            when {
                problem != null -> Finished.Failed(problem, canRetry = unfinished.isNotEmpty())
                text.isNotEmpty() -> Finished.Text(text, review)
                inputProblem != null -> Finished.Failed(inputProblem!!, canRetry = false)
                silent -> Finished.Failed(Problem.MICROPHONE_SILENT, canRetry = false)
                else -> Finished.Nothing
            },
        )
    }

    private fun finish(result: Finished) {
        synchronized(this) {
            if (state.value is Finished) return
            _state.value = result
        }
        hold?.close()
    }

    companion object {
        private const val TAG = "OfflineVoice"
        private const val TAIL_FRAMES = 8  // a quarter of a second

        // Streaming parameters in frames of 32 ms (512 samples at 16 kHz).
        internal const val STREAM_PADDING = 10           // 0.32 s pre/post speech padding
        internal const val STREAM_PAUSE_FRAMES = 24      // 0.77 s short pause commits clause
        internal const val STREAM_MIN_PREVIEW = 28       // 0.90 s before first preview
        internal const val STREAM_MIN_CLAUSE = 188       // 6.0 s minimum forced-cut window
        internal const val STREAM_MAX_CLAUSE = 375       // 12.0 s maximum forced-cut window
        internal const val STREAM_LIVE_CHUNK = 10        // 0.32 s feed step for native streams
        internal const val STREAM_LIVE_MAX_CLAUSE = 375  // 12.0 s clause rollover on native streams
        internal const val STREAM_PREVIEW_TAIL_MARGIN = 5 // 0.16 s trailing silence to reuse preview
        internal const val STREAM_MIN_PREVIEW_GAP_MS = 700L
        internal const val STREAM_MAX_PREVIEW_GAP_MS = 4500L

        internal fun weakestPoint(speech: ArrayDeque<Float>): Int {
            val end = speech.size - 2
            val from = maxOf(STREAM_PADDING, end * 3 / 5)
            if (from >= end) return (speech.size * 2 / 3).coerceIn(1, speech.size)
            return (from until end).minBy { speech[it - 1] + 2 * speech[it] + speech[it + 1] } + 1
        }

        /** From -60 dB (0) to -15 dB (1). */
        internal fun loudness(frame: ShortArray): Float {
            var sum = 0.0
            for (sample in frame) sum += sample.toDouble() * sample
            val decibels = 20 * log10(sqrt(sum / frame.size) / 32768 + 1e-9)
            return ((decibels + 60) / 45).toFloat().coerceIn(0f, 1f)
        }
    }
}
