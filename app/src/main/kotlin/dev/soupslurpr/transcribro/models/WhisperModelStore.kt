package dev.soupslurpr.transcribro.models

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

enum class ModelLocation { INTERNAL, EXTERNAL }

data class InstalledModel(
    val file: File,
    val location: ModelLocation,
    val spec: WhisperModelSpec?,
) {
    val fileName: String get() = file.name
    val displayName: String get() = spec?.displayName ?: file.name
    val sizeBytes: Long get() = file.length()
    val sizeMatchesCatalog: Boolean get() = spec == null || sizeBytes == spec.sizeBytes
    val isRecommended: Boolean get() = spec?.recommended == true
}

data class ModelVerification(val ok: Boolean, val message: String)

/**
 * Model storage layout (no models are bundled into the APK):
 *
 *  - internal: `/data/data/<package>/files/models/<name>.bin` (downloaded / imported in the app)
 *  - external: `/sdcard/Android/data/<package>/files/models/<name>.bin` (easy `adb push` target)
 *  - `models/active.txt` in either directory contains the file name of the active model.
 *
 * If `active.txt` is absent or points to a missing file, the best installed model is
 * chosen automatically (recommended catalog order, then any other `.bin`, largest first).
 */
class WhisperModelStore(context: Context) {
    private val appContext = context.applicationContext

    val internalModelsDir: File
        get() = File(appContext.filesDir, MODELS_DIR_NAME).apply { mkdirs() }

    val externalModelsDir: File?
        get() = appContext.getExternalFilesDir(MODELS_DIR_NAME)?.apply { mkdirs() }

    private val internalActiveFile: File
        get() = File(internalModelsDir, ACTIVE_FILE_NAME)

    private val externalActiveFile: File?
        get() = externalModelsDir?.let { File(it, ACTIVE_FILE_NAME) }

    /** Internal and external models, deduplicated by file name (internal wins). */
    fun installedModels(): List<InstalledModel> {
        val result = LinkedHashMap<String, InstalledModel>()
        scanDir(internalModelsDir, ModelLocation.INTERNAL, result)
        externalModelsDir?.let { scanDir(it, ModelLocation.EXTERNAL, result) }
        return result.values.sortedWith(
            compareByDescending<InstalledModel> { it.isRecommended }
                .thenByDescending { it.sizeBytes }
        )
    }

    private fun scanDir(dir: File, location: ModelLocation, out: MutableMap<String, InstalledModel>) {
        val files = try {
            dir.listFiles()
        } catch (e: Exception) {
            null
        } ?: return
        files.filter { it.isFile && it.name.endsWith(MODEL_EXTENSION) && it.length() > 0L }
            .forEach { file ->
                if (!out.containsKey(file.name)) {
                    out[file.name] = InstalledModel(file, location, WhisperModelCatalog.find(file.name))
                }
            }
    }

    /** File name written to `active.txt` (internal first, then external), if any. */
    fun requestedActiveFileName(): String? {
        for (file in listOfNotNull(internalActiveFile, externalActiveFile)) {
            val name = try {
                if (file.isFile) file.readText().lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                else null
            } catch (e: Exception) {
                null
            }
            if (!name.isNullOrBlank()) return name
        }
        return null
    }

    fun resolveActiveModelFile(): File? {
        val installed = installedModels()
        if (installed.isEmpty()) return null

        val requested = requestedActiveFileName()
        if (requested != null) {
            installed.firstOrNull { it.fileName == requested }?.let { return it.file }
        }

        for (fileName in WhisperModelCatalog.autoSelectionOrder) {
            installed.firstOrNull { it.fileName == fileName }?.let { return it.file }
        }
        return installed.maxByOrNull { it.sizeBytes }?.file
    }

    /** Sets the active model (creates `files/models/active.txt`). */
    fun setActiveModel(fileName: String) {
        internalModelsDir.mkdirs()
        internalActiveFile.writeText(fileName)
    }

    fun clearActiveModel() {
        runCatching { internalActiveFile.delete() }
        runCatching { externalActiveFile?.delete() }
    }

    fun deleteModel(model: InstalledModel): Boolean {
        val removed = runCatching { model.file.delete() }.getOrDefault(false)
        if (removed) {
            val activeInSameDir = File(model.file.parentFile, ACTIVE_FILE_NAME)
            val activeName = runCatching {
                if (activeInSameDir.isFile) activeInSameDir.readText().trim() else null
            }.getOrNull()
            if (activeName == model.fileName) {
                runCatching { activeInSameDir.delete() }
            }
        }
        return removed
    }

    fun totalUsedBytes(): Long = installedModels().sumOf { it.sizeBytes }

    fun verifyModel(model: InstalledModel): ModelVerification {
        val file = model.file
        if (!file.isFile) return ModelVerification(false, "File is missing")
        val magicOk = runCatching { hasGgmlMagic(file) }.getOrDefault(false)
        val spec = model.spec
        if (spec == null) {
            return if (magicOk) {
                ModelVerification(true, "Looks like a valid ggml Whisper model (size ${formatBytes(file.length())})")
            } else {
                ModelVerification(false, "Not a ggml Whisper model (bad file header)")
            }
        }
        if (file.length() != spec.sizeBytes) {
            return ModelVerification(
                false,
                "Size mismatch: expected ${formatBytes(spec.sizeBytes)}, got ${formatBytes(file.length())}"
            )
        }
        if (!magicOk) return ModelVerification(false, "Not a ggml Whisper model (bad file header)")
        val digest = try {
            sha256Hex(file)
        } catch (e: Exception) {
            return ModelVerification(false, "Could not read file: ${e.message}")
        }
        return if (digest.equals(spec.sha256, ignoreCase = true)) {
            ModelVerification(true, "SHA-256 verified")
        } else {
            ModelVerification(false, "SHA-256 mismatch: the file is corrupted or incomplete")
        }
    }

    /**
     * Downloads [spec] into internal storage, reporting progress. Verifies size and
     * SHA-256 before moving it into place.
     */
    suspend fun downloadModel(
        spec: WhisperModelSpec,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = internalModelsDir
        val target = File(dir, spec.fileName)

        if (target.isFile && target.length() == spec.sizeBytes &&
            runCatching { sha256Hex(target) }.getOrNull().equals(spec.sha256, ignoreCase = true)
        ) {
            onProgress(spec.sizeBytes, spec.sizeBytes)
            return@withContext target
        }

        val required = spec.sizeBytes + DOWNLOAD_SPACE_MARGIN_BYTES
        if (dir.usableSpace in 1 until required) {
            throw IOException(
                "Not enough free space: need ${formatMb(required)}, " +
                    "available ${formatMb(dir.usableSpace)}"
            )
        }

        val part = File(dir, spec.fileName + PART_SUFFIX)
        part.delete()
        val connection = try {
            (URL(spec.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Transcribro-Whisper/Android")
            }
        } catch (e: Exception) {
            throw IOException("Could not connect: ${e.message}", e)
        }

        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IOException("Server returned HTTP $code")
            }
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: spec.sizeBytes
            var downloaded = 0L
            var lastReport = 0L
            connection.inputStream.use { input ->
                part.outputStream().buffered(BUFFER_SIZE).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastReport >= PROGRESS_INTERVAL_MS) {
                            onProgress(downloaded, total)
                            lastReport = now
                        }
                    }
                }
            }
            onProgress(downloaded, total)

            if (downloaded != spec.sizeBytes) {
                throw IOException(
                    "Size mismatch: expected ${formatBytes(spec.sizeBytes)}, got ${formatBytes(downloaded)}"
                )
            }
            if (!hasGgmlMagic(part)) {
                throw IOException("Downloaded file is not a ggml Whisper model")
            }
            val digest = sha256Hex(part)
            if (!digest.equals(spec.sha256, ignoreCase = true)) {
                throw IOException("SHA-256 mismatch: the downloaded file is corrupted")
            }
            if (target.exists() && !target.delete()) {
                throw IOException("Could not replace existing file ${target.name}")
            }
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            target
        } catch (t: Throwable) {
            runCatching { part.delete() }
            throw if (t is IOException) t else IOException(t.message ?: "Download failed", t)
        } finally {
            connection.disconnect()
        }
    }

    /** Copies a user-picked `.bin` file into internal model storage. */
    suspend fun importModelFromUri(uri: Uri): File = withContext(Dispatchers.IO) {
        val resolver = appContext.contentResolver
        var name = queryDisplayName(uri) ?: "imported-model"
        name = name.substringAfterLast('/').substringAfterLast('\\')
        name = name.map { c -> if (c.isLetterOrDigit() || c == '.' || c == '_' || c == '-') c else '_' }
            .joinToString("")
        if (!name.lowercase().endsWith(MODEL_EXTENSION)) name += MODEL_EXTENSION

        val dir = internalModelsDir
        val target = File(dir, name)
        val part = File(dir, name + PART_SUFFIX)
        part.delete()
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException("Cannot open the selected file")
            input.use { src ->
                part.outputStream().buffered(BUFFER_SIZE).use { dst ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val read = src.read(buffer)
                        if (read < 0) break
                        dst.write(buffer, 0, read)
                    }
                }
            }
            if (!hasGgmlMagic(part)) {
                throw IOException("Selected file is not a ggml Whisper model")
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            target
        } catch (t: Throwable) {
            runCatching { part.delete() }
            throw if (t is IOException) t else IOException(t.message ?: "Import failed", t)
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) cursor.getString(index) else null
                    } else null
                }
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        const val MODELS_DIR_NAME = "models"
        const val ACTIVE_FILE_NAME = "active.txt"
        const val MODEL_EXTENSION = ".bin"
        const val PART_SUFFIX = ".part"
        private const val BUFFER_SIZE = 256 * 1024
        private const val PROGRESS_INTERVAL_MS = 200L
        private const val DOWNLOAD_SPACE_MARGIN_BYTES = 32L * 1024L * 1024L

        fun hasGgmlMagic(file: File): Boolean {
            if (!file.isFile || file.length() < 4) return false
            val header = ByteArray(4)
            val read = FileInputStream(file).use { it.read(header) }
            return read == 4 && header[0] == 'g'.code.toByte() && header[1] == 'g'.code.toByte() &&
                header[2] == 'm'.code.toByte() && header[3] == 'l'.code.toByte()
        }

        fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun formatBytes(bytes: Long): String = when {
            bytes >= 1024L * 1024L * 1024L -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
            bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
            else -> "$bytes B"
        }

        private fun formatMb(bytes: Long): String = "%.1f MB".format(bytes / (1024.0 * 1024.0))
    }
}
