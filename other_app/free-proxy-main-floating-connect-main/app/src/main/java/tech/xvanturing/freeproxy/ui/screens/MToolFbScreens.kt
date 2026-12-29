package tech.xvanturing.freeproxy.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.HowToReg
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.mtool.UidCheckResultItem
import tech.xvanturing.freeproxy.ui.MToolViewModel
import tech.xvanturing.freeproxy.ui.components.LiquidGlassButton
import tech.xvanturing.freeproxy.ui.components.LiquidGlassOutlinedButton
import tech.xvanturing.freeproxy.ui.components.ResponsiveContainer
import tech.xvanturing.freeproxy.ui.theme.ConnectedGreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CUserExtractorScreen(
    viewModel: MToolViewModel,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onOpenLiveWithExtracted: () -> Unit,
) {
    val context = LocalContext.current
    val inputText by viewModel.cUserInput.collectAsStateWithLifecycle()
    val extractedCount by viewModel.cUserExtractedCount.collectAsStateWithLifecycle()

    ResponsiveContainer {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(stringResource(R.string.mtool_cuser_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("cuser_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = contentPadding.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item(key = "cuser_card") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.cuser_input_label),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                )
                                if (extractedCount != null) {
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = if (extractedCount!! > 0) {
                                            ConnectedGreen.copy(alpha = 0.16f)
                                        } else {
                                            MaterialTheme.colorScheme.errorContainer
                                        },
                                    ) {
                                        Text(
                                            text = stringResource(R.string.cuser_extracted_toast, extractedCount!!),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (extractedCount!! > 0) {
                                                ConnectedGreen
                                            } else {
                                                MaterialTheme.colorScheme.onErrorContainer
                                            },
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = inputText,
                                onValueChange = viewModel::setCUserInput,
                                placeholder = {
                                    Text(
                                        text = stringResource(R.string.cuser_input_placeholder),
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                minLines = 7,
                                maxLines = 14,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("cuser_input_field"),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                LiquidGlassButton(
                                    onClick = {
                                        val count = viewModel.extractCUserUids()
                                        val msg = if (count > 0) {
                                            context.getString(R.string.cuser_extracted_toast, count)
                                        } else {
                                            context.getString(R.string.cuser_no_found_toast)
                                        }
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    tintColor = ConnectedGreen,
                                    contentColor = Color.White,
                                    modifier = Modifier
                                        .weight(1.4f)
                                        .height(48.dp)
                                        .testTag("cuser_extract_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoFixHigh,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.cuser_extract_button))
                                }

                                LiquidGlassOutlinedButton(
                                    onClick = viewModel::clearCUserInput,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(0.8f)
                                        .height(48.dp)
                                        .testTag("cuser_clear_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.cuser_clear))
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                LiquidGlassOutlinedButton(
                                    onClick = {
                                        val text = inputText.trim()
                                        if (text.isNotEmpty()) {
                                            context.getSystemService<ClipboardManager>()
                                                ?.setPrimaryClip(ClipData.newPlainText("C-USER UIDs", text))
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.cuser_copied_toast),
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                    },
                                    enabled = inputText.isNotBlank(),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("cuser_copy_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.cuser_copy_all))
                                }

                                LiquidGlassButton(
                                    onClick = {
                                        viewModel.sendCUserToLiveChecker()
                                        onOpenLiveWithExtracted()
                                    },
                                    enabled = inputText.isNotBlank(),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("cuser_send_live_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.HowToReg,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.cuser_send_to_live))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveUidCheckerScreen(
    viewModel: MToolViewModel,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val state by viewModel.liveState.collectAsStateWithLifecycle()

    fun copyItems(label: String, items: List<UidCheckResultItem>) {
        if (items.isEmpty()) return
        val text = items.joinToString("\n") { it.displayText(state.showFullLine) }
        context.getSystemService<ClipboardManager>()
            ?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(
            context,
            context.getString(R.string.live_copied_toast, items.size),
            Toast.LENGTH_SHORT,
        ).show()
    }

    fun exportItems(title: String, items: List<UidCheckResultItem>) {
        if (items.isEmpty()) return
        val text = items.joinToString("\n") { it.displayText(state.showFullLine) }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        runCatching {
            context.startActivity(Intent.createChooser(shareIntent, title))
        }
    }

    ResponsiveContainer {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(stringResource(R.string.mtool_live_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("live_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = contentPadding.calculateBottomPadding() + 28.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Header
                item(key = "live_header") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = ConnectedGreen.copy(alpha = 0.16f),
                            modifier = Modifier.size(48.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.HowToReg,
                                    contentDescription = null,
                                    tint = ConnectedGreen,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                        }
                        Column {
                            Text(
                                text = stringResource(R.string.live_header_title),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            )
                            Text(
                                text = stringResource(R.string.live_header_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Input Box + Progress + Check / Reset Buttons
                item(key = "live_input") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = stringResource(R.string.live_input_label),
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        )

                        OutlinedTextField(
                            value = state.inputText,
                            onValueChange = viewModel::setLiveInput,
                            placeholder = {
                                Text(text = stringResource(R.string.live_input_placeholder))
                            },
                            minLines = 6,
                            maxLines = 10,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("live_uid_input"),
                        )

                        if (state.statusMessage.isNotBlank()) {
                            Text(
                                text = state.statusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }

                        // Progress percentage & bar
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                Text(
                                    text = "${state.progressPercent}%",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = ConnectedGreen,
                                )
                            }
                            LinearProgressIndicator(
                                progress = { state.progressPercent / 100f },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(50)),
                                color = ConnectedGreen,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                strokeCap = StrokeCap.Round,
                            )
                        }

                        // Check + Reset buttons
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            LiquidGlassButton(
                                onClick = viewModel::startLiveCheck,
                                enabled = !state.isChecking,
                                shape = RoundedCornerShape(14.dp),
                                tintColor = ConnectedGreen,
                                contentColor = Color.White,
                                modifier = Modifier
                                    .weight(1.6f)
                                    .height(48.dp)
                                    .testTag("live_check_button"),
                            ) {
                                if (state.isChecking) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        color = Color.White,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.live_btn_checking))
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.live_btn_check))
                                }
                            }

                            LiquidGlassOutlinedButton(
                                onClick = viewModel::resetLiveChecker,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(0.9f)
                                    .height(48.dp)
                                    .testTag("live_reset_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.live_btn_reset))
                            }
                        }

                        // UID/Full & Separated/Compact segmented toggles
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SegmentedPairToggle(
                                leftLabel = stringResource(R.string.live_mode_uid),
                                rightLabel = stringResource(R.string.live_mode_full),
                                leftSelected = !state.showFullLine,
                                onSelectLeft = { viewModel.setLiveDisplayFull(false) },
                                onSelectRight = { viewModel.setLiveDisplayFull(true) },
                                leftIcon = Icons.Rounded.AutoFixHigh,
                                rightIcon = Icons.Rounded.Description,
                                modifier = Modifier.weight(1f),
                            )
                            SegmentedPairToggle(
                                leftLabel = stringResource(R.string.live_layout_separated),
                                rightLabel = stringResource(R.string.live_layout_compact),
                                leftSelected = !state.compactMode,
                                onSelectLeft = { viewModel.setLiveCompactMode(false) },
                                onSelectRight = { viewModel.setLiveCompactMode(true) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                // Results cards
                if (state.compactMode) {
                    item(key = "live_compact_results") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            LiveResultCard(
                                title = stringResource(R.string.live_account_title, state.liveResults.size),
                                items = state.liveResults,
                                showFullLine = state.showFullLine,
                                isLiveCard = true,
                                compact = true,
                                onCopy = { copyItems("Live Accounts", state.liveResults) },
                                onExport = { exportItems("Live Accounts", state.liveResults) },
                                modifier = Modifier.weight(1f),
                            )
                            LiveResultCard(
                                title = stringResource(R.string.live_dead_account_title, state.deadResults.size),
                                items = state.deadResults,
                                showFullLine = state.showFullLine,
                                isLiveCard = false,
                                compact = true,
                                onCopy = { copyItems("Dead Accounts", state.deadResults) },
                                onExport = { exportItems("Dead Accounts", state.deadResults) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                } else {
                    item(key = "live_accounts_card") {
                        LiveResultCard(
                            title = stringResource(R.string.live_account_title, state.liveResults.size),
                            items = state.liveResults,
                            showFullLine = state.showFullLine,
                            isLiveCard = true,
                            compact = false,
                            onCopy = { copyItems("Live Accounts", state.liveResults) },
                            onExport = { exportItems("Live Accounts", state.liveResults) },
                        )
                    }
                    item(key = "dead_accounts_card") {
                        LiveResultCard(
                            title = stringResource(R.string.live_dead_account_title, state.deadResults.size),
                            items = state.deadResults,
                            showFullLine = state.showFullLine,
                            isLiveCard = false,
                            compact = false,
                            onCopy = { copyItems("Dead Accounts", state.deadResults) },
                            onExport = { exportItems("Dead Accounts", state.deadResults) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SegmentedPairToggle(
    leftLabel: String,
    rightLabel: String,
    leftSelected: Boolean,
    onSelectLeft: () -> Unit,
    onSelectRight: () -> Unit,
    modifier: Modifier = Modifier,
    leftIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    rightIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = modifier.height(44.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Surface(
                onClick = onSelectLeft,
                shape = RoundedCornerShape(9.dp),
                color = if (leftSelected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (leftIcon != null) {
                        Icon(
                            imageVector = leftIcon,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = if (leftSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = leftLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (leftSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Surface(
                onClick = onSelectRight,
                shape = RoundedCornerShape(9.dp),
                color = if (!leftSelected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (rightIcon != null) {
                        Icon(
                            imageVector = rightIcon,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = if (!leftSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = rightLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (!leftSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveResultCard(
    title: String,
    items: List<UidCheckResultItem>,
    showFullLine: Boolean,
    isLiveCard: Boolean,
    compact: Boolean,
    onCopy: () -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = if (isLiveCard) ConnectedGreen else MaterialTheme.colorScheme.error
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = if (isLiveCard) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        onClick = onCopy,
                        enabled = items.isNotEmpty(),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.cuser_copy_all),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    if (!compact) {
                        Surface(
                            onClick = onExport,
                            enabled = items.isNotEmpty(),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier.height(36.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.live_export),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }

            if (items.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 90.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.live_no_results),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                SelectionContainer {
                    Text(
                        text = items.joinToString("\n") { it.displayText(showFullLine) },
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp),
                    )
                }
            }
        }
    }
}
