package tech.xvanturing.freeproxy.browser

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.xvanturing.freeproxy.data.model.ThemeMode
import tech.xvanturing.freeproxy.ui.theme.FreeProxyTheme
import java.util.UUID

class UserscriptsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UserscriptManager.ensureLoaded(this)
        enableEdgeToEdge()
        setContent {
            FreeProxyTheme(themeMode = ThemeMode.SYSTEM, dynamicColor = true) {
                UserscriptsScreen(onBack = { finish() })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserscriptsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scripts by UserscriptManager.scripts.collectAsStateWithLifecycle()
    val logs by UserscriptManager.logs.collectAsStateWithLifecycle()
    var editingScript by remember { mutableStateOf<Userscript?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    var scriptToDelete by remember { mutableStateOf<Userscript?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val displayName = uri.lastPathSegment
                    ?.substringAfterLast('/')
                    ?.substringBeforeLast('.')
                    ?.takeIf { it.isNotBlank() }
                    ?: "Imported Script"
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    .orEmpty()
                if (text.isNotBlank()) {
                    val created = UserscriptManager.createFromRawCode(context, text, fallbackName = displayName)
                    Toast.makeText(context, "Imported: ${created.name}", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Selected file is empty", Toast.LENGTH_SHORT).show()
                }
            }.onFailure { err ->
                Toast.makeText(context, "Import failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Userscripts", fontWeight = FontWeight.SemiBold)
                        Text(
                            "${scripts.count { it.enabled }} active · ${scripts.size} total",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("userscripts_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showLogs = true },
                        modifier = Modifier.testTag("userscripts_logs"),
                    ) {
                        Icon(Icons.Rounded.Terminal, contentDescription = "Script Logs")
                    }
                    IconButton(
                        onClick = {
                            importLauncher.launch(arrayOf("text/*", "application/javascript", "application/x-javascript", "*/*"))
                        },
                        modifier = Modifier.testTag("userscripts_import"),
                    ) {
                        Icon(Icons.Rounded.FileOpen, contentDescription = "Import .user.js")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingScript = null
                    showEditor = true
                },
                modifier = Modifier.testTag("userscripts_add_fab"),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Add Userscript")
            }
        },
    ) { padding ->
        if (scripts.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.size(72.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.Code,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(36.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "No userscripts installed",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Add a Tampermonkey/Greasemonkey script by pasting code or importing a .user.js file. Supports @match, @run-at, GM_getValue, GM_setValue, and GM_setClipboard.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(20.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = {
                                editingScript = null
                                showEditor = true
                            },
                            modifier = Modifier.testTag("userscripts_add_empty"),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("New Script")
                        }
                        OutlinedButton(
                            onClick = {
                                importLauncher.launch(arrayOf("text/*", "application/javascript", "*/*"))
                            },
                            modifier = Modifier.testTag("userscripts_import_empty"),
                        ) {
                            Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Import .user.js")
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(scripts, key = { it.id }) { script ->
                    UserscriptItemCard(
                        script = script,
                        onToggle = { enabled -> UserscriptManager.setEnabled(context, script.id, enabled) },
                        onEdit = {
                            editingScript = script
                            showEditor = true
                        },
                        onRunNow = {
                            val wrapped = UserscriptManager.buildWrappedScript(script, forceRun = true)
                            val ran = BrowserRuntimeBridge.runJsOnActiveWebView(wrapped)
                            Toast.makeText(
                                context,
                                if (ran) "Executed '${script.name}' on active tab" else "Open Browser tab first to run script",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onDelete = { scriptToDelete = script },
                    )
                }
                item { Spacer(Modifier.height(72.dp)) }
            }
        }
    }

    if (showEditor) {
        UserscriptEditorDialog(
            initial = editingScript,
            onDismiss = { showEditor = false },
            onSave = { saved ->
                UserscriptManager.addOrUpdate(context, saved)
                showEditor = false
                Toast.makeText(context, "Saved '${saved.name}'", Toast.LENGTH_SHORT).show()
            },
        )
    }

    scriptToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { scriptToDelete = null },
            title = { Text("Delete userscript?") },
            text = { Text("“${target.name}” will be removed permanently.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        UserscriptManager.delete(context, target.id)
                        scriptToDelete = null
                    },
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { scriptToDelete = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showLogs) {
        UserscriptLogsDialog(
            logs = logs,
            onClear = { UserscriptManager.clearLogs() },
            onDismiss = { showLogs = false },
        )
    }
}

@Composable
private fun UserscriptLogsDialog(
    logs: List<UserscriptManager.UserscriptLogEntry>,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val timeFmt = remember { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Userscript Live Log",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "Shows script runs, errors, and GM_xmlhttpRequest status",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onClear, modifier = Modifier.testTag("userscripts_logs_clear")) {
                        Text("Clear")
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (logs.isEmpty()) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "No logs yet. Open a matching page in Browser to see script runs and Firebase requests.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(logs) { entry ->
                            val badgeColor = when (entry.level) {
                                "OK" -> MaterialTheme.colorScheme.tertiary
                                "ERR" -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.primary
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            timeFmt.format(java.util.Date(entry.timeMs)),
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            entry.level,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = badgeColor,
                                        )
                                        Text(
                                            entry.source,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        entry.message,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = onDismiss, modifier = Modifier.testTag("userscripts_logs_close")) {
                        Text("Close")
                    }
                }
            }
        }
    }
}

@Composable
private fun UserscriptItemCard(
    script: Userscript,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onRunNow: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        script.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (script.description.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            script.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = script.enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("userscript_toggle_${script.id}"),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        script.runAt,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        script.matches.joinToString(", "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                IconButton(onClick = onRunNow, modifier = Modifier.testTag("userscript_run_${script.id}")) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Run now")
                }
                IconButton(onClick = onEdit, modifier = Modifier.testTag("userscript_edit_${script.id}")) {
                    Icon(Icons.Rounded.Edit, contentDescription = "Edit")
                }
                IconButton(onClick = onDelete, modifier = Modifier.testTag("userscript_delete_${script.id}")) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun UserscriptEditorDialog(
    initial: Userscript?,
    onDismiss: () -> Unit,
    onSave: (Userscript) -> Unit,
) {
    val defaultTemplate = remember {
        """
        // ==UserScript==
        // @name         New Userscript
        // @version      1.0
        // @description  Custom automation script
        // @match        *://*.facebook.com/*
        // @run-at       document-end
        // ==/UserScript==

        (function() {
            'use strict';
            GM_log('Script loaded on', location.href);
        })();
        """.trimIndent()
    }

    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var matchesText by remember { mutableStateOf(initial?.matches?.joinToString("\n") ?: "*") }
    var runAt by remember { mutableStateOf(initial?.runAt ?: "document-end") }
    var code by remember { mutableStateOf(initial?.code ?: defaultTemplate) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    if (initial == null) "Add Userscript" else "Edit Userscript",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name (auto-detected from @name if empty)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("userscript_name_input"),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = matchesText,
                    onValueChange = { matchesText = it },
                    label = { Text("Match URL patterns (one per line, e.g. *://*.facebook.com/*)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth().testTag("userscript_match_input"),
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("document-start", "document-end", "document-idle").forEach { stage ->
                        FilterChip(
                            selected = runAt == stage,
                            onClick = { runAt = stage },
                            label = { Text(stage) },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("JavaScript Code") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    minLines = 12,
                    maxLines = 22,
                    modifier = Modifier.fillMaxWidth().testTag("userscript_code_input"),
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val meta = UserscriptManager.parseMetadata(code)
                            val resolvedName = name.trim().ifEmpty {
                                meta.name?.takeIf { it.isNotBlank() } ?: "Untitled Script"
                            }
                            val manualMatches = matchesText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                            val resolvedMatches = meta.matches.ifEmpty { manualMatches }.ifEmpty { listOf("*") }
                            val resolvedRunAt = if (code.contains("@run-at")) meta.runAt else runAt
                            onSave(
                                Userscript(
                                    id = initial?.id ?: UUID.randomUUID().toString(),
                                    name = resolvedName,
                                    description = meta.description.ifEmpty { initial?.description.orEmpty() },
                                    version = meta.version,
                                    matches = resolvedMatches,
                                    excludes = meta.excludes.ifEmpty { initial?.excludes.orEmpty() },
                                    runAt = resolvedRunAt,
                                    code = code,
                                    enabled = initial?.enabled ?: true,
                                    updatedAt = System.currentTimeMillis(),
                                    namespace = meta.namespace.ifEmpty { initial?.namespace.orEmpty() },
                                    author = meta.author.ifEmpty { initial?.author.orEmpty() },
                                    grants = meta.grants.ifEmpty { initial?.grants.orEmpty() },
                                    noFrames = meta.noFrames,
                                    rawMeta = meta.rawMeta.ifEmpty { initial?.rawMeta.orEmpty() },
                                ),
                            )
                        },
                        enabled = code.isNotBlank(),
                        modifier = Modifier.testTag("userscript_save_btn"),
                    ) {
                        Text("Save Script")
                    }
                }
            }
        }
    }
}
