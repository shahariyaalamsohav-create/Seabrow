package tech.xvanturing.freeproxy.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.HourglassBottom
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.ui.MainViewModel
import tech.xvanturing.freeproxy.ui.components.FreeProxyTextField
import tech.xvanturing.freeproxy.ui.components.LiquidGlassButton
import tech.xvanturing.freeproxy.ui.components.LiquidGlassIconButton
import tech.xvanturing.freeproxy.ui.components.ResponsiveContainer
import tech.xvanturing.freeproxy.ui.components.SectionTitle
import tech.xvanturing.freeproxy.ui.components.SwitchRow
import tech.xvanturing.freeproxy.ui.theme.ConnectedGreen
import tech.xvanturing.freeproxy.ui.theme.ConnectingAmber
import tech.xvanturing.freeproxy.ui.theme.DisconnectedGrey
import tech.xvanturing.freeproxy.vpn.TimerPhase

private data class TimerPreset(
    val initialDelay: Int,
    val connectSec: Int,
    val disconnectSec: Int,
)

private val PRESETS = listOf(
    TimerPreset(initialDelay = 5, connectSec = 15, disconnectSec = 5),
    TimerPreset(initialDelay = 5, connectSec = 30, disconnectSec = 10),
    TimerPreset(initialDelay = 0, connectSec = 60, disconnectSec = 15),
    TimerPreset(initialDelay = 0, connectSec = 300, disconnectSec = 60),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimerScreen(
    viewModel: MainViewModel,
    contentPadding: PaddingValues,
    onToggleTimer: (start: Boolean) -> Unit,
    onToggleClickerOverlay: (show: Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onNavigateToProfiles: () -> Unit,
    onBack: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val timerState by viewModel.timerState.collectAsStateWithLifecycle()
    val activeProfile by viewModel.activeProfile.collectAsStateWithLifecycle()
    val isAccessibilityConnected by viewModel.isAccessibilityConnected.collectAsStateWithLifecycle()
    val isClickerOverlayShowing by viewModel.isClickerOverlayShowing.collectAsStateWithLifecycle()
    val clickTargets by viewModel.clickTargets.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clickerProfiles by viewModel.clickerProfiles.collectAsStateWithLifecycle()
    val activeClickerProfile by viewModel.activeClickerProfile.collectAsStateWithLifecycle()
    val clickerPresets by viewModel.clickerPresets.collectAsStateWithLifecycle()

    var initialDelayText by remember { mutableStateOf(settings.timerInitialDelaySeconds.toString()) }
    var connectText by remember { mutableStateOf(settings.timerConnectDurationSeconds.toString()) }
    var disconnectText by remember { mutableStateOf(settings.timerDisconnectDurationSeconds.toString()) }
    var loopEnabled by remember { mutableStateOf(settings.timerLoopEnabled) }

    var clickerEnabled by remember { mutableStateOf(settings.autoClickerEnabled) }
    var clickLeadText by remember { mutableStateOf(settings.clickLeadBeforeConnectSeconds.toString()) }
    var clickDurationText by remember { mutableStateOf(settings.clickDurationSeconds.toString()) }
    var nextLoopShift by remember { mutableStateOf(settings.nextLoopClickShiftSeconds) }

    // Sync local fields when persisted settings finish loading from DataStore or update from floating bar.
    LaunchedEffect(
        settings.timerInitialDelaySeconds,
        settings.timerConnectDurationSeconds,
        settings.timerDisconnectDurationSeconds,
        settings.timerLoopEnabled,
        settings.autoClickerEnabled,
        settings.clickLeadBeforeConnectSeconds,
        settings.clickDurationSeconds,
        settings.nextLoopClickShiftSeconds,
    ) {
        if (initialDelayText.toIntOrNull() != settings.timerInitialDelaySeconds) {
            initialDelayText = settings.timerInitialDelaySeconds.toString()
        }
        if (connectText.toIntOrNull() != settings.timerConnectDurationSeconds) {
            connectText = settings.timerConnectDurationSeconds.toString()
        }
        if (disconnectText.toIntOrNull() != settings.timerDisconnectDurationSeconds) {
            disconnectText = settings.timerDisconnectDurationSeconds.toString()
        }
        loopEnabled = settings.timerLoopEnabled
        clickerEnabled = settings.autoClickerEnabled
        if (clickLeadText.toIntOrNull() != settings.clickLeadBeforeConnectSeconds) {
            clickLeadText = settings.clickLeadBeforeConnectSeconds.toString()
        }
        if (clickDurationText.toIntOrNull() != settings.clickDurationSeconds) {
            clickDurationText = settings.clickDurationSeconds.toString()
        }
        nextLoopShift = settings.nextLoopClickShiftSeconds
    }

    val initialDelaySec = (initialDelayText.toIntOrNull() ?: 0).coerceIn(0, MainViewModel.MAX_TIMER_SECONDS)
    val connectSec = (connectText.toIntOrNull() ?: 1).coerceIn(1, MainViewModel.MAX_TIMER_SECONDS)
    val disconnectSec = (disconnectText.toIntOrNull() ?: 1).coerceIn(1, MainViewModel.MAX_TIMER_SECONDS)

    val clickLeadSec = (clickLeadText.toIntOrNull() ?: 0).coerceIn(0, MainViewModel.MAX_TIMER_SECONDS)
    val clickDurationSec = (clickDurationText.toIntOrNull() ?: 1).coerceIn(1, MainViewModel.MAX_TIMER_SECONDS)

    fun persist(
        initial: Int = initialDelaySec,
        connect: Int = connectSec,
        disconnect: Int = disconnectSec,
        loop: Boolean = loopEnabled,
        onCommitted: () -> Unit = {},
    ) {
        viewModel.setTimerConfig(
            initialDelaySeconds = initial,
            connectDurationSeconds = connect,
            disconnectDurationSeconds = disconnect,
            loopEnabled = loop,
            onCommitted = onCommitted,
        )
    }

    fun persistClicker(
        enabled: Boolean = clickerEnabled,
        lead: Int = clickLeadSec,
        duration: Int = clickDurationSec,
        shift: Int = nextLoopShift,
        onCommitted: () -> Unit = {},
    ) {
        viewModel.setAutoClickerConfig(
            enabled = enabled,
            leadBeforeConnectSeconds = lead,
            durationSeconds = duration,
            nextLoopShiftSeconds = shift,
            onCommitted = onCommitted,
        )
    }

    val phaseColor by animateColorAsState(
        targetValue = when (timerState.phase) {
            TimerPhase.CONNECTED_COUNTDOWN -> ConnectedGreen
            TimerPhase.WAITING_INITIAL -> ConnectingAmber
            TimerPhase.DISCONNECTED_COUNTDOWN -> MaterialTheme.colorScheme.tertiary
            TimerPhase.IDLE -> DisconnectedGrey
        },
        label = "timerPhaseColor",
    )

    val animatedProgress by animateFloatAsState(
        targetValue = timerState.progress,
        label = "timerProgress",
    )

    val phaseLabel = when (timerState.phase) {
        TimerPhase.WAITING_INITIAL -> stringResource(
            R.string.timer_phase_waiting_initial,
            timerState.remainingSeconds,
        )

        TimerPhase.CONNECTED_COUNTDOWN -> stringResource(
            R.string.timer_phase_connected,
            timerState.remainingSeconds,
        )

        TimerPhase.DISCONNECTED_COUNTDOWN -> stringResource(
            R.string.timer_phase_disconnected,
            timerState.remainingSeconds,
        )

        TimerPhase.IDLE -> stringResource(R.string.timer_status_idle)
    }

    val phaseIcon = when (timerState.phase) {
        TimerPhase.WAITING_INITIAL -> Icons.Rounded.HourglassBottom
        TimerPhase.CONNECTED_COUNTDOWN -> Icons.Rounded.VerifiedUser
        TimerPhase.DISCONNECTED_COUNTDOWN -> Icons.Rounded.Autorenew
        TimerPhase.IDLE -> Icons.Rounded.Timer
    }

    val flowPreview = when {
        loopEnabled && initialDelaySec > 0 -> stringResource(
            R.string.timer_flow_preview,
            initialDelaySec,
            connectSec,
            disconnectSec,
        )

        loopEnabled -> stringResource(
            R.string.timer_flow_preview_instant,
            connectSec,
            disconnectSec,
        )

        initialDelaySec > 0 -> stringResource(
            R.string.timer_flow_preview_once,
            initialDelaySec,
            connectSec,
        )

        else -> stringResource(
            R.string.timer_flow_preview_instant_once,
            connectSec,
        )
    }

    ResponsiveContainer {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(stringResource(R.string.timer_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("timer_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cancel),
                        )
                    }
                },
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = contentPadding.calculateBottomPadding() + 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Live countdown hero card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = phaseColor.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, phaseColor.copy(alpha = 0.45f)),
                                modifier = Modifier.size(40.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = phaseIcon,
                                        contentDescription = null,
                                        tint = phaseColor,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                            if (timerState.isRunning) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = phaseColor.copy(alpha = 0.14f),
                                ) {
                                    Text(
                                        text = stringResource(
                                            R.string.timer_cycle_badge,
                                            timerState.completedCycles + 1,
                                        ),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = phaseColor,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                    )
                                }
                            }
                            if (timerState.isClicking) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Text(
                                        text = stringResource(
                                            R.string.clicker_active_badge,
                                            timerState.clickRemainingSeconds,
                                        ),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        Text(
                            text = if (timerState.isRunning) {
                                formatCountdown(timerState.remainingSeconds)
                            } else {
                                "--:--"
                            },
                            style = MaterialTheme.typography.displayMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum",
                            ),
                            color = if (timerState.isRunning) phaseColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Spacer(Modifier.height(6.dp))

                        Text(
                            text = phaseLabel,
                            style = MaterialTheme.typography.titleMedium,
                            color = if (timerState.isRunning) phaseColor else MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )

                        if (!timerState.isRunning) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.timer_status_idle_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }

                        if (timerState.isRunning) {
                            Spacer(Modifier.height(16.dp))
                            LinearProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(50)),
                                color = phaseColor,
                                trackColor = phaseColor.copy(alpha = 0.18f),
                                strokeCap = StrokeCap.Round,
                            )
                        }

                        Spacer(Modifier.height(18.dp))

                        LiquidGlassButton(
                            onClick = {
                                if (timerState.isRunning) {
                                    onToggleTimer(false)
                                } else if (activeProfile == null) {
                                    onNavigateToProfiles()
                                } else {
                                    initialDelayText = initialDelaySec.toString()
                                    connectText = connectSec.toString()
                                    disconnectText = disconnectSec.toString()
                                    clickLeadText = clickLeadSec.toString()
                                    clickDurationText = clickDurationSec.toString()
                                    persist(
                                        initial = initialDelaySec,
                                        connect = connectSec,
                                        disconnect = disconnectSec,
                                        loop = loopEnabled,
                                        onCommitted = {
                                            persistClicker(
                                                enabled = clickerEnabled,
                                                lead = clickLeadSec,
                                                duration = clickDurationSec,
                                                shift = nextLoopShift,
                                                onCommitted = { onToggleTimer(true) },
                                            )
                                        },
                                    )
                                }
                            },
                            tintColor = if (timerState.isRunning) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            contentColor = if (timerState.isRunning) {
                                MaterialTheme.colorScheme.onError
                            } else {
                                MaterialTheme.colorScheme.onPrimary
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("timer_toggle_button"),
                        ) {
                            Icon(
                                imageVector = if (timerState.isRunning) {
                                    Icons.Rounded.Stop
                                } else {
                                    Icons.Rounded.PlayArrow
                                },
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = when {
                                    timerState.isRunning -> stringResource(R.string.timer_action_stop)
                                    activeProfile == null -> stringResource(R.string.home_select_profile)
                                    else -> stringResource(R.string.timer_action_start)
                                },
                            )
                        }
                    }
                }

                // Visual flow preview banner
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Autorenew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = flowPreview,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }

                // Quick presets
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionTitle(text = stringResource(R.string.timer_presets))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PRESETS.forEach { preset ->
                            val selected = initialDelaySec == preset.initialDelay &&
                                connectSec == preset.connectSec &&
                                disconnectSec == preset.disconnectSec &&
                                loopEnabled
                            FilterChip(
                                selected = selected,
                                enabled = !timerState.isRunning,
                                onClick = {
                                    initialDelayText = preset.initialDelay.toString()
                                    connectText = preset.connectSec.toString()
                                    disconnectText = preset.disconnectSec.toString()
                                    loopEnabled = true
                                    persist(
                                        initial = preset.initialDelay,
                                        connect = preset.connectSec,
                                        disconnect = preset.disconnectSec,
                                        loop = true,
                                    )
                                },
                                label = {
                                    Text(
                                        stringResource(
                                            R.string.timer_preset_label,
                                            preset.connectSec,
                                            preset.disconnectSec,
                                        ),
                                    )
                                },
                            )
                        }
                    }
                }

                // Interval inputs card
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                    ) {
                        SectionTitle(
                            text = stringResource(R.string.timer_schedule_section),
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        if (timerState.isRunning) {
                            Text(
                                text = stringResource(R.string.timer_running_edit_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                        }

                        TimerSecondsEditor(
                            title = stringResource(R.string.timer_initial_delay),
                            hint = stringResource(R.string.timer_initial_delay_hint),
                            valueText = initialDelayText,
                            minValue = 0,
                            step = 5,
                            enabled = !timerState.isRunning,
                            testTag = "timer_initial_delay_input",
                            onValueTextChange = { raw ->
                                val filtered = raw.filter(Char::isDigit).take(5)
                                initialDelayText = filtered
                                filtered.toIntOrNull()?.let { parsed ->
                                    persist(initial = parsed.coerceIn(0, MainViewModel.MAX_TIMER_SECONDS))
                                }
                            },
                            onStep = { delta ->
                                val next = (initialDelaySec + delta).coerceIn(0, MainViewModel.MAX_TIMER_SECONDS)
                                initialDelayText = next.toString()
                                persist(initial = next)
                            },
                        )

                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

                        TimerSecondsEditor(
                            title = stringResource(R.string.timer_connect_duration),
                            hint = stringResource(R.string.timer_connect_duration_hint),
                            valueText = connectText,
                            minValue = 1,
                            step = 5,
                            enabled = !timerState.isRunning,
                            testTag = "timer_connect_duration_input",
                            onValueTextChange = { raw ->
                                val filtered = raw.filter(Char::isDigit).take(5)
                                connectText = filtered
                                filtered.toIntOrNull()?.let { parsed ->
                                    if (parsed >= 1) {
                                        persist(connect = parsed.coerceIn(1, MainViewModel.MAX_TIMER_SECONDS))
                                    }
                                }
                            },
                            onStep = { delta ->
                                val next = (connectSec + delta).coerceIn(1, MainViewModel.MAX_TIMER_SECONDS)
                                connectText = next.toString()
                                persist(connect = next)
                            },
                        )

                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

                        TimerSecondsEditor(
                            title = stringResource(R.string.timer_disconnect_duration),
                            hint = stringResource(R.string.timer_disconnect_duration_hint),
                            valueText = disconnectText,
                            minValue = 1,
                            step = 5,
                            enabled = !timerState.isRunning && loopEnabled,
                            testTag = "timer_disconnect_duration_input",
                            onValueTextChange = { raw ->
                                val filtered = raw.filter(Char::isDigit).take(5)
                                disconnectText = filtered
                                filtered.toIntOrNull()?.let { parsed ->
                                    if (parsed >= 1) {
                                        persist(disconnect = parsed.coerceIn(1, MainViewModel.MAX_TIMER_SECONDS))
                                    }
                                }
                            },
                            onStep = { delta ->
                                val next = (disconnectSec + delta).coerceIn(1, MainViewModel.MAX_TIMER_SECONDS)
                                disconnectText = next.toString()
                                persist(disconnect = next)
                            },
                        )

                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

                        SwitchRow(
                            title = stringResource(R.string.timer_repeat_loop),
                            subtitle = stringResource(R.string.timer_repeat_loop_desc),
                            checked = loopEnabled,
                            enabled = !timerState.isRunning,
                            onCheckedChange = { checked ->
                                loopEnabled = checked
                                persist(loop = checked)
                            },
                            modifier = Modifier.testTag("timer_loop_switch"),
                        )
                    }
                }

                // Synced Auto Clicker configuration section
                AutoClickerSection(
                    enabled = clickerEnabled,
                    isTimerRunning = timerState.isRunning,
                    isOverlayShowing = isClickerOverlayShowing,
                    isAccessibilityConnected = isAccessibilityConnected,
                    targetCount = clickTargets.size,
                    clickerProfiles = clickerProfiles,
                    activeClickerProfile = activeClickerProfile,
                    clickerPresets = clickerPresets,
                    leadBeforeConnectText = clickLeadText,
                    durationText = clickDurationText,
                    nextLoopShiftSeconds = nextLoopShift,
                    autoLoopEnabled = settings.clickAutoLoopEnabled,
                    onSelectClickerProfile = { id -> viewModel.selectClickerProfile(id) },
                    onCreateClickerProfile = { viewModel.createClickerProfile() },
                    onDeleteClickerProfile = { id -> viewModel.deleteClickerProfile(id) },
                    onSaveClickerPreset = { name ->
                        viewModel.saveClickerPreset(name) { saved ->
                            Toast.makeText(
                                context,
                                context.getString(R.string.clicker_preset_saved_toast, saved.name),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    onLoadClickerPreset = { preset ->
                        viewModel.applyClickerPreset(preset) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.clicker_preset_loaded_toast, preset.name),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    onOverwriteClickerPreset = { preset ->
                        viewModel.overwriteClickerPreset(preset.id) { updated ->
                            Toast.makeText(
                                context,
                                context.getString(R.string.clicker_preset_updated_toast, updated.name),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    onRenameClickerPreset = { preset, newName ->
                        viewModel.renameClickerPreset(preset.id, newName)
                    },
                    onDeleteClickerPreset = { preset ->
                        viewModel.deleteClickerPreset(preset.id)
                        Toast.makeText(
                            context,
                            context.getString(R.string.clicker_preset_deleted_toast),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                    onExportAllPresetsJson = viewModel::exportClickerPresetsJson,
                    onExportSinglePresetJson = viewModel::exportSingleClickerPresetJson,
                    onImportPresetsJson = viewModel::importClickerPresetsFromText,
                    onToggleSync = { checked ->
                        clickerEnabled = checked
                        persistClicker(enabled = checked)
                    },
                    onToggleAutoLoop = { checked ->
                        viewModel.setClickAutoLoopEnabled(checked)
                    },
                    onToggleOverlay = onToggleClickerOverlay,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                    onLeadTextChange = { raw ->
                        val filtered = raw.filter(Char::isDigit).take(5)
                        clickLeadText = filtered
                        filtered.toIntOrNull()?.let { parsed ->
                            persistClicker(lead = parsed.coerceIn(0, MainViewModel.MAX_TIMER_SECONDS))
                        }
                    },
                    onLeadStep = { delta ->
                        val next = (clickLeadSec + delta).coerceIn(0, MainViewModel.MAX_TIMER_SECONDS)
                        clickLeadText = next.toString()
                        persistClicker(lead = next)
                    },
                    onDurationTextChange = { raw ->
                        val filtered = raw.filter(Char::isDigit).take(5)
                        clickDurationText = filtered
                        filtered.toIntOrNull()?.let { parsed ->
                            if (parsed >= 1) {
                                persistClicker(duration = parsed.coerceIn(1, MainViewModel.MAX_TIMER_SECONDS))
                            }
                        }
                    },
                    onDurationStep = { delta ->
                        val next = (clickDurationSec + delta).coerceIn(1, MainViewModel.MAX_TIMER_SECONDS)
                        clickDurationText = next.toString()
                        persistClicker(duration = next)
                    },
                    onShiftStep = { delta ->
                        val next = (nextLoopShift + delta).coerceIn(
                            -tech.xvanturing.freeproxy.vpn.AutoClickerOverlayService.MAX_SHIFT_SECONDS,
                            tech.xvanturing.freeproxy.vpn.AutoClickerOverlayService.MAX_SHIFT_SECONDS,
                        )
                        nextLoopShift = next
                        persistClicker(shift = next)
                    },
                    onShiftReset = {
                        nextLoopShift = 0
                        persistClicker(shift = 0)
                    },
                )
            }
        }
    }
}

@Composable
private fun TimerSecondsEditor(
    title: String,
    hint: String,
    valueText: String,
    minValue: Int,
    step: Int,
    enabled: Boolean,
    testTag: String,
    onValueTextChange: (String) -> Unit,
    onStep: (Int) -> Unit,
) {
    val current = valueText.toIntOrNull() ?: minValue
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
            },
        )
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LiquidGlassIconButton(
                onClick = { onStep(-step) },
                enabled = enabled && current > minValue,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Remove,
                    contentDescription = "-$step",
                )
            }

            FreeProxyTextField(
                value = valueText,
                onValueChange = { if (enabled) onValueTextChange(it) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                trailingIcon = {
                    Text(
                        text = stringResource(R.string.timer_unit_sec),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag(testTag),
            )

            LiquidGlassIconButton(
                onClick = { onStep(step) },
                enabled = enabled && current < MainViewModel.MAX_TIMER_SECONDS,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "+$step",
                )
            }
        }
    }
}

private fun formatCountdown(totalSeconds: Int): String {
    val clamped = totalSeconds.coerceAtLeast(0)
    val hours = clamped / 3600
    val minutes = (clamped % 3600) / 60
    val seconds = clamped % 60
    return if (hours > 0) {
        "%02d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}
