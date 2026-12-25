package dev.soupslurpr.transcribro.recognitionservice

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Converts 16-bit PCM samples captured from [android.media.AudioRecord] into the
 * "rmsdB" scale expected by [android.speech.SpeechRecognizer] / RecognitionListener
 * (roughly -2..10). Orchestrator uses those events to draw the recording wave.
 */
object AudioLevel {
    const val MIN_RMS_DB = -2f
    const val MAX_RMS_DB = 10f

    /** dBFS at or below which the level is reported as [MIN_RMS_DB]. */
    private const val FLOOR_DBFS = -60.0

    fun rmsDb(samples: ShortArray, count: Int = samples.size, offset: Int = 0): Float {
        val end = (offset + count).coerceAtMost(samples.size)
        val n = end - offset
        if (n <= 0) return MIN_RMS_DB

        var sumSquares = 0.0
        for (i in offset until end) {
            val v = samples[i].toDouble()
            sumSquares += v * v
        }
        val rms = sqrt(sumSquares / n) / 32768.0
        if (rms <= 0.0) return MIN_RMS_DB

        val dbfs = 20.0 * log10(rms)
        if (dbfs <= FLOOR_DBFS) return MIN_RMS_DB

        // Linear mapping: -60 dBFS -> -2, 0 dBFS -> 10.
        val normalised = ((dbfs - FLOOR_DBFS) / -FLOOR_DBFS).coerceIn(0.0, 1.0)
        val db = MIN_RMS_DB + ((MAX_RMS_DB - MIN_RMS_DB) * normalised)
        return db.toFloat().coerceIn(MIN_RMS_DB, MAX_RMS_DB)
    }
}
