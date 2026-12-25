package dev.soupslurpr.transcribro.recognitionservice.whisper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptPostProcessorTest {
    @Test
    fun russianPhraseIsKeptIntact() {
        assertEquals(
            "сделай рефакторинг и запушь в git",
            TranscriptPostProcessor.cleanSegment(" сделай рефакторинг и запушь в git")
        )
    }

    @Test
    fun trailingSpaceDotArtifactIsRemoved() {
        assertEquals("привет", TranscriptPostProcessor.cleanSegment(" привет ."))
    }

    @Test
    fun emptyAndPunctuationOnlyBecomeEmpty() {
        assertEquals("", TranscriptPostProcessor.cleanSegment(null))
        assertEquals("", TranscriptPostProcessor.cleanSegment(""))
        assertEquals("", TranscriptPostProcessor.cleanSegment("   "))
        assertEquals("", TranscriptPostProcessor.cleanSegment("..."))
        assertEquals("", TranscriptPostProcessor.cleanSegment(" . "))
        assertEquals("", TranscriptPostProcessor.cleanSegment("!!! ?"))
    }

    @Test
    fun knownSilenceHallucinationsAreFiltered() {
        assertTrue(TranscriptPostProcessor.isHallucination("Продолжение следует..."))
        assertTrue(TranscriptPostProcessor.isHallucination("субтитры сделал DimaTorzok"))
        assertTrue(TranscriptPostProcessor.isHallucination("Спасибо за просмотр!"))
        assertTrue(TranscriptPostProcessor.isHallucination("Thank you for watching."))
        assertTrue(TranscriptPostProcessor.isHallucination("[BLANK_AUDIO]"))
        assertTrue(TranscriptPostProcessor.isHallucination("[музыка]"))
        assertEquals("", TranscriptPostProcessor.cleanSegment("Продолжение следует..."))
    }

    @Test
    fun normalSpeechIsNotTreatedAsHallucination() {
        assertFalse(TranscriptPostProcessor.isHallucination("спасибо"))
        assertFalse(TranscriptPostProcessor.isHallucination("продолжение следует через минуту"))
        assertFalse(TranscriptPostProcessor.isHallucination("выключи музыку"))
        assertFalse(TranscriptPostProcessor.isHallucination("thank you"))
    }

    @Test
    fun segmentsAreJoinedWithSingleSpaces() {
        assertEquals(
            "Привет, как дела?",
            TranscriptPostProcessor.joinSegments(listOf(" Привет,", "как дела?"))
        )
        assertEquals(
            "сделай рефакторинг и запушь в git",
            TranscriptPostProcessor.joinSegments(
                listOf(" сделай рефакторинг", " и запушь в git")
            )
        )
        assertEquals("Hello world", TranscriptPostProcessor.joinSegments(listOf("Hello", "world")))
    }

    @Test
    fun emptySegmentsAreSkippedWhenJoining() {
        assertEquals("только текст", TranscriptPostProcessor.joinSegments(listOf(null, "", "  ", "только текст")))
        assertEquals("", TranscriptPostProcessor.joinSegments(emptyList()))
        assertEquals(
            "первый второй",
            TranscriptPostProcessor.joinSegments(listOf("первый", "", null, "второй"))
        )
    }

    @Test
    fun alreadySpacedSegmentsDoNotGetDoubleSpaces() {
        assertEquals("раз два", TranscriptPostProcessor.joinSegments(listOf("раз ", " два")))
    }
}
