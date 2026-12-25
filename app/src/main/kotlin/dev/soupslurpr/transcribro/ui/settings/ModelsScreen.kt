package dev.soupslurpr.transcribro.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.soupslurpr.transcribro.models.DownloadProgress
import dev.soupslurpr.transcribro.models.InstalledModel
import dev.soupslurpr.transcribro.models.ModelLocation
import dev.soupslurpr.transcribro.models.ModelsUiState
import dev.soupslurpr.transcribro.models.ModelsViewModel
import dev.soupslurpr.transcribro.models.WhisperModelCatalog
import dev.soupslurpr.transcribro.models.WhisperModelSpec
import dev.soupslurpr.transcribro.models.WhisperModelStore
import dev.soupslurpr.transcribro.ui.reusablecomposables.ScreenLazyColumn

@Composable
fun ModelsScreen(
    viewModel: ModelsViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importModel(uri)
    }

    val actionsBusy = state.download != null || state.busy

    ScreenLazyColumn(
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "active") { ActiveModelCard(state) }

        state.message?.let { message ->
            item(key = "message") {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(message)
                        TextButton(onClick = viewModel::clearMessage) { Text("Dismiss") }
                    }
                }
            }
        }

        item(key = "storage") { StorageCard(state) }

        state.download?.let { progress ->
            item(key = "download-progress") { DownloadProgressCard(progress) }
        }

        item(key = "installed-header") { SettingsCategory("Installed models") }
        if (state.models.isEmpty()) {
            item(key = "no-models") {
                Text(
                    "No models installed. Download one below or push a .bin file via adb into the " +
                        "external models directory shown above.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        items(
            items = state.models,
            key = { model -> model.file.absolutePath },
        ) { model ->
            InstalledModelCard(
                model = model,
                isActive = model.fileName == state.activeFileName,
                actionsEnabled = !actionsBusy,
                onUse = { viewModel.useModel(model) },
                onVerify = { viewModel.verifyModel(model) },
                onDelete = { viewModel.deleteModel(model) },
            )
        }

        item(key = "download-header") { SettingsCategory("Download models") }
        items(
            items = WhisperModelCatalog.models,
            key = { spec -> "spec-" + spec.fileName },
        ) { spec ->
            val installed = state.models.any { it.fileName == spec.fileName }
            DownloadSpecCard(
                spec = spec,
                installed = installed,
                isDownloading = state.download?.fileName == spec.fileName,
                anythingBusy = actionsBusy,
                onDownload = { viewModel.downloadModel(spec) },
            )
        }

        item(key = "import-header") { SettingsCategory("Import from device") }
        item(key = "import") {
            Column {
                Text(
                    "Pick a ggml Whisper model (.bin, multilingual — not .en) from device storage. " +
                        "The file is copied into app storage and checked for the ggml header; " +
                        "catalog models are also verified against their size and SHA-256.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                    enabled = !actionsBusy,
                ) {
                    Text("Import .bin file")
                }
            }
        }
    }
}

@Composable
private fun ActiveModelCard(state: ModelsUiState) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Active model", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(4.dp))
            if (state.activeFileName != null) {
                Text(state.activeFileName, fontWeight = FontWeight.SemiBold)
                state.activePath?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            } else {
                Text(
                    "None. Recognition will fail with an error until a model is installed.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun StorageCard(state: ModelsUiState) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Storage", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Used by models: ${WhisperModelStore.formatBytes(state.totalUsedBytes)} · " +
                    "Free: ${WhisperModelStore.formatBytes(state.freeSpaceBytes)}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                "Internal models dir:",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(state.internalDir, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            state.externalDir?.let { external ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "External models dir (adb push target):",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(external, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                Text(
                    "adb push ggml-large-v3-turbo-q5_0.bin $external/",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "Active model without UI: write the model file name into active.txt in either models " +
                    "directory (for example: adb shell \"echo ggml-small-q8_0.bin > " +
                    "${state.externalDir ?: "<external models dir>"}/active.txt\"). " +
                    "If active.txt is missing, the recommended installed model is chosen automatically.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun DownloadProgressCard(progress: DownloadProgress) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                if (progress.total > 0) "Downloading ${progress.fileName}" else "Working…",
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { progress.fraction },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "${WhisperModelStore.formatBytes(progress.downloaded)} / " +
                    "${WhisperModelStore.formatBytes(progress.total)} " +
                    "(${(progress.fraction * 100).toInt()}%)",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun InstalledModelCard(
    model: InstalledModel,
    isActive: Boolean,
    actionsEnabled: Boolean,
    onUse: () -> Unit,
    onVerify: () -> Unit,
    onDelete: () -> Unit,
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(model.displayName, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${WhisperModelStore.formatBytes(model.sizeBytes)} · " +
                            if (model.location == ModelLocation.INTERNAL) "internal storage" else "external storage (adb)",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (isActive) {
                    Text(
                        "● Active",
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            model.spec?.let {
                Text(
                    it.description,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (!model.sizeMatchesCatalog) {
                Text(
                    "Size differs from the catalog (expected " +
                        "${WhisperModelStore.formatBytes(model.spec!!.sizeBytes)}) — run Verify.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                model.file.absolutePath,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
            Row(modifier = Modifier.padding(top = 4.dp)) {
                if (!isActive) {
                    TextButton(onClick = onUse, enabled = actionsEnabled) { Text("Use") }
                }
                TextButton(onClick = onVerify, enabled = actionsEnabled) { Text("Verify") }
                TextButton(onClick = onDelete, enabled = actionsEnabled) { Text("Delete") }
            }
        }
    }
}

@Composable
private fun DownloadSpecCard(
    spec: WhisperModelSpec,
    installed: Boolean,
    isDownloading: Boolean,
    anythingBusy: Boolean,
    onDownload: () -> Unit,
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(spec.displayName, fontWeight = FontWeight.SemiBold)
                    Text(
                        WhisperModelStore.formatBytes(spec.sizeBytes),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (spec.recommended) {
                    Text(
                        "Recommended",
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Text(
                spec.description,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(modifier = Modifier.height(8.dp))
            when {
                installed -> Text(
                    "Installed ✓",
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                isDownloading -> Text("Downloading…", fontWeight = FontWeight.SemiBold)
                else -> Button(
                    onClick = onDownload,
                    enabled = !anythingBusy,
                ) {
                    Text("Download")
                }
            }
        }
    }
}
