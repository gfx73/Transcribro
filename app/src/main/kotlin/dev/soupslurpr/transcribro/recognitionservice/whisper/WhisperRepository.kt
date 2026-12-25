package dev.soupslurpr.transcribro.recognitionservice.whisper

import com.whispercpp.whisper.WhisperContext
import com.whispercpp.whisper.WhisperCpuConfig
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the currently loaded Whisper context. The model file is read from app storage
 * (`filesDir/models/<name>.bin` or the app's external files dir) and reloaded when the
 * active model changes, so switching models does not require a new APK.
 */
class WhisperRepository(
    private val whisperLocalDataSource: WhisperLocalDataSource
) {
    private val mutex = Mutex()
    private var whisperContext: WhisperContext? = null
    private var loadedModelPath: String? = null

    /** Path of the model currently loaded in memory, or null. */
    val currentModelPath: String?
        get() = loadedModelPath

    /**
     * Loads [modelPath] if it is not loaded yet (or a different model is loaded).
     * Safe to call concurrently with transcription; serialised by [mutex].
     */
    suspend fun ensureLoaded(modelPath: String) {
        mutex.withLock {
            if (whisperContext != null && loadedModelPath == modelPath) return
            val previous = whisperContext
            whisperContext = null
            loadedModelPath = null
            if (previous != null) {
                runCatching { previous.release() }
            }
            whisperContext = whisperLocalDataSource.getWhisperContext(modelPath)
            loadedModelPath = modelPath
        }
    }

    /**
     * Transcribes 16 kHz mono 16-bit PCM audio.
     */
    suspend fun transcribeAudio(
        data: ShortArray,
        modelPath: String,
        language: String,
        initialPrompt: String? = null,
        threads: Int = WhisperCpuConfig.preferredThreadCount,
    ): String {
        ensureLoaded(modelPath)

        // Assume we only have one channel.
        var buffer = FloatArray(data.size) { index ->
            (data[index] / 32767.0f).coerceIn(-1f..1f)
        }

        // Whisper needs at least ~1 second of audio; pad short clips with silence.
        if (data.size < MIN_SAMPLES) {
            val newBuffer = FloatArray(MIN_SAMPLES)
            for ((i, value) in buffer.withIndex()) {
                newBuffer[i] = value
            }
            buffer = newBuffer
        }

        val dataTimeMs = ((data.size / SAMPLE_RATE.toFloat()) * 1000f).toLong()
        val transcript = whisperContext?.transcribeData(
            data = buffer,
            dataTime = dataTimeMs,
            language = language,
            initialPrompt = initialPrompt,
            numThreads = threads,
        ) ?: ""
        return TranscriptPostProcessor.cleanSegment(transcript)
    }

    suspend fun release() {
        mutex.withLock {
            whisperContext?.release()
            whisperContext = null
            loadedModelPath = null
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val MIN_SAMPLES = SAMPLE_RATE
    }
}
