package dev.soupslurpr.transcribro.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecognizerSettingsTest {
    @Test
    fun defaultsTargetRussianWithAnglicismHint() {
        val defaults = RecognizerSettings.default()
        assertEquals("ru", defaults.language)
        assertEquals(4, defaults.threads)
        assertFalse("long dictation must not be cut short by default", defaults.autoStop)
        assertEquals(3000, defaults.autoStopSilenceMs)
        assertTrue(defaults.initialPrompt.contains("рефакторинг"))
        assertTrue(defaults.initialPrompt.contains("git"))
        assertTrue(defaults.initialPrompt.contains("PR"))
    }

    @Test
    fun languageNormalisation() {
        assertEquals("auto", RecognizerSettings.normalizeLanguage(null))
        assertEquals("auto", RecognizerSettings.normalizeLanguage(""))
        assertEquals("auto", RecognizerSettings.normalizeLanguage("  "))
        assertEquals("auto", RecognizerSettings.normalizeLanguage("AUTO"))
        assertEquals("ru", RecognizerSettings.normalizeLanguage("ru"))
        assertEquals("ru", RecognizerSettings.normalizeLanguage("RU"))
        assertEquals("ru", RecognizerSettings.normalizeLanguage("ru-RU"))
        assertEquals("ru", RecognizerSettings.normalizeLanguage("ru_RU"))
        assertEquals("en", RecognizerSettings.normalizeLanguage("en-US"))
    }

    @Test
    fun languageChoicesContainMainModes() {
        assertTrue(RecognizerSettings.LANGUAGES.contains("ru"))
        assertTrue(RecognizerSettings.LANGUAGES.contains("auto"))
    }

    @Test
    fun threadsAreClamped() {
        assertEquals(1, RecognizerSettings.clampThreads(0))
        assertEquals(1, RecognizerSettings.clampThreads(-5))
        assertEquals(4, RecognizerSettings.clampThreads(4))
        assertEquals(8, RecognizerSettings.clampThreads(64))
    }

    @Test
    fun silenceDurationIsClamped() {
        assertEquals(500, RecognizerSettings.clampSilenceMs(0))
        assertEquals(500, RecognizerSettings.clampSilenceMs(-100))
        assertEquals(3000, RecognizerSettings.clampSilenceMs(3000))
        assertEquals(15000, RecognizerSettings.clampSilenceMs(60_000))
    }

    @Test
    fun sanitizeNormalisesEveryField() {
        val dirty = RecognizerSettings(
            language = "ru_RU",
            initialPrompt = "  git PR  ",
            threads = 99,
            autoStop = true,
            autoStopSilenceMs = 1,
        )
        val clean = RecognizerSettings.sanitize(dirty)
        assertEquals("ru", clean.language)
        assertEquals("git PR", clean.initialPrompt)
        assertEquals(8, clean.threads)
        assertTrue(clean.autoStop)
        assertEquals(500, clean.autoStopSilenceMs)
    }
}
