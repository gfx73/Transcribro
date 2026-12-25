package dev.soupslurpr.transcribro.recognitionservice.whisper

import com.whispercpp.whisper.WhisperContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

class WhisperLocalDataSource(
    private val whisperApi: WhisperApi,
    private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun getWhisperContext(modelPath: String): WhisperContext {
        return withContext(ioDispatcher) {
            whisperApi.getWhisperContext(modelPath)
        }
    }
}

interface WhisperApi {
    /** Loads a Whisper ggml model from an absolute file path (models live in app storage, not in the APK). */
    fun getWhisperContext(modelPath: String): WhisperContext
}
