package dev.soupslurpr.transcribro.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhisperModelCatalogTest {
    @Test
    fun catalogIsNotEmptyAndHasSingleRecommendedModel() {
        assertTrue(WhisperModelCatalog.models.isNotEmpty())
        val recommended = WhisperModelCatalog.models.filter { it.recommended }
        assertEquals(1, recommended.size)
        assertEquals("ggml-large-v3-turbo-q5_0.bin", recommended.single().fileName)
        assertEquals("ggml-large-v3-turbo-q5_0.bin", WhisperModelCatalog.autoSelectionOrder.first())
    }

    @Test
    fun entriesAreMultilingualGgmlModelsWithVerifiableMetadata() {
        val hex = Regex("^[0-9a-f]{64}$")
        for (spec in WhisperModelCatalog.models) {
            assertTrue("${spec.fileName} must be a .bin file", spec.fileName.endsWith(".bin"))
            assertFalse("${spec.fileName} must not be an English-only .en model", spec.fileName.contains(".en-"))
            assertTrue("${spec.fileName} should be larger than 100 MB", spec.sizeBytes > 100L * 1024 * 1024)
            assertTrue("${spec.fileName} sha256 must be 64 lowercase hex chars", hex.matches(spec.sha256))
            assertTrue("${spec.fileName} url must point at the file", spec.url.endsWith("/" + spec.fileName))
            assertTrue(spec.url.startsWith("https://"))
            assertTrue(spec.displayName.isNotBlank())
            assertTrue(spec.description.isNotBlank())
            assertTrue("${spec.fileName} description should mention its size", spec.description.contains("MB"))
        }
    }

    @Test
    fun fileNamesAreUniqueAndLookupWorks() {
        val names = WhisperModelCatalog.models.map { it.fileName }
        assertEquals(names.size, names.toSet().size)
        assertEquals(names, WhisperModelCatalog.autoSelectionOrder)
        val spec = WhisperModelCatalog.find("ggml-small-q8_0.bin")
        assertNotNull(spec)
        assertEquals(264_464_607L, spec!!.sizeBytes)
        assertEquals("49c8fb02b65e6049d5fa6c04f81f53b867b5ec9540406812c643f177317f779f", spec.sha256)
    }

    @Test
    fun fallbackModelIsPresent() {
        val small = WhisperModelCatalog.find("ggml-small-q8_0.bin")
        assertNotNull("small q8 is the fallback model from the spec", small)
        val turboQ8 = WhisperModelCatalog.find("ggml-large-v3-turbo-q8_0.bin")
        assertNotNull(turboQ8)
        assertEquals(874_188_075L, turboQ8!!.sizeBytes)
    }
}
