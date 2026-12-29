package tech.xvanturing.freeproxy.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.data.model.AutoClickerPresetImportResult
import tech.xvanturing.freeproxy.data.model.AutoClickerPresetTransfer
import tech.xvanturing.freeproxy.ui.components.FreeProxyTextField
import tech.xvanturing.freeproxy.ui.components.LiquidGlassTonalButton
import tech.xvanturing.freeproxy.ui.theme.ConnectedGreen
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun presetTimestampSuffix(): String =
    SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

internal fun sanitizePresetFileName(rawName: String): String =
    rawName.trim()
        .lowercase(Locale.US)
        .replace(Regex("[^a-z0-9]+"), "_")
        .trim('_')
        .ifEmpty { "preset" }
        .take(28)

internal fun copyTextToClipboard(context: Context, label: String, text: String) {
    context.getSystemService<ClipboardManager>()?.setPrimaryClip(
        ClipData.newPlainText(label, text),
    )
}

internal fun sharePresetJsonText(context: Context, title: String, payload: String) {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, payload)
    }
    runCatching {
        context.startActivity(Intent.createChooser(sendIntent, title))
    }.onFailure {
        Toast.makeText(context, context.getString(R.string.clicker_preset_export_failed), Toast.LENGTH_SHORT).show()
    }
}

internal fun showPresetImportFeedback(context: Context, result: AutoClickerPresetImportResult) {
    val message = when {
        result.addedCount == 0 && result.skippedDuplicates == 0 ->
            context.getString(R.string.clicker_preset_import_empty)

        result.addedCount == 0 && result.skippedDuplicates > 0 ->
            context.getString(R.string.clicker_preset_import_all_duplicates, result.skippedDuplicates)

        result.skippedDuplicates > 0 ->
            context.getString(
                R.string.clicker_preset_import_success_skipped,
                result.addedCount,
                result.skippedDuplicates,
            )

        else ->
            context.getString(R.string.clicker_preset_import_success, result.addedCount)
    }
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

@Composable
internal fun ImportPresetsPasteDialog(
    onDismiss: () -> Unit,
    onImport: (String) -> Unit,
) {
    val context = LocalContext.current
    var rawText by remember { mutableStateOf("") }
    val detectedCount = remember(rawText) {
        if (rawText.isBlank()) 0 else AutoClickerPresetTransfer.parseImport(rawText).size
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.clicker_preset_import_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (detectedCount > 0) {
                            stringResource(R.string.clicker_preset_import_detected, detectedCount)
                        } else {
                            stringResource(R.string.clicker_preset_import_dialog_hint)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (detectedCount > 0) {
                            ConnectedGreen
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    LiquidGlassTonalButton(
                        onClick = {
                            val clip = context.getSystemService<ClipboardManager>()
                                ?.primaryClip
                                ?.getItemAt(0)
                                ?.coerceToText(context)
                                ?.toString()
                                .orEmpty()
                            if (clip.isNotBlank()) {
                                rawText = clip
                            }
                        },
                        modifier = Modifier.testTag("clicker_preset_paste_clipboard_button"),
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

                FreeProxyTextField(
                    value = rawText,
                    onValueChange = { rawText = it },
                    placeholder = { Text(stringResource(R.string.clicker_preset_import_dialog_hint)) },
                    singleLine = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 220.dp)
                        .testTag("clicker_preset_import_text_input"),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onImport(rawText) },
                enabled = detectedCount > 0,
                modifier = Modifier.testTag("clicker_preset_import_confirm_button"),
            ) {
                Text(stringResource(R.string.clicker_preset_import))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
