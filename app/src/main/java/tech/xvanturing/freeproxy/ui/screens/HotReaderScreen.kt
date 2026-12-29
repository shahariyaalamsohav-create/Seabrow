package tech.xvanturing.freeproxy.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.hotreader.HotReaderAutoCopyStatus
import tech.xvanturing.freeproxy.hotreader.HotReaderRuntimeStatus
import tech.xvanturing.freeproxy.hotreader.MailAccount
import tech.xvanturing.freeproxy.hotreader.MailApiMode
import tech.xvanturing.freeproxy.hotreader.MailApiProvider
import tech.xvanturing.freeproxy.hotreader.MailFilterType
import tech.xvanturing.freeproxy.hotreader.parseMailAccountLine
import tech.xvanturing.freeproxy.ui.HotReaderViewModel
import tech.xvanturing.freeproxy.ui.components.LiquidGlassButton
import tech.xvanturing.freeproxy.ui.components.LiquidGlassOutlinedButton
import tech.xvanturing.freeproxy.ui.components.LiquidGlassSwitch
import tech.xvanturing.freeproxy.ui.components.ResponsiveContainer
import tech.xvanturing.freeproxy.ui.theme.ConnectedGreen
import tech.xvanturing.freeproxy.ui.theme.DisconnectedGrey

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HotReaderScreen(
    viewModel: HotReaderViewModel,
    contentPadding: PaddingValues,
    onToggleFloatingBar: (start: Boolean) -> Unit,
    onTogglePolling: (start: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val runtime by viewModel.runtimeStatus.collectAsStateWithLifecycle()
    val autoCopyStatus by viewModel.autoCopyStatus.collectAsStateWithLifecycle()
    val refreshingIds by viewModel.refreshingIds.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Single Mail, 1 = Bulk Mode
    var singleInput by remember { mutableStateOf("") }
    var bulkInput by remember { mutableStateOf("") }
    var selectedApiProvider by remember { mutableStateOf(prefs.apiProvider) }
    var selectedApiMode by remember { mutableStateOf(prefs.apiMode) }
    var selectedFilterType by remember { mutableStateOf(prefs.filterType) }
    var filterMenuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(prefs.apiProvider, prefs.apiMode, prefs.filterType) {
        selectedApiProvider = prefs.apiProvider
        selectedApiMode = prefs.apiMode
        selectedFilterType = prefs.filterType
    }

    val pastedBulkCount by remember(bulkInput, selectedApiProvider, selectedApiMode, selectedFilterType) {
        derivedStateOf {
            bulkInput.lineSequence().count { line ->
                parseMailAccountLine(line, selectedApiMode, selectedFilterType, selectedApiProvider) != null
            }
        }
    }

    fun copyAndToast(label: String, text: String, toastMessage: String) {
        context.getSystemService<ClipboardManager>()
            ?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
    }

    ResponsiveContainer {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.hot_reader_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    LiquidGlassButton(
                        onClick = { onToggleFloatingBar(!runtime.isFloatingVisible) },
                        tintColor = if (runtime.isFloatingVisible) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        contentColor = if (runtime.isFloatingVisible) {
                            MaterialTheme.colorScheme.onError
                        } else {
                            MaterialTheme.colorScheme.onPrimary
                        },
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .testTag("hot_reader_floating_button"),
                    ) {
                        Text(
                            text = stringResource(
                                if (runtime.isFloatingVisible) {
                                    R.string.hot_reader_stop_floating
                                } else {
                                    R.string.hot_reader_start_floating
                                },
                            ),
                            style = MaterialTheme.typography.labelLarge,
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
                // 1) Mail Box Input Card (Single Mail + Bulk Mode)
                item(key = "mail_box_card") {
                    MailBoxCard(
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it },
                        singleInput = singleInput,
                        onSingleInputChange = { singleInput = it },
                        bulkInput = bulkInput,
                        onBulkInputChange = { bulkInput = it },
                        pastedBulkCount = pastedBulkCount,
                        selectedApiProvider = selectedApiProvider,
                        onSelectApiProvider = { provider ->
                            selectedApiProvider = provider
                            viewModel.setPreferences(provider, selectedApiMode, selectedFilterType)
                        },
                        selectedApiMode = selectedApiMode,
                        onSelectApiMode = { mode ->
                            selectedApiMode = mode
                            viewModel.setPreferences(selectedApiProvider, mode, selectedFilterType)
                        },
                        selectedFilterType = selectedFilterType,
                        filterMenuExpanded = filterMenuExpanded,
                        onFilterMenuExpandedChange = { filterMenuExpanded = it },
                        onSelectFilterType = { filter ->
                            selectedFilterType = filter
                            filterMenuExpanded = false
                            viewModel.setPreferences(selectedApiProvider, selectedApiMode, filter)
                        },
                        onSaveSingle = {
                            viewModel.saveSingleAccount(
                                rawLine = singleInput,
                                apiProvider = selectedApiProvider,
                                apiMode = selectedApiMode,
                                filterType = selectedFilterType,
                            ) { saved ->
                                if (saved > 0) {
                                    singleInput = ""
                                    onTogglePolling(true)
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.hot_reader_saved_toast, saved),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                } else {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.hot_reader_invalid_format),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                        onSaveAll = {
                            viewModel.saveBulkAccounts(
                                rawText = bulkInput,
                                apiProvider = selectedApiProvider,
                                apiMode = selectedApiMode,
                                filterType = selectedFilterType,
                            ) { saved ->
                                if (saved > 0) {
                                    bulkInput = ""
                                    onTogglePolling(true)
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.hot_reader_saved_toast, saved),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                } else {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.hot_reader_invalid_format),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                        onDeleteAll = {
                            bulkInput = ""
                            singleInput = ""
                            viewModel.deleteAllAccounts()
                            onTogglePolling(false)
                        },
                    )
                }

                // 2) Auto-read 3s Control Card
                item(key = "auto_read_status_card") {
                    AutoReadControlCard(
                        runtime = runtime,
                        savedCount = accounts.size,
                        onTogglePolling = {
                            if (runtime.isPolling) {
                                onTogglePolling(false)
                            } else if (accounts.isEmpty()) {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.hot_reader_empty_list_toast),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                onTogglePolling(true)
                            }
                        },
                        onDeleteAll = {
                            viewModel.deleteAllAccounts()
                            onTogglePolling(false)
                        },
                    )
                }

                // 2.5) Firebase Signal Auto-Copy Card (ONLY copies Firebase-signaled mail)
                item(key = "auto_copy_options_card") {
                    AutoCopyOptionsCard(
                        autoCopyFirebaseSignal = prefs.autoCopyFirebaseSignal,
                        status = autoCopyStatus,
                        onToggleAutoCopyFirebase = { enabled ->
                            viewModel.setAutoCopyFirebaseSignal(enabled)
                        },
                    )
                }

                // 3) Saved Mail Accounts List
                if (accounts.isEmpty()) {
                    item(key = "empty_accounts") {
                        EmptyHotReaderCard()
                    }
                } else {
                    items(items = accounts, key = { it.id }) { account ->
                        MailAccountCard(
                            account = account,
                            isRefreshing = account.id in refreshingIds,
                            onCopyEmail = {
                                copyAndToast(
                                    label = "Hot-Reader Email",
                                    text = account.email,
                                    toastMessage = context.getString(R.string.hot_reader_copied_email),
                                )
                            },
                            onCopyCode = { code ->
                                copyAndToast(
                                    label = "Hot-Reader OTP",
                                    text = code,
                                    toastMessage = context.getString(R.string.hot_reader_copied_code, code),
                                )
                            },
                            onRefresh = { viewModel.refreshAccount(account) },
                            onDelete = { viewModel.deleteAccount(account.id) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MailBoxCard(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    singleInput: String,
    onSingleInputChange: (String) -> Unit,
    bulkInput: String,
    onBulkInputChange: (String) -> Unit,
    pastedBulkCount: Int,
    selectedApiProvider: MailApiProvider,
    onSelectApiProvider: (MailApiProvider) -> Unit,
    selectedApiMode: MailApiMode,
    onSelectApiMode: (MailApiMode) -> Unit,
    selectedFilterType: MailFilterType,
    filterMenuExpanded: Boolean,
    onFilterMenuExpandedChange: (Boolean) -> Unit,
    onSelectFilterType: (MailFilterType) -> Unit,
    onSaveSingle: () -> Unit,
    onSaveAll: () -> Unit,
    onDeleteAll: () -> Unit,
) {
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
            Text(
                text = stringResource(R.string.hot_reader_mail_box),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
            )

            // Single Mail / Bulk Mode Tabs
            PrimaryTabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.primary,
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { onSelectTab(0) },
                    text = { Text(stringResource(R.string.hot_reader_tab_single)) },
                    modifier = Modifier.testTag("hot_reader_tab_single"),
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { onSelectTab(1) },
                    text = { Text(stringResource(R.string.hot_reader_tab_bulk)) },
                    modifier = Modifier.testTag("hot_reader_tab_bulk"),
                )
            }

            if (selectedTab == 0) {
                OutlinedTextField(
                    value = singleInput,
                    onValueChange = onSingleInputChange,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.hot_reader_single_placeholder),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    minLines = 2,
                    maxLines = 4,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("hot_reader_single_input"),
                )
            } else {
                Text(
                    text = stringResource(R.string.hot_reader_bulk_pasted_count, pastedBulkCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = bulkInput,
                    onValueChange = onBulkInputChange,
                    placeholder = {
                        Text(stringResource(R.string.hot_reader_bulk_placeholder))
                    },
                    minLines = 4,
                    maxLines = 7,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("hot_reader_bulk_input"),
                )
            }

            // API Provider Selector: Auto | Smail1s | DongVanFB
            Text(
                text = stringResource(R.string.hot_reader_api_provider_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MailApiProvider.entries.forEach { provider ->
                    val selected = provider == selectedApiProvider
                    Surface(
                        onClick = { onSelectApiProvider(provider) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("hot_reader_provider_${provider.wireName}"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = provider.label,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Connection Mode Selector: Auto | OAuth2 | Graph
            Text(
                text = stringResource(R.string.hot_reader_api_mode_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MailApiMode.entries.forEach { mode ->
                    val selected = mode == selectedApiMode
                    Surface(
                        onClick = { onSelectApiMode(mode) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("hot_reader_mode_${mode.wireName}"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
            }

            // Mail Filter Type Dropdown
            Box(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    onClick = { onFilterMenuExpandedChange(true) },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("hot_reader_filter_dropdown"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.hot_reader_filter_label,
                                selectedFilterType.displayName,
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                DropdownMenu(
                    expanded = filterMenuExpanded,
                    onDismissRequest = { onFilterMenuExpandedChange(false) },
                ) {
                    MailFilterType.entries.forEach { filter ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = filter.apiValue,
                                    fontWeight = if (filter == selectedFilterType) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                    color = if (filter == selectedFilterType) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                            },
                            onClick = { onSelectFilterType(filter) },
                            modifier = Modifier.testTag("hot_reader_filter_${filter.apiValue}"),
                        )
                    }
                }
            }

            // Save / Save All + Delete All Buttons
            if (selectedTab == 0) {
                LiquidGlassButton(
                    onClick = onSaveSingle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("hot_reader_save_single_button"),
                ) {
                    Text(stringResource(R.string.hot_reader_save))
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LiquidGlassButton(
                        onClick = onSaveAll,
                        modifier = Modifier
                            .weight(1.25f)
                            .height(48.dp)
                            .testTag("hot_reader_save_all_button"),
                    ) {
                        Text(stringResource(R.string.hot_reader_save_all))
                    }
                    LiquidGlassOutlinedButton(
                        onClick = onDeleteAll,
                        tintColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .weight(0.95f)
                            .height(48.dp)
                            .testTag("hot_reader_bulk_delete_all_button"),
                    ) {
                        Text(stringResource(R.string.hot_reader_delete_all))
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoReadControlCard(
    runtime: HotReaderRuntimeStatus,
    savedCount: Int,
    onTogglePolling: () -> Unit,
    onDeleteAll: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (runtime.isPolling) ConnectedGreen else DisconnectedGrey,
                        modifier = Modifier.size(8.dp),
                    ) {}
                    Text(
                        text = stringResource(
                            if (runtime.isPolling) {
                                R.string.hot_reader_auto_read_on
                            } else {
                                R.string.hot_reader_auto_read_paused
                            },
                        ),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                val subtitle = if (runtime.isPolling && runtime.remainingPollSeconds > 0L) {
                    stringResource(
                        R.string.hot_reader_saved_and_remaining,
                        savedCount,
                        formatRemainingHours(runtime.remainingPollSeconds),
                    )
                } else {
                    stringResource(R.string.hot_reader_saved_count, savedCount)
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LiquidGlassOutlinedButton(
                    onClick = onTogglePolling,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("hot_reader_pause_resume_button"),
                ) {
                    Text(
                        text = stringResource(
                            if (runtime.isPolling) {
                                R.string.hot_reader_pause
                            } else {
                                R.string.hot_reader_resume
                            },
                        ),
                    )
                }
                TextButton(
                    onClick = onDeleteAll,
                    enabled = savedCount > 0,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier.testTag("hot_reader_control_delete_all_button"),
                ) {
                    Text(stringResource(R.string.hot_reader_delete_all))
                }
            }
        }
    }
}

@Composable
private fun AutoCopyOptionsCard(
    autoCopyFirebaseSignal: Boolean,
    status: HotReaderAutoCopyStatus,
    onToggleAutoCopyFirebase: (Boolean) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hot_reader_auto_copy_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (autoCopyFirebaseSignal) {
                ConnectedGreen.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.hot_reader_auto_copy_section_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (autoCopyFirebaseSignal && status.isFirebaseListening) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = ConnectedGreen.copy(alpha = 0.16f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = ConnectedGreen,
                                modifier = Modifier.size(6.dp),
                            ) {}
                            Text(
                                text = stringResource(R.string.hot_reader_auto_copy_listening),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = ConnectedGreen,
                            )
                        }
                    }
                }
            }

            // Firebase Signal Auto-Copy ONLY (no other mail auto-copies)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable { onToggleAutoCopyFirebase(!autoCopyFirebaseSignal) }
                    .testTag("hot_reader_auto_copy_firebase_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (autoCopyFirebaseSignal) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = if (autoCopyFirebaseSignal) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.hot_reader_auto_copy_firebase_title),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.hot_reader_auto_copy_firebase_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LiquidGlassSwitch(
                    checked = autoCopyFirebaseSignal,
                    onCheckedChange = onToggleAutoCopyFirebase,
                    modifier = Modifier.testTag("hot_reader_auto_copy_firebase_switch"),
                )
            }

            val showStatusBanner = autoCopyFirebaseSignal && (
                status.lastAutoCopiedCode.isNotBlank() ||
                    status.activeFirebaseSignalEmail.isNotBlank()
                )
            AnimatedVisibility(visible = showStatusBanner) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (status.activeFirebaseSignalEmail.isNotBlank()) {
                            Text(
                                text = stringResource(
                                    R.string.hot_reader_auto_copy_firebase_email,
                                    status.activeFirebaseSignalEmail,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (status.lastAutoCopiedCode.isNotBlank()) {
                            Text(
                                text = stringResource(
                                    R.string.hot_reader_auto_copy_last_copied,
                                    status.lastAutoCopiedCode,
                                ),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = ConnectedGreen,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MailAccountCard(
    account: MailAccount,
    isRefreshing: Boolean,
    onCopyEmail: () -> Unit,
    onCopyCode: (String) -> Unit,
    onRefresh: () -> Unit,
    onDelete: () -> Unit,
) {
    val hasCode = account.lastCode.isNotBlank()
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hot_reader_account_card_${account.id}"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (hasCode) {
                ConnectedGreen.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onCopyEmail),
                    ) {
                        Text(
                            text = account.email,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        IconButton(
                            onClick = onCopyEmail,
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("hot_reader_copy_email_${account.id}"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.hot_reader_copy_email),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    val meta = buildString {
                        append(account.apiProvider.label)
                        append(" · ")
                        append(if (account.isPasswordOnly) "roundcube" else account.apiMode.wireName)
                        append(" · ")
                        append(account.filterType.apiValue)
                        if (account.lastDate.isNotBlank()) {
                            append(" · ")
                            append(account.lastDate)
                        }
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // OTP Code Badge (tapping copies code)
                if (hasCode) {
                    Surface(
                        onClick = { onCopyCode(account.lastCode) },
                        shape = RoundedCornerShape(50),
                        color = ConnectedGreen,
                        contentColor = Color.White,
                        modifier = Modifier.testTag("hot_reader_code_badge_${account.id}"),
                    ) {
                        Text(
                            text = account.lastCode,
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum",
                            ),
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        )
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ) {
                        Text(
                            text = stringResource(R.string.hot_reader_waiting_short),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

            val bodyText = when {
                account.lastContent.isNotBlank() -> account.lastContent
                account.lastError.isNotBlank() -> account.lastError
                else -> stringResource(R.string.hot_reader_waiting_mail)
            }
            Text(
                text = bodyText,
                style = MaterialTheme.typography.bodyMedium,
                color = if (account.lastContent.isNotBlank()) {
                    MaterialTheme.colorScheme.onSurface
                } else if (account.lastError.isNotBlank()) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(
                    onClick = onRefresh,
                    enabled = !isRefreshing,
                    modifier = Modifier.testTag("hot_reader_refresh_${account.id}"),
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(15.dp),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.hot_reader_refresh))
                }

                TextButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier.testTag("hot_reader_delete_${account.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.delete))
                }
            }
        }
    }
}

@Composable
private fun EmptyHotReaderCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.MarkEmailRead,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(34.dp),
            )
            Text(
                text = stringResource(R.string.hot_reader_empty_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.hot_reader_empty_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun formatRemainingHours(totalSeconds: Long): String {
    val clamped = totalSeconds.coerceAtLeast(0L)
    val hours = clamped / 3600L
    val minutes = (clamped % 3600L) / 60L
    val seconds = clamped % 60L
    return when {
        hours > 0L -> "${hours}h ${minutes}m"
        minutes > 0L -> "${minutes}m ${seconds}s"
        else -> "${seconds}s"
    }
}
