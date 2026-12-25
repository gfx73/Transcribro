package dev.soupslurpr.transcribro.recognitionservice

import android.content.ContextParams
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.whispercpp.whisper.WhisperContext
import dev.soupslurpr.transcribro.models.WhisperModelStore
import dev.soupslurpr.transcribro.recognitionservice.silerovad.SileroVadApi
import dev.soupslurpr.transcribro.recognitionservice.silerovad.SileroVadDetector
import dev.soupslurpr.transcribro.recognitionservice.silerovad.SileroVadLocalDataSource
import dev.soupslurpr.transcribro.recognitionservice.silerovad.SileroVadRepository
import dev.soupslurpr.transcribro.recognitionservice.whisper.TranscriptPostProcessor
import dev.soupslurpr.transcribro.recognitionservice.whisper.WhisperApi
import dev.soupslurpr.transcribro.recognitionservice.whisper.WhisperLocalDataSource
import dev.soupslurpr.transcribro.recognitionservice.whisper.WhisperRepository
import dev.soupslurpr.transcribro.settings.RecognizerSettings
import dev.soupslurpr.transcribro.settings.RecognizerSettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Whisper-backed [RecognitionService] for Android's "Speech recognition / Voice input"
 * system setting.
 *
 * Batch recognition: VAD splits speech into segments which are transcribed one by one
 * (partial results = accumulated text of finished segments), and the final result is
 * delivered on `onStopListening` or (when enabled) after [EXTRA_AUTO_STOP_SILENCE_MS]
 * of silence.
 */
class MainRecognitionService : RecognitionService() {
    companion object {
        /** Same extra as upstream Transcribro: forces auto-stop on/off for this request. */
        const val EXTRA_AUTO_STOP = "dev.soupslurpr.transcribro.EXTRA_AUTO_STOP"

        /** Optional per-request override of the silence duration used for auto-stop (ms). */
        const val EXTRA_AUTO_STOP_SILENCE_MS = "dev.soupslurpr.transcribro.EXTRA_AUTO_STOP_SILENCE_MS"

        private const val TAG = "TranscribroRecognition"
        private const val SAMPLE_RATE = 16000
        private const val SPEECH_START_PAD_SAMPLES = (SAMPLE_RATE * 1500L) / 1000L
        private const val VAD_ASSET_PATH = "models/silero_vad/silero_vad.with_runtime_opt.ort"
        private const val VAD_START_THRESHOLD = 0.6f
        private const val VAD_END_THRESHOLD = 0.45f
    }

    private val whisperRepository: WhisperRepository = WhisperRepository(
        WhisperLocalDataSource(
            whisperApi = object : WhisperApi {
                override fun getWhisperContext(modelPath: String): WhisperContext =
                    WhisperContext.createContextFromFile(modelPath)
            },
            ioDispatcher = Dispatchers.IO,
        )
    )

    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionLock = Any()
    private var activeSession: RecognitionSession? = null

    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        val settings = RecognizerSettingsStore(this).load()
        val extras = recognizerIntent?.extras

        // Per-request extras win over app settings when explicitly present.
        val autoStop = if (extras != null && extras.containsKey(EXTRA_AUTO_STOP)) {
            extras.getBoolean(EXTRA_AUTO_STOP)
        } else {
            settings.autoStop
        }
        val requestedSilenceMs = extras?.getInt(EXTRA_AUTO_STOP_SILENCE_MS, 0)?.takeIf { it > 0 }
            ?: settings.autoStopSilenceMs
        val silenceMs = RecognizerSettings.clampSilenceMs(requestedSilenceMs)
        val partialResults = extras?.getBoolean(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false) ?: false

        // NOTE: RecognizerIntent.EXTRA_LANGUAGE is deliberately ignored. Apps such as
        // Orchestrator may send "en-US" even when the user dictates in Russian; the
        // language is configured in the app (default "ru", "auto" available).

        val session = RecognitionSession(
            listener = listener,
            settings = settings,
            autoStop = autoStop,
            silenceMs = silenceMs,
            partialResultsEnabled = partialResults,
        )
        synchronized(sessionLock) {
            if (activeSession != null) {
                safeListener { listener?.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY) }
                return
            }
            activeSession = session
        }
        session.start()
    }

    override fun onStopListening(listener: Callback?) {
        val session = activeSession
        if (session == null) {
            Log.w(TAG, "onStopListening without an active session, ignoring")
            return
        }
        session.requestStop()
    }

    override fun onCancel(listener: Callback?) {
        val session = synchronized(sessionLock) {
            activeSession?.also { activeSession = null }
        }
        session?.cancel()
    }

    override fun onDestroy() {
        super.onDestroy()
        val session = synchronized(sessionLock) {
            activeSession?.also { activeSession = null }
        }
        session?.cancel()
        // Freeing a large model can take a moment; do it off the main thread.
        cleanupScope.launch {
            runCatching { whisperRepository.release() }
        }
    }

    private fun safeListener(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.w(TAG, "Recognition listener callback failed", e)
        }
    }

    private class Segment(
        val audioData: MutableList<Short> = mutableListOf(),
    ) {
        @Volatile var startSample: Long? = null
        @Volatile var endSample: Long? = null
        @Volatile var text: String? = null
    }

    private inner class RecognitionSession(
        private val listener: RecognitionService.Callback?,
        private val settings: RecognizerSettings,
        private val autoStop: Boolean,
        private val silenceMs: Int,
        private val partialResultsEnabled: Boolean,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val stopRequested = AtomicBoolean(false)
        private val cancelRequested = AtomicBoolean(false)
        private val errorDelivered = AtomicBoolean(false)
        private val failure = AtomicBoolean(false)
        private val autoStopped = AtomicBoolean(false)
        private val isSpeaking = AtomicBoolean(false)

        @Volatile
        private var audioRecord: AudioRecord? = null

        private val stateLock = Any()
        private val segments = HashMap<Int, Segment>()
        private var currentIndex = 0

        private val jobsLock = Any()
        private val transcribeJobs = mutableListOf<Job>()

        private val sileroVadRepository = SileroVadRepository(
            SileroVadLocalDataSource(
                object : SileroVadApi {
                    override fun getSileroVadDetector(): SileroVadDetector {
                        val modelBytes = assets.open(VAD_ASSET_PATH).use { it.readBytes() }
                        return SileroVadDetector(
                            modelBytes = modelBytes,
                            startThreshold = VAD_START_THRESHOLD,
                            endThreshold = VAD_END_THRESHOLD,
                            samplingRate = SAMPLE_RATE,
                            minSilenceDurationMs = silenceMs,
                            speechPadMs = 0,
                        )
                    }
                },
                Dispatchers.IO,
            )
        )

        fun start() {
            scope.launch { run() }
        }

        /** Called from `onStopListening`: finish the utterance and deliver final results. */
        fun requestStop() {
            stopRequested.set(true)
        }

        /** Called from `onCancel` / `onDestroy`: drop everything without callbacks. */
        fun cancel() {
            cancelRequested.set(true)
            stopRequested.set(true)
            scope.cancel()
            releaseAudioRecord()
            runCatching { sileroVadRepository.reset() }
            finishSession()
        }

        private fun finishSession() {
            synchronized(sessionLock) {
                if (activeSession === this) activeSession = null
            }
        }

        private suspend fun run() {
            try {
                if (cancelRequested.get()) return

                val modelFile = WhisperModelStore(this@MainRecognitionService).resolveActiveModelFile()
                if (modelFile == null) {
                    Log.e(TAG, "No Whisper model installed: download one in the app or push a .bin into files/models")
                    deliverError(SpeechRecognizer.ERROR_CLIENT)
                    return
                }
                val modelPath = modelFile.absolutePath
                Log.i(
                    TAG,
                    "Starting recognition: model=${modelFile.name}, language=${settings.language}, " +
                        "threads=${settings.threads}, autoStop=$autoStop, silenceMs=$silenceMs, " +
                        "partial=$partialResultsEnabled"
                )

                // Warm up the model while the first audio is being captured.
                scope.launch {
                    try {
                        whisperRepository.ensureLoaded(modelPath)
                        Log.i(TAG, "Whisper model loaded: ${modelFile.name}")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.e(TAG, "Failed to load Whisper model ${modelFile.name}", t)
                    }
                }

                val record = createAudioRecord()
                audioRecord = record
                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    Log.e(TAG, "AudioRecord is not initialized (state=${record.state})")
                    deliverError(SpeechRecognizer.ERROR_AUDIO)
                    return
                }
                try {
                    record.startRecording()
                } catch (e: IllegalStateException) {
                    Log.e(TAG, "Could not start audio recording", e)
                    deliverError(SpeechRecognizer.ERROR_AUDIO)
                    return
                }
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    Log.e(TAG, "AudioRecord did not enter recording state")
                    deliverError(SpeechRecognizer.ERROR_AUDIO)
                    return
                }

                safeListener { listener?.readyForSpeech(Bundle()) }

                recordAudio(record, modelPath)

                if (cancelRequested.get() || failure.get()) return

                if (!autoStopped.get()) {
                    // Manual stop (onStopListening): transcribe whatever is still pending.
                    finishPendingSegmentOnManualStop(modelPath)
                }

                joinTranscriptions()

                if (cancelRequested.get() || failure.get()) return

                val finalText = buildTranscript()
                Log.i(TAG, "Final result: ${finalText.length} chars")
                safeListener { listener?.results(resultBundle(finalText)) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Recognition failed", t)
                deliverError(SpeechRecognizer.ERROR_AUDIO)
            } finally {
                releaseAudioRecord()
                runCatching { sileroVadRepository.release() }
                finishSession()
            }
        }

        private fun createAudioRecord(): AudioRecord {
            val encoding = AudioFormat.ENCODING_PCM_16BIT
            val minBufferSize = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, encoding
            ).let { if (it > 0) it else SAMPLE_RATE * 2 }

            val audioFormat = AudioFormat.Builder()
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(encoding)
                .build()

            val attributionContext = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    this@MainRecognitionService.createContext(
                        ContextParams.Builder()
                            .setNextAttributionSource(listener?.callingAttributionSource)
                            .build()
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "Could not create attribution context", e)
                    null
                }
            } else {
                null
            }

            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && attributionContext != null) {
                AudioRecord.Builder()
                    .setContext(attributionContext)
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(minBufferSize)
                    .build()
            } else {
                AudioRecord.Builder()
                    .setAudioFormat(audioFormat)
                    .setBufferSizeInBytes(minBufferSize)
                    .build()
            }
        }

        private suspend fun recordAudio(record: AudioRecord, modelPath: String) {
            val bufferSize = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            ).let { if (it > 0) it else SAMPLE_RATE / 10 }

            var stopping = false
            while (!stopping && scope.isActive && !stopRequested.get() && !cancelRequested.get()) {
                val buffer = ShortArray(bufferSize)
                val count = record.read(buffer, 0, bufferSize)
                if (count < 0) {
                    if (stopRequested.get() || cancelRequested.get()) break
                    Log.w(TAG, "AudioRecord.read returned $count")
                    if (count == AudioRecord.ERROR_INVALID_OPERATION || count == AudioRecord.ERROR_DEAD_OBJECT) break
                    continue
                }
                if (count == 0) continue

                // 1) Level meter for the client (rmsdB scale used by SpeechRecognizer).
                val rmsDb = AudioLevel.rmsDb(buffer, count)
                safeListener { listener?.rmsChanged(rmsDb) }

                // 2) Append to the segment currently being recorded.
                synchronized(stateLock) {
                    val audio = segments.getOrPut(currentIndex) { Segment() }.audioData
                    for (i in 0 until count) audio.add(buffer[i])
                }

                // 3) Voice activity detection (sequential per chunk).
                val chunk = buffer.copyOf(count)
                val events = detectSpeech(chunk)
                for ((event, value) in events) {
                    when (event) {
                        "start" -> {
                            isSpeaking.set(true)
                            synchronized(stateLock) {
                                segments.getOrPut(currentIndex) { Segment() }.startSample = value.toLong()
                            }
                            safeListener { listener?.beginningOfSpeech() }
                        }

                        "end" -> {
                            val index = currentIndex
                            val segment = synchronized(stateLock) {
                                segments.getOrPut(index) { Segment() }.also { it.endSample = value.toLong() }
                            }
                            isSpeaking.set(false)
                            safeListener { listener?.endOfSpeech() }
                            currentIndex = index + 1
                            runCatching { sileroVadRepository.reset() }
                            launchTranscription(segment, index, modelPath)
                            if (autoStop) {
                                autoStopped.set(true)
                                stopping = true
                            }
                        }
                    }
                }
            }

            // Manual stop while speech was ongoing: report end of speech before final results.
            if (stopRequested.get() && !autoStopped.get() && !cancelRequested.get()) {
                isSpeaking.set(false)
                safeListener { listener?.endOfSpeech() }
            }
        }

        private suspend fun detectSpeech(chunk: ShortArray): Map<String, Double> {
            return try {
                sileroVadRepository.detect(chunk) ?: emptyMap()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "VAD failed", t)
                emptyMap()
            }
        }

        private fun finishPendingSegmentOnManualStop(modelPath: String) {
            val index = currentIndex
            var segmentToTranscribe: Segment? = null
            synchronized(stateLock) {
                val pending = segments[index]
                if (pending != null) {
                    val hasAudio = pending.audioData.isNotEmpty() && pending.endSample == null
                    // If VAD never fired, transcribe the whole buffer so short/quiet speech isn't lost.
                    // If VAD fired earlier and speech is not active now, the pending chunk is trailing
                    // silence and can be skipped.
                    if (hasAudio && (index == 0 || isSpeaking.get())) {
                        if (pending.startSample == null) pending.startSample = 0L
                        pending.endSample = pending.audioData.size.toLong() - 1L
                        segmentToTranscribe = pending
                    }
                }
            }
            val segment = segmentToTranscribe ?: return
            launchTranscription(segment, index, modelPath)
        }

        private fun launchTranscription(segment: Segment, index: Int, modelPath: String) {
            val job = scope.launch {
                try {
                    val samples: ShortArray = synchronized(stateLock) {
                        val size = segment.audioData.size
                        if (size == 0) {
                            ShortArray(0)
                        } else {
                            val endSample = (segment.endSample ?: (size - 1).toLong())
                                .coerceAtMost((size - 1).toLong())
                            val startSample = (segment.startSample ?: 0L).coerceAtLeast(0L)
                            val paddedStart = (startSample - SPEECH_START_PAD_SAMPLES).coerceAtLeast(0L)
                            if (endSample < paddedStart) {
                                ShortArray(0)
                            } else {
                                val from = paddedStart.toInt()
                                val to = endSample.toInt()
                                ShortArray(to - from + 1) { i -> segment.audioData[from + i] }
                            }
                        }
                    }
                    if (samples.isEmpty()) {
                        Log.w(TAG, "Segment $index has no audio to transcribe")
                        return@launch
                    }

                    val audioMs = samples.size * 1000L / SAMPLE_RATE
                    val startedAt = SystemClock.elapsedRealtime()
                    val text = whisperRepository.transcribeAudio(
                        data = samples,
                        modelPath = modelPath,
                        language = settings.language,
                        initialPrompt = settings.initialPrompt.takeIf { it.isNotBlank() },
                        threads = settings.threads,
                    )
                    val tookMs = SystemClock.elapsedRealtime() - startedAt
                    segment.text = text
                    synchronized(stateLock) { segment.audioData.clear() }

                    Log.i(
                        TAG,
                        "Segment $index: audio=${audioMs}ms, transcribe=${tookMs}ms, " +
                            "rtf=${"%.2f".format(tookMs.toFloat() / audioMs.coerceAtLeast(1))}, " +
                            "language=${settings.language}, chars=${text.length}, text=\"${text.take(160)}\""
                    )

                    if (partialResultsEnabled && text.isNotEmpty() && !cancelRequested.get()) {
                        val partial = buildTranscript()
                        if (partial.isNotEmpty()) {
                            safeListener { listener?.partialResults(resultBundle(partial)) }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.e(TAG, "Transcription of segment $index failed", t)
                    failure.set(true)
                    deliverError(SpeechRecognizer.ERROR_CLIENT)
                    stopRequested.set(true)
                }
            }
            synchronized(jobsLock) { transcribeJobs.add(job) }
        }

        private suspend fun joinTranscriptions() {
            val jobs = synchronized(jobsLock) { transcribeJobs.toList() }
            jobs.joinAll()
        }

        /** Accumulated transcript of all completed leading segments in order. */
        private fun buildTranscript(): String = synchronized(stateLock) {
            val parts = mutableListOf<String>()
            var index = 0
            while (true) {
                val segment = segments[index] ?: break
                val text = segment.text ?: break
                if (text.isNotBlank()) parts.add(text)
                index++
            }
            TranscriptPostProcessor.joinSegments(parts)
        }

        private fun resultBundle(text: String): Bundle = Bundle().apply {
            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
        }

        private fun deliverError(code: Int) {
            if (cancelRequested.get()) return
            if (!errorDelivered.compareAndSet(false, true)) return
            Log.w(TAG, "Delivering recognition error $code")
            safeListener { listener?.error(code) }
        }

        private fun releaseAudioRecord() {
            val record = audioRecord ?: return
            audioRecord = null
            runCatching {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
            }
            runCatching { record.release() }
        }
    }
}
