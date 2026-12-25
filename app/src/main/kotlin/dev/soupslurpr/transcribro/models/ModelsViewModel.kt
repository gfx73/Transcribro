package dev.soupslurpr.transcribro.models

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DownloadProgress(
    val fileName: String,
    val downloaded: Long,
    val total: Long,
) {
    val fraction: Float
        get() = if (total > 0L) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
}

data class ModelsUiState(
    val models: List<InstalledModel> = emptyList(),
    val activeFileName: String? = null,
    val activePath: String? = null,
    val totalUsedBytes: Long = 0L,
    val freeSpaceBytes: Long = 0L,
    val internalDir: String = "",
    val externalDir: String? = null,
    val download: DownloadProgress? = null,
    val busy: Boolean = false,
    val message: String? = null,
)

class ModelsViewModel(application: Application) : AndroidViewModel(application) {
    private val store = WhisperModelStore(application)

    private val _uiState = MutableStateFlow(ModelsUiState())
    val uiState: StateFlow<ModelsUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val installed = withContext(Dispatchers.IO) { store.installedModels() }
            val active = withContext(Dispatchers.IO) { store.resolveActiveModelFile() }
            val internalDir = store.internalModelsDir
            _uiState.update {
                it.copy(
                    models = installed,
                    activeFileName = active?.name,
                    activePath = active?.absolutePath,
                    totalUsedBytes = installed.sumOf { model -> model.sizeBytes },
                    freeSpaceBytes = internalDir.usableSpace,
                    internalDir = internalDir.absolutePath,
                    externalDir = store.externalModelsDir?.absolutePath,
                )
            }
        }
    }

    fun useModel(model: InstalledModel) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.setActiveModel(model.fileName) }
            _uiState.update {
                it.copy(
                    message = "Active model: ${model.displayName}",
                    activeFileName = model.fileName,
                    activePath = model.file.absolutePath,
                )
            }
            refresh()
        }
    }

    fun deleteModel(model: InstalledModel) {
        if (_uiState.value.download != null) return
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) { store.deleteModel(model) }
            _uiState.update {
                it.copy(
                    message = if (deleted) "Deleted ${model.displayName}"
                    else "Could not delete ${model.fileName}"
                )
            }
            refresh()
        }
    }

    fun downloadModel(spec: WhisperModelSpec) {
        if (_uiState.value.download != null || _uiState.value.busy) return
        val hadActiveModel = _uiState.value.activeFileName != null
        _uiState.update {
            it.copy(
                download = DownloadProgress(spec.fileName, 0L, spec.sizeBytes),
                message = null,
            )
        }
        viewModelScope.launch {
            try {
                store.downloadModel(spec) { downloaded, total ->
                    _uiState.update { state ->
                        if (state.download?.fileName == spec.fileName) {
                            state.copy(download = DownloadProgress(spec.fileName, downloaded, total))
                        } else {
                            state
                        }
                    }
                }
                if (!hadActiveModel) {
                    withContext(Dispatchers.IO) { store.setActiveModel(spec.fileName) }
                }
                _uiState.update {
                    it.copy(download = null, message = "Downloaded and verified ${spec.displayName}")
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(download = null, message = "Download failed: ${t.message ?: "unknown error"}")
                }
            }
            refresh()
        }
    }

    fun importModel(uri: Uri) {
        if (_uiState.value.download != null || _uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    busy = true,
                    message = "Importing model from storage…",
                )
            }
            try {
                val file = store.importModelFromUri(uri)
                if (store.requestedActiveFileName() == null) {
                    withContext(Dispatchers.IO) { store.setActiveModel(file.name) }
                }
                _uiState.update {
                    it.copy(
                        busy = false,
                        message = "Imported ${file.name} and verified it is a ggml model",
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        busy = false,
                        message = "Import failed: ${t.message ?: "unknown error"}",
                    )
                }
            }
            refresh()
        }
    }

    fun verifyModel(model: InstalledModel) {
        if (_uiState.value.busy || _uiState.value.download != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, message = "Verifying ${model.fileName}…") }
            val result = withContext(Dispatchers.IO) { store.verifyModel(model) }
            _uiState.update {
                it.copy(
                    busy = false,
                    message = "${model.fileName}: ${result.message}",
                )
            }
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }
}
