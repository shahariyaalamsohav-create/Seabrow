package tech.xvanturing.freeproxy.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.data.model.ProxyProfile
import tech.xvanturing.freeproxy.data.model.ProxyProfileImportResult
import tech.xvanturing.freeproxy.data.model.ProxyProfileTransfer
import tech.xvanturing.freeproxy.data.model.ProxyType
import tech.xvanturing.freeproxy.ui.MainViewModel
import tech.xvanturing.freeproxy.ui.components.LiquidGlassExtendedFab
import tech.xvanturing.freeproxy.ui.components.LiquidGlassTonalButton
import tech.xvanturing.freeproxy.ui.components.ResponsiveContainer
import tech.xvanturing.freeproxy.vpn.FreeProxyVpnService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfilesScreen(
    viewModel: MainViewModel,
    contentPadding: PaddingValues,
    onOpenLogging: () -> Unit,
    // 转场淡出期间导航层会置为 false，避免“残影”FAB 响应点击
    fabEnabled: Boolean = true,
) {
    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val activeProfile by viewModel.activeProfile.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var editing by remember { mutableStateOf<ProxyProfile?>(null) }
    var pendingDelete by remember { mutableStateOf<ProxyProfile?>(null) }
    var showImportMenu by remember { mutableStateOf(false) }
    var showExportMenu by remember { mutableStateOf(false) }
    var showPasteImportDialog by remember { mutableStateOf(false) }

    fun showToast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun showImportFeedback(result: ProxyProfileImportResult) {
        val message = when {
            result.addedCount > 0 && result.skippedDuplicates > 0 ->
                context.getString(
                    R.string.profile_import_success_skipped,
                    result.addedCount,
                    result.skippedDuplicates,
                )

            result.addedCount > 0 ->
                context.getString(R.string.profile_import_success, result.addedCount)

            result.skippedDuplicates > 0 ->
                context.getString(R.string.profile_import_all_duplicates, result.skippedDuplicates)

            else -> context.getString(R.string.profile_import_empty)
        }
        showToast(message)
    }

    fun timestampSuffix(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    // SAF launcher: Import proxy profiles from a .json or .txt file (zero storage permission needed)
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
                showToast(context.getString(R.string.profile_import_failed))
                return@launch
            }
            viewModel.importProfilesFromText(content) { result ->
                showImportFeedback(result)
            }
        }
    }

    // SAF launcher: Export full JSON backup file
    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val count = profiles.size
        val payload = viewModel.exportProfilesJson()
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                        it.write(payload)
                    } != null
                }.getOrDefault(false)
            }
            showToast(
                if (ok) {
                    context.getString(R.string.profile_export_success, count)
                } else {
                    context.getString(R.string.profile_export_failed)
                },
            )
        }
    }

    // SAF launcher: Export URI text list (.txt)
    val exportTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val count = profiles.size
        val payload = viewModel.exportProfilesUriLines()
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                        it.write(payload)
                    } != null
                }.getOrDefault(false)
            }
            showToast(
                if (ok) {
                    context.getString(R.string.profile_export_success, count)
                } else {
                    context.getString(R.string.profile_export_failed)
                },
            )
        }
    }

    val listPadding = PaddingValues(
        start = 16.dp,
        end = 16.dp,
        top = 8.dp,
        bottom = contentPadding.calculateBottomPadding() + 88.dp,
    )

    ResponsiveContainer {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(stringResource(R.string.profiles_title)) },
                actions = {
                    // Import button + menu
                    Box {
                        IconButton(
                            onClick = { showImportMenu = true },
                            modifier = Modifier.testTag("profiles_import_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = stringResource(R.string.profile_import),
                            )
                        }
                        DropdownMenu(
                            expanded = showImportMenu,
                            onDismissRequest = { showImportMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.profile_import_file)) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                                },
                                onClick = {
                                    showImportMenu = false
                                    importFileLauncher.launch(
                                        arrayOf("application/json", "text/plain", "*/*"),
                                    )
                                },
                                modifier = Modifier.testTag("profiles_import_file_item"),
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.profile_import_paste)) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.ContentPaste, contentDescription = null)
                                },
                                onClick = {
                                    showImportMenu = false
                                    showPasteImportDialog = true
                                },
                                modifier = Modifier.testTag("profiles_import_paste_item"),
                            )
                        }
                    }

                    // Export button + menu
                    Box {
                        IconButton(
                            onClick = {
                                if (profiles.isEmpty()) {
                                    showToast(context.getString(R.string.profile_export_empty))
                                } else {
                                    showExportMenu = true
                                }
                            },
                            enabled = profiles.isNotEmpty(),
                            modifier = Modifier.testTag("profiles_export_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Upload,
                                contentDescription = stringResource(R.string.profile_export),
                            )
                        }
                        DropdownMenu(
                            expanded = showExportMenu,
                            onDismissRequest = { showExportMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.profile_export_json_file)) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.SaveAlt, contentDescription = null)
                                },
                                onClick = {
                                    showExportMenu = false
                                    exportJsonLauncher.launch("sra_proxies_${timestampSuffix()}.json")
                                },
                                modifier = Modifier.testTag("profiles_export_json_item"),
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.profile_export_txt_file)) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Description, contentDescription = null)
                                },
                                onClick = {
                                    showExportMenu = false
                                    exportTxtLauncher.launch("sra_proxies_${timestampSuffix()}.txt")
                                },
                                modifier = Modifier.testTag("profiles_export_txt_item"),
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.profile_export_copy_json)) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                                },
                                onClick = {
                                    showExportMenu = false
                                    val jsonPayload = viewModel.exportProfilesJson()
                                    context.getSystemService<ClipboardManager>()?.setPrimaryClip(
                                        ClipData.newPlainText("SRA Proxy Profiles JSON", jsonPayload),
                                    )
                                    showToast(
                                        context.getString(
                                            R.string.profile_export_copied,
                                            profiles.size,
                                        ),
                                    )
                                },
                                modifier = Modifier.testTag("profiles_export_copy_json_item"),
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.profile_export_copy_list)) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                                },
                                onClick = {
                                    showExportMenu = false
                                    val lines = viewModel.exportProfilesUriLines()
                                    context.getSystemService<ClipboardManager>()?.setPrimaryClip(
                                        ClipData.newPlainText("SRA Proxy List", lines),
                                    )
                                    showToast(
                                        context.getString(
                                            R.string.profile_export_copied,
                                            profiles.size,
                                        ),
                                    )
                                },
                                modifier = Modifier.testTag("profiles_export_copy_list_item"),
                            )
                        }
                    }
                },
            )
            Box(modifier = Modifier.fillMaxSize()) {
                if (profiles.isEmpty()) {
                    EmptyProfiles(
                        onImportFile = {
                            importFileLauncher.launch(
                                arrayOf("application/json", "text/plain", "*/*"),
                            )
                        },
                        onPasteImport = { showPasteImportDialog = true },
                        modifier = Modifier.padding(listPadding),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = listPadding,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(profiles, key = { it.id }) { profile ->
                            ProfileCard(
                                profile = profile,
                                selected = profile.id == activeProfile?.id,
                                onSelect = {
                                    viewModel.selectProfile(profile.id) {
                                        // 落盘完成后再通知服务热切换；未激活时只改选中项
                                        val state = viewModel.vpnState.value
                                        if (state.isActive && state.profileId != profile.id) {
                                            FreeProxyVpnService.switchProfile(context, profile.id)
                                        }
                                    }
                                },
                                onEdit = { editing = profile },
                                onDuplicate = { viewModel.duplicateProfile(profile) },
                                onDelete = { pendingDelete = profile },
                            )
                        }
                    }
                }

                LiquidGlassExtendedFab(
                    onClick = { if (fabEnabled) onOpenLogging() },
                    icon = { Icon(Icons.Rounded.Analytics, contentDescription = null) },
                    text = { Text(stringResource(R.string.nav_logging)) },
                    tintColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(
                            start = 16.dp,
                            bottom = contentPadding.calculateBottomPadding() + 16.dp,
                        )
                        .testTag("profiles_logging_fab"),
                )

                LiquidGlassExtendedFab(
                    onClick = {
                        if (fabEnabled) {
                            editing = ProxyProfile(id = viewModel.newProfileId(), name = "")
                        }
                    },
                    icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.profile_add)) },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            end = 16.dp,
                            bottom = contentPadding.calculateBottomPadding() + 16.dp,
                        )
                        .testTag("profiles_add_fab"),
                )
            }
        }
    }

    if (showPasteImportDialog) {
        PasteImportProfilesDialog(
            onDismiss = { showPasteImportDialog = false },
            onImport = { rawText, defaultType ->
                showPasteImportDialog = false
                viewModel.importProfilesFromText(rawText, defaultType) { result ->
                    showImportFeedback(result)
                }
            },
        )
    }

    editing?.let { profile ->
        ProfileEditorDialog(
            initial = profile,
            isNew = profiles.none { it.id == profile.id },
            onDismiss = { editing = null },
            onSave = {
                viewModel.saveProfile(it)
                editing = null
            },
        )
    }

    pendingDelete?.let { profile ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.profile_delete_title)) },
            text = { Text(stringResource(R.string.profile_delete_message, profile.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteProfile(profile.id)
                        pendingDelete = null
                    },
                ) {
                    Text(
                        text = stringResource(R.string.delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun PasteImportProfilesDialog(
    onDismiss: () -> Unit,
    onImport: (rawText: String, defaultType: ProxyType) -> Unit,
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var defaultType by remember { mutableStateOf(ProxyType.SOCKS5) }

    val detectedCount by remember(text, defaultType) {
        derivedStateOf {
            ProxyProfileTransfer.parseImport(text, defaultType).size
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profile_import_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = {
                        Text(
                            text = stringResource(R.string.profile_import_dialog_hint),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    minLines = 5,
                    maxLines = 8,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profiles_paste_import_input"),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.profile_import_detected_count, detectedCount),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (detectedCount > 0) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    TextButton(
                        onClick = {
                            val clip = context.getSystemService<ClipboardManager>()
                                ?.primaryClip
                                ?.getItemAt(0)
                                ?.coerceToText(context)
                                ?.toString()
                                .orEmpty()
                            if (clip.isNotBlank()) {
                                text = clip
                            }
                        },
                        modifier = Modifier.testTag("profiles_paste_clipboard_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentPaste,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.profile_import_paste_clipboard))
                    }
                }

                Text(
                    text = stringResource(R.string.profile_import_default_protocol),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProxyType.entries.forEach { type ->
                        FilterChip(
                            selected = defaultType == type,
                            onClick = { defaultType = type },
                            label = { Text(type.displayName) },
                            modifier = Modifier.testTag("profiles_import_type_${type.name.lowercase()}"),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onImport(text, defaultType) },
                enabled = detectedCount > 0,
                modifier = Modifier.testTag("profiles_paste_import_confirm"),
            ) {
                Text(stringResource(R.string.profile_import))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun ProfileCard(
    profile: ProxyProfile,
    selected: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        onClick = onSelect,
        colors = if (selected) {
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        } else {
            CardDefaults.cardColors()
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        // 窄屏（如 360dp 宽）下一行放不下 Radio + 三个操作按钮 + 地址，
        // 改为两行：首行放选择/名称/操作，次行缩进放地址与协议徽章。
        Column(
            modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = selected, onClick = onSelect)
                Text(
                    text = profile.name.ifBlank { profile.host },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    Spacer(Modifier.width(8.dp))
                    Badge { Text(stringResource(R.string.profile_in_use)) }
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.profile_edit))
                }
                IconButton(onClick = onDuplicate) {
                    Icon(
                        Icons.Rounded.ContentCopy,
                        contentDescription = stringResource(R.string.profile_duplicate),
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.delete))
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 48.dp, end = 12.dp),
            ) {
                Text(
                    text = "${profile.host}:${profile.port}",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                ProtocolBadge(profile.type)
            }
        }
    }
}

/** 协议徽章：一眼区分 SOCKS5 与 HTTP，配色固定以免被动态取色冲淡。 */
@Composable
private fun ProtocolBadge(type: ProxyType) {
    val color = when (type) {
        ProxyType.SOCKS5 -> Color(0xFFD81B60)
        ProxyType.HTTP -> Color(0xFF1E88E5)
    }
    Surface(
        color = color.copy(alpha = 0.18f),
        contentColor = color,
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = if (type == ProxyType.SOCKS5) "SOCKS5" else "HTTP",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun EmptyProfiles(
    onImportFile: () -> Unit,
    onPasteImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.profiles_empty),
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.profiles_empty_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LiquidGlassTonalButton(
                onClick = onImportFile,
                modifier = Modifier.testTag("profiles_empty_import_file_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.profile_import_file))
            }
            LiquidGlassTonalButton(
                onClick = onPasteImport,
                modifier = Modifier.testTag("profiles_empty_import_paste_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ContentPaste,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.profile_import))
            }
        }
    }
}
