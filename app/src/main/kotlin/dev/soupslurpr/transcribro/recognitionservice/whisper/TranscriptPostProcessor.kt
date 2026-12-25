package dev.soupslurpr.transcribro.recognitionservice.whisper

/**
 * Cleaning of raw Whisper output: drops empty results, well-known "silence"
 * hallucinations and joins segment texts into a single transcript.
 */
object TranscriptPostProcessor {
    /**
     * Phrases Whisper is known to emit on silence/noise (mostly for Russian and
     * English audio). Matching is case-insensitive and ignores surrounding punctuation.
     */
    private val EXACT_HALLUCINATIONS: Set<String> = setOf(
        "продолжение следует",
        "продолжение следует дальше",
        "субтитры сделал dimatorzok",
        "субтитры создавал dimatorzok",
        "субтитры сделал",
        "спасибо за просмотр",
        "спасибо за внимание",
        "подписывайтесь на канал",
        "пожалуйста подписывайтесь на канал",
        "ставьте лайки и подписывайтесь на канал",
        "thank you for watching",
        "thanks for watching",
        "please subscribe",
        "subscribe to my channel",
        "blank_audio",
        "music",
        "музыка",
        "аплодисменты",
    )

    /**
     * Cleans a single segment. Returns an empty string for empty/punctuation-only
     * output and for known hallucinations.
     */
    fun cleanSegment(raw: String?): String {
        if (raw == null) return ""
        var text = raw.trim()
        if (text.isEmpty()) return ""
        if (isHallucination(text)) return ""
        // Remove the trailing " ." artifact Whisper tends to append.
        text = text.removeSuffix(" .").trim()
        if (text.isEmpty()) return ""
        return text
    }

    fun isHallucination(text: String): Boolean {
        val key = normaliseForComparison(text)
        if (key.isEmpty()) return true
        // Also catches "[BLANK_AUDIO]"-style sound tags: brackets are stripped above.
        return key in EXACT_HALLUCINATIONS
    }

    private fun normaliseForComparison(text: String): String {
        val lower = text.lowercase().trim()
        // Strip wrapping punctuation and sound-tag brackets.
        val stripped = lower
            .trim { it.isWhitespace() || it in ".,!?;:—-–_\"'«»()[]{}*" }
            .replace(Regex("\\s+"), " ")
        return stripped.trim { it in ".,!?;:—–" }
    }

    /**
     * Joins segment texts in order. Empty segments are skipped; a single space is
     * inserted between segments when needed so Whisper's leading spaces don't double.
     */
    fun joinSegments(parts: List<String?>): String {
        val out = StringBuilder()
        for (raw in parts) {
            val part = raw?.trim().orEmpty()
            if (part.isEmpty()) continue
            if (out.isNotEmpty() && !out.last().isWhitespace() && !part.first().isWhitespace()) {
                out.append(' ')
            }
            out.append(part)
        }
        return out.toString().trim()
    }
}
