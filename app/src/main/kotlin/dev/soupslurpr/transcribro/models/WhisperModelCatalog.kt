package dev.soupslurpr.transcribro.models

/**
 * Curated multilingual (not `.en`) Whisper ggml models for whisper.cpp.
 * Sizes and SHA-256 hashes are taken from the Hugging Face `ggerganov/whisper.cpp`
 * repository listing; they are used to verify downloads.
 */
data class WhisperModelSpec(
    val fileName: String,
    val displayName: String,
    val description: String,
    val sizeBytes: Long,
    val sha256: String,
    val url: String,
    val recommended: Boolean = false,
) {
    val sizeMb: Long get() = sizeBytes / (1024L * 1024L)
}

object WhisperModelCatalog {
    private const val BASE_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/"

    val models: List<WhisperModelSpec> = listOf(
        WhisperModelSpec(
            fileName = "ggml-large-v3-turbo-q5_0.bin",
            displayName = "Large v3 Turbo — Q5_0",
            description = "Recommended default: close to q8 quality, smaller and faster, best balance " +
                "for Russian with English tech terms (~%d MB).",
            sizeBytes = 574_041_195L,
            sha256 = "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2",
            url = BASE_URL + "ggml-large-v3-turbo-q5_0.bin",
            recommended = true,
        ),
        WhisperModelSpec(
            fileName = "ggml-large-v3-turbo-q8_0.bin",
            displayName = "Large v3 Turbo — Q8_0",
            description = "Best quality, closest to the desktop reference; heavier on RAM/CPU (~%d MB).",
            sizeBytes = 874_188_075L,
            sha256 = "317eb69c11673c9de1e1f0d459b253999804ec71ac4c23c17ecf5fbe24e259a1",
            url = BASE_URL + "ggml-large-v3-turbo-q8_0.bin",
        ),
        WhisperModelSpec(
            fileName = "ggml-small-q8_0.bin",
            displayName = "Small — Q8_0",
            description = "Fast fallback for short phrases and low memory; weaker on Russian with " +
                "technical terms (~%d MB).",
            sizeBytes = 264_464_607L,
            sha256 = "49c8fb02b65e6049d5fa6c04f81f53b867b5ec9540406812c643f177317f779f",
            url = BASE_URL + "ggml-small-q8_0.bin",
        ),
        WhisperModelSpec(
            fileName = "ggml-small-q5_1.bin",
            displayName = "Small — Q5_1",
            description = "Smallest usable fallback for Russian; quickest to load and run (~%d MB).",
            sizeBytes = 190_085_487L,
            sha256 = "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb",
            url = BASE_URL + "ggml-small-q5_1.bin",
        ),
        WhisperModelSpec(
            fileName = "ggml-medium-q5_0.bin",
            displayName = "Medium — Q5_0",
            description = "Older architecture: usually worse and slower than Large v3 Turbo (~%d MB).",
            sizeBytes = 539_212_467L,
            sha256 = "19fea4b380c3a618ec4723c3eef2eb785ffba0d0538cf43f8f235e7b3b34220f",
            url = BASE_URL + "ggml-medium-q5_0.bin",
        ),
    ).map { it.copy(description = it.description.format(it.sizeMb)) }

    private val byFileName: Map<String, WhisperModelSpec> = models.associateBy { it.fileName }

    /** Auto-selection priority: recommended model first, then other listed models in order. */
    val autoSelectionOrder: List<String> = models.map { it.fileName }

    fun find(fileName: String): WhisperModelSpec? = byFileName[fileName]
}
