package dev.notune.transcribe.keyboard

import android.Manifest
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import dev.notune.transcribe.dictation.SpellingReview
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.unit.dp
import dev.notune.transcribe.app
import dev.notune.transcribe.dictation.Dictation
import dev.notune.transcribe.dictation.Dictation.Finished
import dev.notune.transcribe.dictation.Dictation.State
import dev.notune.transcribe.dictation.DictationService
import dev.notune.transcribe.engine.TextJoiner
import dev.notune.transcribe.ui.MainActivity
import dev.notune.transcribe.ui.ServiceView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** A keyboard for dictation: one big button and the few keys that go with it. */
open class VoiceKeyboard : InputMethodService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val host = ServiceView()
    private val editor = Editor(this)
    private val keys = KeyboardState()

    private var shown = false
    private var field = 0  // counts up whenever another text field gets the focus
    private var reviewField = -1
    private var reviewThenSwitch = false
    private var streamedDictation: Dictation? = null
    private var committedChunks = 0
    private var watching: Job? = null

    override fun onCreate() {
        super.onCreate()
        scope.launch { app.pendingText.text.collect { keys.pending.value = it } }
    }

    override fun onCreateInputView(): View {
        window.window?.decorView?.let(host::attachTo)
        return host.create(this) {
            Keyboard(
                state = keys,
                window = window.window,
                onRecord = ::onRecord,
                onCancel = ::onCancel,
                onSwitch = ::onSwitch,
                onSpace = editor::space,
                onBackspace = editor::backspace,
                onEnter = editor::enter,
                spaceSlide = KeySlide(10.dp, editor::beginSlide, editor::slideCursor, editor::endSlide),
                backspaceSlide = KeySlide(16.dp, editor::beginSlide, editor::slideDelete, editor::endSlide, onlyLeft = true),
                onInsertPending = ::insertPending,
                onDismissPending = { app.pendingText.take() },
                onFix = ::openApp,
                onReview = ::decideSpelling,
            )
        }
    }

    // A small voice keyboard never needs the whole screen, and it is just as
    // useful next to a real keyboard.
    override fun onEvaluateFullscreenMode() = false

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return true
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        if (!restarting) {
            preserveReview()
            keys.streamDraft.value = ""
            field++
            editor.onNewField()
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        keys.enterAction.value = Editor.enterAction(info)
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        editor.onSelectionChanged(newSelStart, newSelEnd, candidatesStart, candidatesEnd)
    }

    override fun onWindowShown() {
        super.onWindowShown()
        if (host.isOutdated(this)) setInputView(onCreateInputView())
        host.visible = true
        keys.missing.value = missing()
        if (shown) return
        shown = true
        val busy = watching?.isActive == true
        // Clears an old message, but not a recording that can still be saved.
        if (!busy && (keys.dictation.value?.state?.value as? Finished.Failed)?.canRetry != true) keys.dictation.value = null
        if (!busy && app.settings.recordOnOpen.value && keys.missing.value == null) record()
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        host.visible = false
        if (!shown) return
        shown = false
        preserveReview()
        editor.clearStreamDraft()
        keys.streamDraft.value = ""
        keys.release()
        keys.leaving.value = null  // the text could not be inserted now, so stay to offer it
        editor.endSlide(delete = false)
        val dictation = keys.dictation.value ?: return
        if (dictation.state.value == State.Recording && !app.settings.recordWhenHidden.value) dictation.stop()
    }

    private fun missing(): KeyboardState.Missing? = when {
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> KeyboardState.Missing.MICROPHONE
        app.models.selected() == null -> KeyboardState.Missing.MODEL
        else -> null
    }

    private fun onRecord() {
        if (keys.leaving.value != null || keys.review.value != null) return
        val dictation = keys.dictation.value
        when (val state = dictation?.state?.value) {
            State.Recording -> dictation.stop()
            State.Transcribing -> Unit
            is Finished.Failed -> if (state.canRetry) {
                dictation.retry()
                watch(dictation)
            } else {
                record()
            }
            else -> record()
        }
    }

    private fun record() {
        keys.missing.value = missing()
        if (keys.missing.value != null) return openApp()
        val dictation = app.dictations.start()
        keys.dictation.value = dictation
        window.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (app.settings.recordWhenHidden.value) {
            // Only possible while the keyboard is visible, so before it is needed.
            DictationService.onStopRecording = dictation::stop
            DictationService.start(this, recording = true)
        }
        watch(dictation)
    }

    /** Waits for the text and puts it into the field in which the dictation began. */
    private fun watch(dictation: Dictation) {
        val target = field
        if (dictation !== streamedDictation) {
            streamedDictation = dictation
            committedChunks = 0
        }
        watching?.cancel()
        watching = scope.launch {
            if (dictation.streaming) {
                val uncommitted = mutableListOf<String>()
                val liveJob = launch {
                    dictation.liveText.collect { live ->
                        val sameField = shown && field == target
                        while (committedChunks < live.chunks.size) {
                            val chunk = live.chunks[committedChunks++]
                            if (sameField && editor.commitStreamChunk(chunk)) {
                                keys.streamDraft.value = ""
                            } else {
                                uncommitted += chunk
                            }
                        }
                        if (live.draft.isEmpty()) {
                            if (sameField) editor.clearStreamDraft()
                            keys.streamDraft.value = ""
                        } else if (sameField && editor.setStreamDraft(live.draft)) {
                            keys.streamDraft.value = ""
                        } else if (sameField) {
                            keys.streamDraft.value = live.draft
                        } else {
                            keys.streamDraft.value = ""
                        }
                    }
                }
                val result = dictation.await()
                liveJob.cancel()
                keys.streamDraft.value = ""
                if (shown && field == target) editor.clearStreamDraft()
                keys.leaving.value?.let { delay(it + DOUBLE_TAP - SystemClock.uptimeMillis()) }
                onDictationOver()
                val leaving = keys.leaving.value != null
                keys.leaving.value = null
                val sameField = shown && field == target
                val allChunks = dictation.liveText.value.chunks
                while (committedChunks < allChunks.size) {
                    val chunk = allChunks[committedChunks++]
                    if (!sameField || !editor.commitStreamChunk(chunk)) uncommitted += chunk
                }
                if (uncommitted.isNotEmpty()) {
                    val leftover = TextJoiner.join(uncommitted)
                    if (leftover.isNotEmpty()) app.pendingText.add(leftover)
                } else if (leaving && (result is Finished.Text || result == Finished.Nothing)) {
                    switchAway()
                }
                return@launch
            }

            val result = dictation.await()
            // The second tap of a double tap must not land on the other keyboard.
            keys.leaving.value?.let { delay(it + DOUBLE_TAP - SystemClock.uptimeMillis()) }
            onDictationOver()
            val leaving = keys.leaving.value != null
            keys.leaving.value = null
            when (result) {
                is Finished.Text -> {
                    val sameField = shown && field == target
                    if (sameField && result.review != null && canReview() && !isTelevision()) {
                        reviewField = target
                        reviewThenSwitch = leaving
                        keys.review.value = result.review
                        return@launch
                    }
                    // The other keyboard would replace a selected text with the first letter typed.
                    val select = app.settings.selectInsertedText.value && !leaving
                    if (!sameField || !editor.insert(result.text, select)) {
                        app.pendingText.add(result.text)  // and stay, because it is offered here
                    } else if (leaving) {
                        switchAway()
                    }
                }
                Finished.Nothing -> if (leaving) switchAway()
                Finished.Cancelled, is Finished.Failed -> Unit
            }
        }
    }

    private fun canReview(): Boolean {
        val info = currentInputEditorInfo ?: return false
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0) return false
        if (info.inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
        return when (info.inputType and InputType.TYPE_MASK_VARIATION) {
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> false
            else -> app.settings.reviewWords.value
        }
    }

    private fun preserveReview() {
        val review = keys.review.value ?: return
        keys.review.value = null
        app.pendingText.add(review.original)
    }

    private fun decideSpelling(review: SpellingReview, choice: Boolean?) {
        if (keys.review.value !== review) return
        keys.review.value = null
        if (choice == null) return
        if (!shown || reviewField != field || !canReview()) {
            app.pendingText.add(review.original)
            return
        }
        val text = review.resolve(choice)
        if (!editor.insert(text, app.settings.selectInsertedText.value && !reviewThenSwitch)) {
            app.pendingText.add(text)
        } else if (reviewThenSwitch) switchAway()
    }

    private fun onDictationOver() {
        DictationService.stop()
        window.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun onCancel() {
        editor.clearStreamDraft()
        keys.streamDraft.value = ""
        keys.dictation.value?.cancel()
        keys.dictation.value = null
        keys.leaving.value = null
    }

    /**
     * Goes to the other keyboard once the text of a running dictation is inserted.
     * A double tap goes there without the text. A later second tap goes there at
     * once too, but the text is kept.
     */
    private fun onSwitch() {
        val dictation = keys.dictation.value
        if (dictation == null || watching?.isActive != true) return switchAway()
        val now = SystemClock.uptimeMillis()
        val asked = keys.leaving.value
        if (asked == null) {
            keys.leaving.value = now
            dictation.stop()
            return
        }
        if (now - asked < DOUBLE_TAP) {
            watching?.cancel()
            onCancel()
            onDictationOver()
        }
        keys.leaving.value = null
        switchAway()
    }

    private fun insertPending() {
        val text = app.pendingText.take() ?: return
        if (!editor.insert(text, select = false)) app.pendingText.add(text)
    }

    /** To the keyboard used before, or to any other; if there is none, at least out of the way. */
    private fun switchAway() {
        val manager = getSystemService(InputMethodManager::class.java)
        if (Build.VERSION.SDK_INT >= 28) {
            if (switchToPreviousInputMethod() || switchToNextInputMethod(false)) return
        } else {
            val token = window.window?.attributes?.token
            @Suppress("DEPRECATION")
            if (token != null && (manager.switchToLastInputMethod(token) || manager.switchToNextInputMethod(token, false))) return
        }
        val others = manager.enabledInputMethodList.any { it.packageName != packageName }
        when {
            others && !isTelevision() -> manager.showInputMethodPicker()
            others -> switchTo(manager.enabledInputMethodList.first { it.packageName != packageName }.id)
            else -> {
                requestHideSelf(0)
                try {
                    startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: ActivityNotFoundException) {
                    // Some televisions have no such page. The keyboard is out of the way at least.
                }
            }
        }
    }

    private fun switchTo(id: String) = switchInputMethod(id)

    private fun isTelevision() =
        getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

    /** To the place in the app where the missing thing can be added. */
    private fun openApp() {
        val screen = if (keys.missing.value == KeyboardState.Missing.MODEL) MainActivity.SCREEN_MODELS else null
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SCREEN, screen)
                .putExtra(MainActivity.EXTRA_ASK_MICROPHONE, keys.missing.value == KeyboardState.Missing.MICROPHONE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    // ---- Remote controls: a keyboard gets no focus, so it moves its own. ----

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (isInputViewShown && isTelevision() && keys.onRemoteKey(keyCode, down = true, repeat = event.repeatCount)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (isInputViewShown && isTelevision() && keys.onRemoteKey(keyCode, down = false, repeat = 0)) return true
        return super.onKeyUp(keyCode, event)
    }

    override fun onDestroy() {
        preserveReview()
        editor.clearStreamDraft()
        keys.streamDraft.value = ""
        // The text of a running dictation is kept, wherever the keyboard goes.
        val dictation = keys.dictation.value
        if (dictation != null && watching?.isActive == true) {
            val app = app
            val alreadyCommitted = if (dictation === streamedDictation) committedChunks else 0
            if (dictation.state.value == State.Recording) dictation.stop()
            DictationService.start(app, recording = false)  // Android soon freezes apps without one
            app.scope.launch(Dispatchers.Main) {
                val result = dictation.await()
                val remaining = if (dictation.streaming) {
                    TextJoiner.join(dictation.liveText.value.chunks.drop(alreadyCommitted))
                } else {
                    (result as? Finished.Text)?.text.orEmpty()
                }
                if (remaining.isNotEmpty()) app.pendingText.add(remaining)
                DictationService.stop()
            }
        }
        scope.cancel()
        host.destroy()
        super.onDestroy()
    }

    private companion object {
        /** Milliseconds from the first tap to the second. */
        const val DOUBLE_TAP = 400L
    }
}
