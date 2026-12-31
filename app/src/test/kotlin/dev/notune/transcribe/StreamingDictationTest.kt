package dev.notune.transcribe

import android.text.InputType
import android.view.inputmethod.EditorInfo
import dev.notune.transcribe.audio.AudioInput
import dev.notune.transcribe.dictation.Dictation
import dev.notune.transcribe.dictation.LiveText
import dev.notune.transcribe.dictation.SpeechBackend
import dev.notune.transcribe.dictation.StreamMode
import dev.notune.transcribe.dictation.VoiceDetector
import dev.notune.transcribe.engine.EngineException
import dev.notune.transcribe.engine.Vad
import dev.notune.transcribe.keyboard.Editor
import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingDictationTest {
    /** Feeds a scripted sequence of frames, optionally pacing with a latch/delay. */
    private class ScriptedInput(
        private val frameProbs: List<Float>,
        private val onFrame: ((Int) -> Unit)? = null,
    ) : AudioInput {
        override fun open() = object : AudioInput.Stream {
            private var index = 0
            override fun read(buffer: ShortArray): Boolean {
                if (index >= frameProbs.size) return false
                val p = frameProbs[index]
                onFrame?.invoke(index)
                index++
                val amp: Short = if (p >= 0.5f) 4000 else 10
                buffer.fill(amp)
                return true
            }
            override fun close() = Unit
        }
    }

    private class ScriptedVad(private val probs: List<Float>) : VoiceDetector {
        private var i = 0
        override fun probability(frame: FloatArray): Float = probs.getOrElse(i++) { 0f }
        override fun close() = Unit
    }

    private fun runDictation(
        probs: List<Float>,
        backend: SpeechBackend,
        options: Dictation.Options,
        clock: () -> Long,
        onFrame: ((Int) -> Unit)? = null,
    ): Pair<Dictation.Finished, List<LiveText>> = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val history = CopyOnWriteArrayList<LiveText>()
        val dictation = Dictation(
            backend = backend,
            openVad = { ScriptedVad(probs) },
            input = ScriptedInput(probs, onFrame),
            options = options,
            scope = scope,
            clock = clock,
        )
        val collector = launch(Dispatchers.Default) {
            dictation.liveText.collect { history += it }
        }
        dictation.start()
        val finished = dictation.await()
        collector.cancel()
        scope.cancel()
        finished to history.toList()
    }

    @Test fun hybridWindowedStreamsDraftThenCommitsOnPause() {
        val now = AtomicLong(1000L)
        // 35 voiced frames (~1.12 s), then 28 silent frames (~0.90 s pause),
        // then 20 voiced frames (~0.64 s) before stream EOF.
        val probs = List(35) { 0.9f } + List(28) { 0.05f } + List(20) { 0.9f }
        val calls = CopyOnWriteArrayList<Boolean>() // allowRetry flag per call
        val backend = object : SpeechBackend {
            override fun hold() = Closeable {}
            override fun warmUp() = Unit
            override suspend fun transcribe(pcm: FloatArray, languageHint: String?, allowRetry: Boolean): String {
                calls += allowRetry
                now.addAndGet(200L)
                return if (!allowRetry) {
                    "Hello draft"
                } else if (calls.count { it } == 1) {
                    "Hello world."
                } else {
                    "Second phrase."
                }
            }
            override suspend fun openStream(languageHint: String?): SpeechBackend.StreamHandle? = null
            override fun closeStream() = Unit
        }

        // Pace frames slowly enough that preview fires before pause arrives.
        val (finished, history) = runDictation(
            probs = probs,
            backend = backend,
            options = Dictation.Options(streamMode = StreamMode.HYBRID),
            clock = { now.get() },
            onFrame = { idx ->
                if (idx == 32) {
                    now.addAndGet(1000L)
                    Thread.sleep(40)
                }
                if (idx == 62) Thread.sleep(40)
            },
        )

        assertTrue("expected Finished.Text, got $finished", finished is Dictation.Finished.Text)
        assertEquals("Hello world. Second phrase.", (finished as Dictation.Finished.Text).text)
        assertTrue("expected at least one mid-sentence preview call", calls.any { !it })
        assertTrue("expected live draft in history: $history", history.any { it.draft == "Hello draft" })
        assertTrue("expected first clause committed before finish", history.any { it.chunks == listOf("Hello world.") })
    }

    @Test fun pauseOnlyModeSkipsPreviewsAndCommitsOnPauses() {
        val now = AtomicLong(1000L)
        // Clause 1: 20 voiced + 26 silent pause; Clause 2: 20 voiced + EOF.
        val probs = List(20) { 0.9f } + List(26) { 0.02f } + List(20) { 0.9f }
        val previewCalls = AtomicInteger(0)
        val commitCalls = AtomicInteger(0)
        val backend = object : SpeechBackend {
            override fun hold() = Closeable {}
            override fun warmUp() = Unit
            override suspend fun transcribe(pcm: FloatArray, languageHint: String?, allowRetry: Boolean): String {
                if (!allowRetry) previewCalls.incrementAndGet()
                val n = commitCalls.incrementAndGet()
                return if (n == 1) "First clause." else "Second clause."
            }
            override suspend fun openStream(languageHint: String?): SpeechBackend.StreamHandle? = null
            override fun closeStream() = Unit
        }

        val (finished, _) = runDictation(
            probs = probs,
            backend = backend,
            options = Dictation.Options(streamMode = StreamMode.PAUSE),
            clock = { now.get() },
            onFrame = { idx -> if (idx == 45) Thread.sleep(30) },
        )

        assertEquals(0, previewCalls.get())
        assertEquals(2, commitCalls.get())
        assertTrue(finished is Dictation.Finished.Text)
        assertEquals("First clause. Second clause.", (finished as Dictation.Finished.Text).text)
    }

    @Test fun nativeStreamingModelFeedsDraftAndCommitsOnPause() {
        val now = AtomicLong(1000L)
        val probs = List(30) { 0.9f } + List(26) { 0.02f } + List(18) { 0.9f }
        val feeds = AtomicInteger(0)
        val finishes = AtomicInteger(0)
        val closed = AtomicInteger(0)
        val backend = object : SpeechBackend {
            override fun hold() = Closeable {}
            override fun warmUp() = Unit
            override suspend fun transcribe(pcm: FloatArray, languageHint: String?, allowRetry: Boolean): String =
                error("windowed transcribe must not run when native stream succeeds")
            override suspend fun openStream(languageHint: String?) = object : SpeechBackend.StreamHandle {
                private val clause = finishes.get() + 1
                override suspend fun feed(pcm: FloatArray): String {
                    feeds.incrementAndGet()
                    return if (clause == 1) "streaming word" else "next part"
                }
                override suspend fun finish(): String {
                    val n = finishes.incrementAndGet()
                    return if (n == 1) "Streaming words." else "Next part."
                }
            }
            override fun closeStream() {
                closed.incrementAndGet()
            }
        }

        val (finished, history) = runDictation(
            probs = probs,
            backend = backend,
            options = Dictation.Options(streamMode = StreamMode.HYBRID),
            clock = { now.get() },
            onFrame = { idx -> if (idx == 15 || idx == 55) Thread.sleep(25) },
        )

        assertTrue(finished is Dictation.Finished.Text)
        assertEquals("Streaming words. Next part.", (finished as Dictation.Finished.Text).text)
        assertTrue("expected native stream feeds", feeds.get() >= 2)
        assertEquals(2, finishes.get())
        assertTrue("expected closeStream called", closed.get() >= 1)
        assertTrue("expected live draft emitted", history.any { it.draft == "streaming word" })
    }

    @Test fun transientPreviewFailureDoesNotAbortRecording() {
        val now = AtomicLong(1000L)
        val probs = List(36) { 0.9f } + List(26) { 0.02f }
        val previewFailed = AtomicInteger(0)
        val backend = object : SpeechBackend {
            override fun hold() = Closeable {}
            override fun warmUp() = Unit
            override suspend fun transcribe(pcm: FloatArray, languageHint: String?, allowRetry: Boolean): String {
                if (!allowRetry) {
                    previewFailed.incrementAndGet()
                    throw EngineException(EngineException.Reason.FAILED, "transient preview miss")
                }
                return "Recovered final."
            }
            override suspend fun openStream(languageHint: String?): SpeechBackend.StreamHandle? = null
            override fun closeStream() = Unit
        }

        val (finished, _) = runDictation(
            probs = probs,
            backend = backend,
            options = Dictation.Options(streamMode = StreamMode.HYBRID),
            clock = { now.get() },
            onFrame = { idx -> if (idx == 32) { now.addAndGet(1000L); Thread.sleep(30) } },
        )

        assertTrue(finished is Dictation.Finished.Text)
        assertEquals("Recovered final.", (finished as Dictation.Finished.Text).text)
        assertTrue("expected preview failure to be exercised", previewFailed.get() >= 1)
    }

    @Test fun continuousSpeechCutsAtWeakestPointAndCommitsMultipleClauses() {
        val now = AtomicLong(1000L)
        // 420 frames (~13.4 s) with a brief dip around frame 300 so max-clause cut triggers cleanly.
        val probs = MutableList(420) { 0.9f }
        for (i in 295..302) probs[i] = 0.05f
        val commits = AtomicInteger(0)
        val backend = object : SpeechBackend {
            override fun hold() = Closeable {}
            override fun warmUp() = Unit
            override suspend fun transcribe(pcm: FloatArray, languageHint: String?, allowRetry: Boolean): String {
                val n = commits.incrementAndGet()
                return "Part $n."
            }
            override suspend fun openStream(languageHint: String?): SpeechBackend.StreamHandle? = null
            override fun closeStream() = Unit
        }

        val (finished, _) = runDictation(
            probs = probs,
            backend = backend,
            options = Dictation.Options(streamMode = StreamMode.PAUSE),
            clock = { now.get() },
        )

        assertTrue(finished is Dictation.Finished.Text)
        assertEquals("Part 1. Part 2.", (finished as Dictation.Finished.Text).text)
        assertEquals(2, commits.get())
    }

    @Test fun stopAfterSilenceStillFiresAfterPauseCommit() {
        val now = AtomicLong(1000L)
        // 18 voiced frames, then 120 silent frames (~3.84 s). stopAfterSilence = 2.0 s should stop early.
        val probs = List(18) { 0.9f } + List(120) { 0.01f }
        val readCount = AtomicInteger(0)
        val backend = object : SpeechBackend {
            override fun hold() = Closeable {}
            override fun warmUp() = Unit
            override suspend fun transcribe(pcm: FloatArray, languageHint: String?, allowRetry: Boolean): String = "Done."
            override suspend fun openStream(languageHint: String?): SpeechBackend.StreamHandle? = null
            override fun closeStream() = Unit
        }

        val (finished, _) = runDictation(
            probs = probs,
            backend = backend,
            options = Dictation.Options(stopAfterSilence = 2.0f, streamMode = StreamMode.PAUSE),
            clock = { now.get() },
            onFrame = { readCount.incrementAndGet(); Thread.sleep(1) },
        )

        assertTrue(finished is Dictation.Finished.Text)
        assertEquals("Done.", (finished as Dictation.Finished.Text).text)
        assertTrue("expected auto-stop before all 138 frames, read=${readCount.get()}", readCount.get() < 120)
    }

    @Test fun supportsComposingGuardsTerminalsNumbersAndPasswords() {
        assertFalse(Editor.supportsComposing(null))
        assertFalse(Editor.supportsComposing(EditorInfo().apply { inputType = InputType.TYPE_NULL }))
        assertFalse(Editor.supportsComposing(EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER }))
        assertFalse(Editor.supportsComposing(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }))
        assertFalse(Editor.supportsComposing(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        }))
        assertTrue(Editor.supportsComposing(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }))
        assertTrue(Editor.supportsComposing(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }))
    }
}
