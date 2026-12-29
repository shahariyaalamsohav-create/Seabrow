package tech.xvanturing.freeproxy.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.data.model.AutoClickerPreset
import tech.xvanturing.freeproxy.data.model.AutoClickerPresetImportResult
import tech.xvanturing.freeproxy.ui.components.FreeProxyTextField
import tech.xvanturing.freeproxy.ui.components.LiquidGlassTonalButton
import tech.xvanturing.freeproxy.ui.theme.ConnectedGreen
import java.text.DateFormat
import java.util.Date

@Composable
fun AutoClickerPresetsSection(
    presets: List<AutoClickerPreset>,
    profileCount: Int,
    totalTargetCount: Int,
    isTimerRunning: Boolean,
    onSavePreset: (String) -> Unit,
    onLoadPreset: (AutoClickerPreset) -> Unit,
    onOverwritePreset: (AutoClickerPreset) -> Unit,
    onRenamePreset: (AutoClickerPreset, String) -> Unit,
    onDeletePreset: (AutoClickerPreset) -> Unit,
    onExportAllPresetsJson: () -> String,
    onExportSinglePresetJson: (AutoClickerPreset) -> String,
    onImportPresetsJson: (String, (AutoClickerPresetImportResult) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showSaveDialog by remember { mutableStateOf(false) }
    var showImportMenu by remember { mutableStateOf(false) }
    var showExportMenu by remember { mutableStateOf(false) }
    var showPasteImportDialog by remember { mutableStateOf(false) }
    var pendingSingleExport by remember { mutableStateOf<AutoClickerPreset?>(null) }
    var renameTarget by remember { mutableStateOf<AutoClickerPreset?>(null) }
    var overwriteTarget by remember { mutableStateOf<AutoClickerPreset?>(null) }
    var deleteTarget by remember { mutableStateOf<AutoClickerPreset?>(null) }

    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val content = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                }.getOrNull()
            }
            if (content == null) {
                Toast.makeText(
                    context,
                    context.getString(R.string.clicker_preset_import_failed),
                    Toast.LENGTH_SHORT,
                ).show()
                return@launch
            }
            onImportPresetsJson(content) { result ->
                showPresetImportFeedback(context, result)
            }
        }
    }

    val exportAllFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val count = presets.size
        val payload = onExportAllPresetsJson()
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                        it.write(payload)
                    } != null
                }.getOrDefault(false)
            }
            Toast.makeText(
                context,
                if (ok) {
                    context.getString(R.string.clicker_preset_export_success, count)
                } else {
                    context.getString(R.string.clicker_preset_export_failed)
                },
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    val exportSingleFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val preset = pendingSingleExport
        pendingSingleExport = null
        if (uri == null || preset == null) return@rememberLauncherForActivityResult
        val payload = onExportSinglePresetJson(preset)
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                        it.write(payload)
                    } != null
                }.getOrDefault(false)
            }
            Toast.makeText(
                context,
                if (ok) {
                    context.getString(R.string.clicker_preset_export_success, 1)
                } else {
                    context.getString(R.string.clicker_preset_export_failed)
                },
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.clicker_presets_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.clicker_presets_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            LiquidGlassTonalButton(
                onClick = { showSaveDialog = true },
                modifier = Modifier.testTag("clicker_save_preset_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.BookmarkAdd,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.clicker_preset_save_btn))
            }
        }

        // Device-to-device transfer controls (Import / Export via JSON file or clipboard)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f)) {
                LiquidGlassTonalButton(
                    onClick = { showImportMenu = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("clicker_preset_import_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.clicker_preset_import))
                }
                DropdownMenu(
                    expanded = showImportMenu,
                    onDismissRequest = { showImportMenu = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.clicker_preset_import_file)) },
                        leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                        onClick = {
                            showImportMenu = false
                            importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
                        modifier = Modifier.testTag("clicker_preset_import_file_item"),
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.clicker_preset_import_paste)) },
                        leadingIcon = { Icon(Icons.Rounded.ContentPaste, contentDescription = null) },
                        onClick = {
                            showImportMenu = false
                            showPasteImportDialog = true
                        },
                        modifier = Modifier.testTag("clicker_preset_import_paste_item"),
                    )
                }
            }

            Box(modifier = Modifier.weight(1f)) {
                LiquidGlassTonalButton(
                    onClick = {
                        if (presets.isEmpty()) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.clicker_preset_export_empty),
                                Toast.LENGTH_SHORT,
                            ).show()
                        } else {
                            showExportMenu = true
                        }
                    },
                    enabled = presets.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("clicker_preset_export_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Upload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.clicker_preset_export))
                }
                DropdownMenu(
                    expanded = showExportMenu,
                    onDismissRequest = { showExportMenu = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.clicker_preset_export_file)) },
                        leadingIcon = { Icon(Icons.Rounded.SaveAlt, contentDescription = null) },
                        onClick = {
                            showExportMenu = false
                            exportAllFileLauncher.launch("sra_clicker_presets_${presetTimestampSuffix()}.json")
                        },
                        modifier = Modifier.testTag("clicker_preset_export_file_item"),
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.clicker_preset_export_copy)) },
                        leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                        onClick = {
                            showExportMenu = false
                            copyTextToClipboard(
                                context = context,
                                label = "SRA Clicker Presets JSON",
                                text = onExportAllPresetsJson(),
                            )
                            Toast.makeText(
                                context,
                                context.getString(R.string.clicker_preset_export_copied, presets.size),
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        modifier = Modifier.testTag("clicker_preset_export_copy_item"),
                    )
                }
            }
        }

        AnimatedVisibility(visible = presets.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bookmarks,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.clicker_presets_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (presets.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { preset ->
                    ClickerPresetRow(
                        preset = preset,
                        loadEnabled = !isTimerRunning,
                        onLoad = { onLoadPreset(preset) },
                        onShareText = {
                            sharePresetJsonText(
                                context = context,
                                title = preset.name,
                                payload = onExportSinglePresetJson(preset),
                            )
                        },
                        onCopyJson = {
                            copyTextToClipboard(
                                context = context,
                                label = "SRA Preset: ${preset.name}",
                                text = onExportSinglePresetJson(preset),
                            )
                            Toast.makeText(
                                context,
                                context.getString(R.string.clicker_preset_single_copied, preset.name),
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onSaveJsonFile = {
                            pendingSingleExport = preset
                            val safe = sanitizePresetFileName(preset.name)
                            exportSingleFileLauncher.launch("sra_preset_${safe}_${presetTimestampSuffix()}.json")
                        },
                        onOverwrite = { overwriteTarget = preset },
                        onRename = { renameTarget = preset },
                        onDelete = { deleteTarget = preset },
                    )
                }
            }
        }
    }

    if (showPasteImportDialog) {
        ImportPresetsPasteDialog(
            onDismiss = { showPasteImportDialog = false },
            onImport = { rawText ->
                showPasteImportDialog = false
                onImportPresetsJson(rawText) { result ->
                    showPresetImportFeedback(context, result)
                }
            },
        )
    }

    if (showSaveDialog) {
        PresetNameDialog(
            title = stringResource(R.string.clicker_preset_save_dialog_title),
            initialName = stringResource(R.string.clicker_preset_default_name, presets.size + 1),
            helperText = stringResource(
                R.string.clicker_preset_save_summary,
                profileCount,
                totalTargetCount,
            ),
            confirmLabel = stringResource(R.string.save),
            onDismiss = { showSaveDialog = false },
            onConfirm = { name ->
                showSaveDialog = false
                onSavePreset(name)
            },
        )
    }

    renameTarget?.let { target ->
        PresetNameDialog(
            title = stringResource(R.string.clicker_preset_rename_dialog_title),
            initialName = target.name,
            helperText = null,
            confirmLabel = stringResource(R.string.save),
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                onRenamePreset(target, newName)
            },
        )
    }

    overwriteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { overwriteTarget = null },
            title = { Text(stringResource(R.string.clicker_preset_overwrite_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.clicker_preset_overwrite_message,
                        target.name,
                        profileCount,
                        totalTargetCount,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        overwriteTarget = null
                        onOverwritePreset(target)
                    },
                    modifier = Modifier.testTag("clicker_preset_overwrite_confirm"),
                ) {
                    Text(stringResource(R.string.clicker_preset_update_btn))
                }
            },
            dismissButton = {
                TextButton(onClick = { overwriteTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.clicker_preset_delete_title)) },
            text = {
                Text(stringResource(R.string.clicker_preset_delete_message, target.name))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        onDeletePreset(target)
                    },
                    modifier = Modifier.testTag("clicker_preset_delete_confirm"),
                ) {
                    Text(
                        text = stringResource(R.string.delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun ClickerPresetRow(
    preset: AutoClickerPreset,
    loadEnabled: Boolean,
    onLoad: () -> Unit,
    onShareText: () -> Unit,
    onCopyJson: () -> Unit,
    onSaveJsonFile: () -> Unit,
    onOverwrite: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var showShareMenu by remember { mutableStateOf(false) }
    val dateLabel = remember(preset.createdAtMillis) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            .format(Date(preset.createdAtMillis))
    }
    val loopLabel = stringResource(
        if (preset.autoLoopEnabled) R.string.clicker_preset_loop_on else R.string.clicker_preset_loop_once,
    )

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("clicker_preset_card_${preset.id}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = preset.name,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(
                            R.string.clicker_preset_meta_fmt,
                            preset.profiles.size,
                            preset.totalTargets,
                            preset.leadBeforeConnectSeconds,
                            preset.durationSeconds,
                            loopLabel,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                LiquidGlassTonalButton(
                    onClick = onLoad,
                    enabled = loadEnabled,
                    modifier = Modifier.testTag("clicker_preset_load_${preset.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = if (loadEnabled) ConnectedGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.clicker_preset_load_btn))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = dateLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        IconButton(
                            onClick = { showShareMenu = true },
                            modifier = Modifier.testTag("clicker_preset_share_${preset.id}"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = stringResource(R.string.clicker_preset_share_cd),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = showShareMenu,
                            onDismissRequest = { showShareMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.clicker_preset_share_cd)) },
                                leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                                onClick = {
                                    showShareMenu = false
                                    onShareText()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.clicker_preset_export_file)) },
                                leadingIcon = { Icon(Icons.Rounded.SaveAlt, contentDescription = null) },
                                onClick = {
                                    showShareMenu = false
                                    onSaveJsonFile()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.clicker_preset_export_copy)) },
                                leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                                onClick = {
                                    showShareMenu = false
                                    onCopyJson()
                                },
                            )
                        }
                    }
                    IconButton(
                        onClick = onOverwrite,
                        modifier = Modifier.testTag("clicker_preset_update_${preset.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Save,
                            contentDescription = stringResource(R.string.clicker_preset_update_cd),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = onRename,
                        modifier = Modifier.testTag("clicker_preset_rename_${preset.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = stringResource(R.string.clicker_preset_rename_cd),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("clicker_preset_delete_${preset.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.clicker_preset_delete_cd),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetNameDialog(
    title: String,
    initialName: String,
    helperText: String?,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var nameText by remember(initialName) { mutableStateOf(initialName) }
    val trimmed = nameText.trim()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FreeProxyTextField(
                    value = nameText,
                    onValueChange = { if (it.length <= 40) nameText = it },
                    label = { Text(stringResource(R.string.clicker_preset_name_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("clicker_preset_name_input"),
                )
                if (!helperText.isNullOrBlank()) {
                    Text(
                        text = helperText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(trimmed) },
                enabled = trimmed.isNotEmpty(),
                modifier = Modifier.testTag("clicker_preset_dialog_save"),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
