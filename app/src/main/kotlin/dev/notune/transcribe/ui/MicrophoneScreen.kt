package dev.notune.transcribe.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.notune.transcribe.app
import dev.notune.transcribe.audio.MicMix
import dev.notune.transcribe.audio.MicOptions
import dev.notune.transcribe.audio.MicSource
import dev.notune.transcribe.audio.Microphone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

internal fun MicSource.title() = when (this) {
    MicSource.AUTO -> "Automatic · 16 kHz mono"
    MicSource.MIC -> "Standard mic · 16 kHz mono"
    MicSource.STEREO -> "Stereo mic · 48 kHz"
    MicSource.CAMCORDER -> "Camcorder · 48 kHz stereo"
    MicSource.UNPROCESSED -> "Unprocessed request · 48 kHz stereo"
}

@Composable
internal fun MicrophoneScreen(activity: MainActivity) {
    val settings = activity.app.settings
    val source by settings.micSource.flow.collectAsStateWithLifecycle()
    val mix by settings.micMix.flow.collectAsStateWithLifecycle()
    val gain by settings.micGain.flow.collectAsStateWithLifecycle()
    val lowCut by settings.micLowCut.flow.collectAsStateWithLifecycle()
    val options = MicOptions(source, mix, lowCut, gain)
    val support = remember(activity) {
        when (activity.getSystemService(AudioManager::class.java)
            .getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)) {
            "true" -> "Android advertises support."
            "false" -> "Android reports no support."
            else -> "Android support is unknown."
        }
    }
    ScrollScreen("Microphone", activity::back) {
        Text("Changes apply to the next dictation. Files and playback subtitles keep their own audio.",
            style = MaterialTheme.typography.bodyMedium)
        SectionCard {
            SectionTitle("Input")
            Column(Modifier.selectableGroup().padding(horizontal = 20.dp)) {
                for (item in MicSource.entries) {
                    val detail = when (item) {
                        MicSource.AUTO -> "Default. Voice recognition with standard mic fallback."
                        MicSource.MIC -> "Use the standard Android microphone source."
                        MicSource.STEREO -> "Try both channels for speech at different angles."
                        MicSource.CAMCORDER -> "Try the camera audio profile. No video is recorded."
                        MicSource.UNPROCESSED -> "$support Android may still mix or process the signals."
                    }
                    Choice(item.title(), detail, source == item) { settings.micSource.value = item }
                }
            }
        }
        if (source.stereo) {
            SectionCard {
                SectionTitle("Stereo to mono")
                Column(Modifier.selectableGroup().padding(horizontal = 20.dp)) {
                    Choice("Average", "Blend both channels equally.", mix == MicMix.AVERAGE) { settings.micMix.value = MicMix.AVERAGE }
                    Choice("Align and mix · experimental", "Estimate the time difference before blending. Try Average if speech sounds unstable.",
                        mix == MicMix.ALIGN) { settings.micMix.value = MicMix.ALIGN }
                    Choice("Steady alignment · experimental", "Hold direction during quiet pauses. Start with a short pause for a better noise estimate.",
                        mix == MicMix.STEADY) { settings.micMix.value = MicMix.STEADY }
                    Choice("First channel", null, mix == MicMix.FIRST) { settings.micMix.value = MicMix.FIRST }
                    Choice("Second channel", null, mix == MicMix.SECOND) { settings.micMix.value = MicMix.SECOND }
                }
            }
        }
        SectionCard {
            SectionTitle("Processing")
            SwitchRow("Reduce rumble", "Cut low frequencies below 80 Hz.", null, lowCut) { settings.micLowCut.value = it }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text("Input gain   ${if (gain > 0) "+" else ""}$gain dB", style = MaterialTheme.typography.bodyLarge)
                Slider(gain.toFloat(), { settings.micGain.value = it.roundToInt() },
                    modifier = Modifier.semantics { contentDescription = "Input gain in decibels" },
                    valueRange = -12f..12f, steps = 23)
                Text("Boosting also raises noise. Lower the gain if the check shows clipping.",
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
        MicCheck(activity, options)
        TextButton(onClick = {
            settings.micSource.value = MicSource.AUTO
            settings.micMix.value = MicMix.AVERAGE
            settings.micLowCut.value = false
            settings.micGain.value = 0
        }) { Text("Restore microphone defaults") }
    }
}

@Composable
private fun MicCheck(activity: MainActivity, options: MicOptions) {
    var testing by remember(options) { mutableStateOf(false) }
    var report by remember(options) { mutableStateOf<String?>(null) }
    LaunchedEffect(testing, options) {
        if (!testing) return@LaunchedEffect
        report = try {
            withContext(Dispatchers.IO) {
                Microphone(activity, options).open().use { stream ->
                    val block = ShortArray(320)
                    var peak = 0
                    repeat(100) {
                        ensureActive()
                        if (!MainActivity.visible || !stream.read(block)) throw java.io.IOException()
                        for (x in block) peak = maxOf(peak, abs(x.toInt()))
                    }
                    val level = when {
                        peak == 0 -> "No signal"
                        peak >= 32767 -> "Peak at full scale · possible clipping"
                        else -> "Output peak ${(20 * log10(peak / 32768.0)).roundToInt()} dBFS"
                    }
                    stream.describe() + "\n" + level
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            "No usable input. Check microphone access, close other recorders or try Automatic."
        }
        testing = false
    }
    SectionCard {
        SectionTitle("Check this input")
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(if (testing) "Listening… speak now." else report ?: "Speak for two seconds. No playback, transcription or saved audio.",
                style = MaterialTheme.typography.bodyMedium)
            Button(onClick = {
                if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    activity.allowMicrophone()
                } else {
                    testing = true
                }
            }, enabled = !testing, modifier = Modifier.padding(top = 8.dp)) { Text("Check microphone") }
        }
    }
}
