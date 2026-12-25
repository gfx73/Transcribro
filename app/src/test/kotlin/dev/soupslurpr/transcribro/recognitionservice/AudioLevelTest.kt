package dev.soupslurpr.transcribro.recognitionservice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioLevelTest {
    @Test
    fun silenceIsFloorLevel() {
        assertEquals(AudioLevel.MIN_RMS_DB, AudioLevel.rmsDb(ShortArray(1024)), 0.001f)
    }

    @Test
    fun emptyInputIsFloorLevel() {
        assertEquals(AudioLevel.MIN_RMS_DB, AudioLevel.rmsDb(ShortArray(0)), 0.001f)
        assertEquals(AudioLevel.MIN_RMS_DB, AudioLevel.rmsDb(ShortArray(16), count = 0), 0.001f)
    }

    @Test
    fun fullScaleIsNearMaximum() {
        val samples = ShortArray(512) { Short.MAX_VALUE }
        val db = AudioLevel.rmsDb(samples)
        assertTrue("expected near MAX, got $db", db > 9.0f)
        assertTrue(db <= AudioLevel.MAX_RMS_DB)
    }

    @Test
    fun halfScaleMapsToExpectedRange() {
        val samples = ShortArray(512) { 16384.toShort() }
        val db = AudioLevel.rmsDb(samples)
        // -6 dBFS -> about 8.8 on the -2..10 scale.
        assertEquals(8.8f, db, 0.2f)
    }

    @Test
    fun levelStaysWithinRecognizerRange() {
        val samples = ShortArray(256) { (it % 2 * 2 - 1).toShort() } // +-1, very quiet
        val db = AudioLevel.rmsDb(samples)
        assertTrue(db in AudioLevel.MIN_RMS_DB..AudioLevel.MAX_RMS_DB)
    }

    @Test
    fun countAndOffsetLimitTheMeasuredWindow() {
        val samples = ShortArray(12) { if (it < 4) 0 else Short.MAX_VALUE }
        val silentPart = AudioLevel.rmsDb(samples, count = 4, offset = 0)
        val loudPart = AudioLevel.rmsDb(samples, count = 4, offset = 4)
        assertEquals(AudioLevel.MIN_RMS_DB, silentPart, 0.001f)
        assertTrue(loudPart > 9.0f)
    }
}
