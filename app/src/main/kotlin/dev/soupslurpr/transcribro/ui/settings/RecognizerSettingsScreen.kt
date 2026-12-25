package dev.soupslurpr.transcribro.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.soupslurpr.transcribro.settings.RecognizerSettings
import dev.soupslurpr.transcribro.settings.RecognizerSettingsViewModel
import dev.soupslurpr.transcribro.ui.reusablecomposables.ScreenLazyColumn
import kotlin.math.roundToInt

@Composable
fun RecognizerSettingsScreen(
    viewModel: RecognizerSettingsViewModel = viewModel(),
) {
    val settings by viewModel.settings.collectAsState()

    ScreenLazyColumn(
        modifier = Modifier.fillMaxSize()
    ) {
        item { SettingsCategory("Language / Язык") }
        item {
            Column {
                RecognizerSettings.LANGUAGES.forEach { language ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = settings.language == language,
                                role = Role.RadioButton,
                                onClick = { viewModel.setLanguage(language) },
                            )
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = settings.language == language,
                            onClick = null,
                        )
                        Column(modifier = Modifier.padding(start = 12.dp)) {
                            Text(languageLabel(language), fontWeight = FontWeight.SemiBold)
                            Text(
                                languageDescription(language),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                Text(
                    "RecognizerIntent.EXTRA_LANGUAGE from other apps (for example en-US) is ignored: " +
                        "the language is always taken from this setting.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        item { SettingsCategory("Initial prompt / Подсказка терминов") }
        item {
            Column {
                OutlinedTextField(
                    value = settings.initialPrompt,
                    onValueChange = viewModel::setInitialPrompt,
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 8,
                    label = { Text("Prompt") },
                )
                TextButton(onClick = viewModel::resetInitialPrompt) {
                    Text("Reset to default")
                }
                Text(
                    "A short list of domain terms and anglicisms (git, PR, рефакторинг, деплой…) " +
                        "helps Whisper keep English words inside Russian speech. Leave empty to disable.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        item { SettingsCategory("Performance") }
        item {
            Column {
                Text("CPU threads: ${settings.threads}", fontWeight = FontWeight.SemiBold)
                Slider(
                    value = settings.threads.toFloat(),
                    onValueChange = { viewModel.setThreads(it.roundToInt()) },
                    valueRange = RecognizerSettings.MIN_THREADS.toFloat()..RecognizerSettings.MAX_THREADS.toFloat(),
                    steps = RecognizerSettings.MAX_THREADS - RecognizerSettings.MIN_THREADS - 1,
                )
                Text(
                    "4 threads is a reasonable default for Snapdragon 8 Gen 2. More threads are faster " +
                        "but heat up the phone; fewer use less battery.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        item { SettingsCategory("Silence / Авто-стоп") }
        item {
            SettingsSwitchItem(
                name = "Stop recognition after silence",
                description = "When enabled, recognition ends by itself after a pause and returns the final " +
                    "result. Off by default: long dictation with pauses (Orchestrator) is only ended by the app " +
                    "calling stopListening. EXTRA_AUTO_STOP from a client still overrides this for one request.",
                checked = settings.autoStop,
                onCheckedChange = viewModel::setAutoStop,
            )
        }
        item {
            Column {
                Text(
                    "Silence duration: ${"%.1f".format(settings.autoStopSilenceMs / 1000f)} s",
                    fontWeight = FontWeight.SemiBold,
                )
                Slider(
                    value = settings.autoStopSilenceMs / 100f,
                    onValueChange = { viewModel.setAutoStopSilenceMs((it * 100).roundToInt()) },
                    valueRange = (RecognizerSettings.MIN_AUTO_STOP_SILENCE_MS / 100f)..
                        (RecognizerSettings.MAX_AUTO_STOP_SILENCE_MS / 100f),
                )
                Text(
                    "A pause of this length splits speech into segments (partial results appear as each " +
                        "segment is transcribed) and, if auto-stop is on, ends recognition.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun languageLabel(language: String): String = when (language) {
    RecognizerSettings.LANGUAGE_RUSSIAN -> "Russian (fixed) — recommended"
    RecognizerSettings.LANGUAGE_AUTO -> "Auto-detect"
    RecognizerSettings.LANGUAGE_ENGLISH -> "English (fixed)"
    else -> language
}

private fun languageDescription(language: String): String = when (language) {
    RecognizerSettings.LANGUAGE_RUSSIAN -> "Whisper is forced to ru: best for Russian speech with English tech terms."
    RecognizerSettings.LANGUAGE_AUTO -> "Whisper detects the language of every segment; slower and can misdetect short phrases."
    RecognizerSettings.LANGUAGE_ENGLISH -> "Whisper is forced to en."
    else -> ""
}
