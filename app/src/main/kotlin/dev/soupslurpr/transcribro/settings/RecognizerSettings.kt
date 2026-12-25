package dev.soupslurpr.transcribro.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.lifecycle.AndroidViewModel
import android.app.Application

/**
 * Settings of the on-device Whisper speech recognition service.
 *
 * These are deliberately independent from [android.speech.RecognizerIntent.EXTRA_LANGUAGE]:
 * apps such as Orchestrator may send `en-US` to every third-party recogniser, so the
 * language is configured here (default: Russian) and the intent extra is ignored.
 */
data class RecognizerSettings(
    /** Whisper language code ("ru", "en", ...) or [LANGUAGE_AUTO] for auto-detection. */
    val language: String = DEFAULT_LANGUAGE,
    /** Decoder hint with anglicisms / technical terms; empty string disables the hint. */
    val initialPrompt: String = DEFAULT_INITIAL_PROMPT,
    /** Number of CPU threads used by whisper.cpp. */
    val threads: Int = DEFAULT_THREADS,
    /** Stop listening automatically after [autoStopSilenceMs] of silence. */
    val autoStop: Boolean = DEFAULT_AUTO_STOP,
    /** Silence duration (ms) that ends a speech segment / triggers auto-stop. */
    val autoStopSilenceMs: Int = DEFAULT_AUTO_STOP_SILENCE_MS,
) {
    companion object {
        const val LANGUAGE_AUTO = "auto"
        const val LANGUAGE_RUSSIAN = "ru"
        const val LANGUAGE_ENGLISH = "en"

        const val DEFAULT_LANGUAGE = LANGUAGE_RUSSIAN
        const val DEFAULT_THREADS = 4
        const val MIN_THREADS = 1
        const val MAX_THREADS = 8

        /**
         * Off by default: with long dictation (Orchestrator, continuous mode) the caller
         * decides when to stop. Transcribro's own keyboard still passes EXTRA_AUTO_STOP.
         */
        const val DEFAULT_AUTO_STOP = false
        const val MIN_AUTO_STOP_SILENCE_MS = 500
        const val MAX_AUTO_STOP_SILENCE_MS = 15_000
        const val DEFAULT_AUTO_STOP_SILENCE_MS = 3000

        const val DEFAULT_INITIAL_PROMPT =
            "Диктовка на русском языке с техническими терминами и англицизмами: " +
                "git, коммит, пуш, рефакторинг, деплой, пул-реквест, PR, код-ревью, баг, фикс, " +
                "релиз, билд, тест, логи, конфиг, сервер, API, токен, Docker, GitHub, Android, " +
                "Gradle, Kotlin, Python, JavaScript."

        val LANGUAGES: List<String> = listOf(LANGUAGE_RUSSIAN, LANGUAGE_AUTO, LANGUAGE_ENGLISH)

        /**
         * Normalises a language value: "auto" stays "auto", "ru-RU"/"ru_RU" become "ru",
         * blank values mean auto-detection.
         */
        fun normalizeLanguage(raw: String?): String {
            val value = raw?.trim()?.lowercase().orEmpty()
            if (value.isEmpty() || value == LANGUAGE_AUTO || value == "detect") return LANGUAGE_AUTO
            return value.substringBefore('-').substringBefore('_').ifEmpty { LANGUAGE_AUTO }
        }

        fun clampThreads(value: Int): Int = value.coerceIn(MIN_THREADS, MAX_THREADS)

        fun clampSilenceMs(value: Int): Int =
            value.coerceIn(MIN_AUTO_STOP_SILENCE_MS, MAX_AUTO_STOP_SILENCE_MS)

        fun sanitize(settings: RecognizerSettings): RecognizerSettings = settings.copy(
            language = normalizeLanguage(settings.language),
            initialPrompt = settings.initialPrompt.trim(),
            threads = clampThreads(settings.threads),
            autoStopSilenceMs = clampSilenceMs(settings.autoStopSilenceMs),
        )

        fun default(): RecognizerSettings = RecognizerSettings()
    }
}

/**
 * Persists [RecognizerSettings] in plain SharedPreferences so the service can read them
 * synchronously when a recognition request starts.
 */
class RecognizerSettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): RecognizerSettings {
        val defaults = RecognizerSettings()
        return RecognizerSettings.sanitize(
            RecognizerSettings(
                language = prefs.getString(KEY_LANGUAGE, null) ?: defaults.language,
                initialPrompt = prefs.getString(KEY_INITIAL_PROMPT, null) ?: defaults.initialPrompt,
                threads = prefs.getInt(KEY_THREADS, defaults.threads),
                autoStop = prefs.getBoolean(KEY_AUTO_STOP, defaults.autoStop),
                autoStopSilenceMs = prefs.getInt(KEY_AUTO_STOP_SILENCE_MS, defaults.autoStopSilenceMs),
            )
        )
    }

    fun save(settings: RecognizerSettings) {
        val sanitized = RecognizerSettings.sanitize(settings)
        prefs.edit()
            .putString(KEY_LANGUAGE, sanitized.language)
            .putString(KEY_INITIAL_PROMPT, sanitized.initialPrompt)
            .putInt(KEY_THREADS, sanitized.threads)
            .putBoolean(KEY_AUTO_STOP, sanitized.autoStop)
            .putInt(KEY_AUTO_STOP_SILENCE_MS, sanitized.autoStopSilenceMs)
            .apply()
    }

    fun update(transform: (RecognizerSettings) -> RecognizerSettings): RecognizerSettings {
        val updated = RecognizerSettings.sanitize(transform(load()))
        save(updated)
        return updated
    }

    companion object {
        const val PREFS_NAME = "recognizer_settings"
        const val KEY_LANGUAGE = "language"
        const val KEY_INITIAL_PROMPT = "initial_prompt"
        const val KEY_THREADS = "threads"
        const val KEY_AUTO_STOP = "auto_stop"
        const val KEY_AUTO_STOP_SILENCE_MS = "auto_stop_silence_ms"
    }
}

class RecognizerSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val store = RecognizerSettingsStore(application)

    private val _settings = MutableStateFlow(store.load())
    val settings: StateFlow<RecognizerSettings> = _settings.asStateFlow()

    fun setLanguage(language: String) {
        _settings.value = store.update { it.copy(language = language) }
    }

    fun setInitialPrompt(prompt: String) {
        _settings.value = store.update { it.copy(initialPrompt = prompt) }
    }

    fun resetInitialPrompt() {
        _settings.value = store.update {
            it.copy(initialPrompt = RecognizerSettings.DEFAULT_INITIAL_PROMPT)
        }
    }

    fun setThreads(threads: Int) {
        _settings.value = store.update { it.copy(threads = threads) }
    }

    fun setAutoStop(enabled: Boolean) {
        _settings.value = store.update { it.copy(autoStop = enabled) }
    }

    fun setAutoStopSilenceMs(ms: Int) {
        _settings.value = store.update { it.copy(autoStopSilenceMs = ms) }
    }
}
