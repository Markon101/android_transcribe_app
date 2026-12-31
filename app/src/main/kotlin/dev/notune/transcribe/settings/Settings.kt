package dev.notune.transcribe.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.notune.transcribe.audio.MicMix
import dev.notune.transcribe.audio.MicOptions
import dev.notune.transcribe.audio.MicSource
import dev.notune.transcribe.dictation.StreamMode
import dev.notune.transcribe.engine.LanguageChoice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Everything the user can choose. Each value is live: a change applies everywhere at once. */
class Settings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** One stored value. Reading never blocks and never fails. */
    // Non-inner class so Compose's ClassStabilityTransformer always emits $stable,
    // even when Settings.kt is compiled incrementally without SettingsScreen.kt.
    class Value<T> internal constructor(
        private val prefs: SharedPreferences,
        read: SharedPreferences.() -> T,
        private val write: SharedPreferences.Editor.(T) -> Unit,
    ) {
        private val state = MutableStateFlow(prefs.read())
        val flow: StateFlow<T> = state.asStateFlow()
        var value: T
            get() = state.value
            set(new) {
                state.value = new
                prefs.edit { write(new) }
            }
    }

    private fun <T> value(read: SharedPreferences.() -> T, write: SharedPreferences.Editor.(T) -> Unit) =
        Value(prefs, read, write)

    private fun switch(key: String, default: Boolean) =
        value({ getBoolean(key, default) }, { putBoolean(key, it) })

    val micSource = value(
        { MicSource.entries.firstOrNull { it.name == getString("mic_source", null) } ?: MicSource.AUTO },
        { putString("mic_source", it.name) },
    )
    val micMix = value(
        { MicMix.entries.firstOrNull { it.name == getString("mic_mix", null) } ?: MicMix.AVERAGE },
        { putString("mic_mix", it.name) },
    )
    val micGain = value({ getInt("mic_gain_db", 0).coerceIn(-12, 12) }, { putInt("mic_gain_db", it) })
    val micLowCut = switch("mic_low_cut", false)
    fun micOptions() = MicOptions(micSource.value, micMix.value, micLowCut.value, micGain.value)

    val mossRetry = switch("moss_retry_empty", false)
    val reviewWords = switch("review_words", false)
    val dictionary = value({ getString("dictionary", null).orEmpty() }, { putString("dictionary", it) })
    val streamMode = value(
        { StreamMode.entries.firstOrNull { it.name == getString("stream_mode", null) } ?: StreamMode.OFF },
        { putString("stream_mode", it.name) },
    )

    val recordOnOpen = switch("record_on_open", false)
    val hexagon = switch("astra_hexagon", true)
    val stopAfterPause = switch("stop_after_pause", false)
    val pauseOtherAudio = switch("pause_other_audio", true)
    val recordWhenHidden = switch("record_when_hidden", false)
    val selectInsertedText = switch("select_inserted_text", false)
    val translate = switch("translate", false)

    /** The user does not want this app to be the default for voice input. */
    val defaultSkipped = switch("default_skipped", false)

    /** A language code, or [LanguageChoice.AUTOMATIC]. */
    val language = value({ getString("language", null) ?: LanguageChoice.AUTOMATIC }, { putString("language", it) })

    val subtitleLines = value(
        { getInt("subtitle_lines", 2).coerceIn(SUBTITLE_LINES) },
        { putInt("subtitle_lines", it.coerceIn(SUBTITLE_LINES)) },
    )

    val theme = value(
        { Theme.entries.firstOrNull { it.name == getString("theme", null) } ?: Theme.SYSTEM },
        { putString("theme", it.name) },
    )

    enum class Theme { SYSTEM, LIGHT, DARK }

    companion object {
        val SUBTITLE_LINES = 1..6
    }
}
