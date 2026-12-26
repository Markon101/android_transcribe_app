package dev.notune.transcribe.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.notune.transcribe.app
import dev.notune.transcribe.dictation.PersonalDictionary
import dev.notune.transcribe.dictation.SpellingReview

@Composable
internal fun DictionaryScreen(activity: MainActivity) {
    val settings = activity.app.settings
    // Keep edits out of saved instance state. Save only on explicit confirmation.
    var draft by remember { mutableStateOf(settings.dictionary.value) }
    var enabled by remember { mutableStateOf(settings.reviewWords.value) }
    var confirm by remember { mutableStateOf(false) }
    val normalized = remember(draft) { PersonalDictionary.normalize(draft) }
    val dirty = draft != settings.dictionary.value || enabled != settings.reviewWords.value
    val leave = { if (dirty) confirm = true else activity.back() }
    BackHandler(onBack = leave)
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Discard changes?") },
        confirmButton = { TextButton(onClick = activity::back) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep editing") } },
    )
    ScrollScreen("Personal dictionary", leave) {
        SectionCard {
            SwitchRow("Review spellings", "Ask before inserting a suggested spelling in the keyboard or voice panel.", null, enabled) { enabled = it }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Use one name or term per line. For a specific spoken phrase, put the spelling you want after an equals sign.")
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Names and terms") },
                placeholder = { Text("Cedarhurst\nHexagon\nsee plus plus = C++") },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                minLines = 5, maxLines = 10,
                isError = normalized == null,
                supportingText = {
                    val count = draft.lineSequence().count { it.isNotBlank() }
                    Text(if (normalized == null) "Check for conflicting entries. Use up to 128 lines and six spoken words. Each side needs a letter and at most 64 characters."
                        else "$count / 128 entries · stored on this device")
                },
            )
            Text("Near matches need at least six letters. For short terms, numbers or symbols, use a spoken alias such as see plus plus = C++.",
                style = MaterialTheme.typography.bodyMedium)
            Text("Suggestions can be wrong. Check names, numbers and units against the original. Entries are never sent to the speech model.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { draft = ""; enabled = false }, enabled = draft.isNotEmpty()) { Text("Clear list") }
                Button(onClick = {
                    settings.dictionary.value = normalized ?: return@Button
                    settings.reviewWords.value = enabled && normalized.isNotEmpty()
                    activity.back()
                }, enabled = normalized != null && (!enabled || normalized.isNotEmpty())) { Text("Save") }
            }
        }
        if (!normalized.isNullOrEmpty()) {
            var sample by remember { mutableStateOf("") }
            val preview by produceState<SpellingReview?>(null, sample, normalized) {
                value = null
                val phrase = sample
                value = withContext(Dispatchers.Default) { PersonalDictionary.review(phrase, normalized) }
            }
            SectionCard {
                SectionTitle("Try a phrase")
                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = sample, onValueChange = { sample = it.take(256) },
                        label = { Text("Example transcription") }, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    )
                    Text(when {
                        sample.isBlank() -> "Test your list without saving or recording."
                        preview == null -> "No spelling change suggested."
                        else -> "“${preview?.heard}” → “${preview?.spelling}”"
                    }, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Spacer(Modifier.imePadding())
    }
}

@Composable
internal fun ReviewSpelling(review: SpellingReview, onDecide: (Boolean) -> Unit, onDiscard: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(max = 230.dp).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("Check spelling", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        val start = maxOf(0, review.range.first - 34)
        val end = minOf(review.original.length, review.range.last + 35)
        Text((if (start > 0) "…" else "") + review.original.substring(start, end) +
            (if (end < review.original.length) "…" else ""), style = MaterialTheme.typography.bodyMedium)
        Text("“${review.heard}” → “${review.spelling}”", fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ onDecide(false) }, Modifier.weight(1f)) { Text("Keep original") }
            Button({ onDecide(true) }, Modifier.weight(1f)) { Text("Use spelling") }
        }
        TextButton(onClick = onDiscard) { Text("Discard dictation") }
    }
}
