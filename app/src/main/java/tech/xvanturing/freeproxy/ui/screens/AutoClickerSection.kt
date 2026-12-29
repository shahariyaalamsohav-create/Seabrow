package tech.xvanturing.freeproxy.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.data.model.AutoClickerPreset
import tech.xvanturing.freeproxy.data.model.AutoClickerPresetImportResult
import tech.xvanturing.freeproxy.data.model.AutoClickerProfile
import tech.xvanturing.freeproxy.ui.MainViewModel
import tech.xvanturing.freeproxy.ui.components.FreeProxyTextField
import tech.xvanturing.freeproxy.ui.components.LiquidGlassIconButton
import tech.xvanturing.freeproxy.ui.components.LiquidGlassTonalButton
import tech.xvanturing.freeproxy.ui.components.SectionTitle
import tech.xvanturing.freeproxy.ui.components.SwitchRow
import tech.xvanturing.freeproxy.ui.theme.ConnectedGreen
import tech.xvanturing.freeproxy.ui.theme.ConnectingAmber
import tech.xvanturing.freeproxy.vpn.AutoClickerOverlayService
import kotlin.math.abs

@Composable
fun AutoClickerSection(
    enabled: Boolean,
    isTimerRunning: Boolean,
    isOverlayShowing: Boolean,
    isAccessibilityConnected: Boolean,
    targetCount: Int,
    clickerProfiles: List<AutoClickerProfile>,
    activeClickerProfile: AutoClickerProfile,
    clickerPresets: List<AutoClickerPreset>,
    leadBeforeConnectText: String,
    durationText: String,
    nextLoopShiftSeconds: Int,
    autoLoopEnabled: Boolean,
    onSelectClickerProfile: (String) -> Unit,
    onCreateClickerProfile: () -> Unit,
    onDeleteClickerProfile: (String) -> Unit,
    onSaveClickerPreset: (String) -> Unit,
    onLoadClickerPreset: (AutoClickerPreset) -> Unit,
    onOverwriteClickerPreset: (AutoClickerPreset) -> Unit,
    onRenameClickerPreset: (AutoClickerPreset, String) -> Unit,
    onDeleteClickerPreset: (AutoClickerPreset) -> Unit,
    onExportAllPresetsJson: () -> String,
    onExportSinglePresetJson: (AutoClickerPreset) -> String,
    onImportPresetsJson: (String, (AutoClickerPresetImportResult) -> Unit) -> Unit,
    onToggleSync: (Boolean) -> Unit,
    onToggleAutoLoop: (Boolean) -> Unit,
    onToggleOverlay: (Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onLeadTextChange: (String) -> Unit,
    onLeadStep: (Int) -> Unit,
    onDurationTextChange: (String) -> Unit,
    onDurationStep: (Int) -> Unit,
    onShiftStep: (Int) -> Unit,
    onShiftReset: () -> Unit,
) {
    val leadSec = (leadBeforeConnectText.toIntOrNull() ?: 0).coerceAtLeast(0)
    val durationSec = (durationText.toIntOrNull() ?: 1).coerceAtLeast(1)
    val nextRelativeSec = -leadSec + nextLoopShiftSeconds

    val loop1Preview = if (leadSec > 0) {
        stringResource(R.string.clicker_preview_loop1_before, leadSec, durationSec)
    } else {
        stringResource(R.string.clicker_preview_loop1_at, durationSec)
    }

    val nextLoopPreview = when {
        nextRelativeSec < 0 -> stringResource(
            R.string.clicker_preview_next_before,
            abs(nextRelativeSec),
            durationSec,
        )

        nextRelativeSec > 0 -> stringResource(
            R.string.clicker_preview_next_after,
            nextRelativeSec,
            durationSec,
        )

        else -> stringResource(
            R.string.clicker_preview_next_at,
            durationSec,
        )
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        ) {
            SectionTitle(
                text = stringResource(R.string.clicker_section_title),
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            SwitchRow(
                title = stringResource(R.string.clicker_sync_title),
                subtitle = stringResource(R.string.clicker_sync_desc),
                checked = enabled,
                onCheckedChange = onToggleSync,
                modifier = Modifier.testTag("timer_auto_clicker_switch"),
            )

            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

            SwitchRow(
                title = stringResource(R.string.clicker_auto_loop_title),
                subtitle = stringResource(
                    if (autoLoopEnabled) {
                        R.string.clicker_auto_loop_desc_on
                    } else {
                        R.string.clicker_auto_loop_desc_off
                    },
                ),
                checked = autoLoopEnabled,
                onCheckedChange = onToggleAutoLoop,
                modifier = Modifier.testTag("clicker_auto_loop_switch"),
            )

            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

            SwitchRow(
                title = stringResource(R.string.clicker_overlay_title),
                subtitle = if (isOverlayShowing && targetCount > 0) {
                    stringResource(R.string.clicker_targets_count, targetCount)
                } else {
                    stringResource(R.string.clicker_overlay_desc)
                },
                checked = isOverlayShowing,
                onCheckedChange = onToggleOverlay,
                modifier = Modifier.testTag("clicker_overlay_switch"),
            )

            Text(
                text = stringResource(R.string.clicker_target_delay_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            )

            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

            // Multi-profile selector (Profile 1, Profile 2, …) synced with Firebase signals
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.clicker_profiles_title),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = stringResource(R.string.clicker_profiles_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LiquidGlassTonalButton(
                        onClick = onCreateClickerProfile,
                        modifier = Modifier.testTag("clicker_add_profile_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.clicker_profile_add))
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    clickerProfiles.forEach { profile ->
                        val selected = profile.id == activeClickerProfile.id
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectClickerProfile(profile.id) },
                            label = {
                                Text("${profile.name} (${profile.targets.size})")
                            },
                            trailingIcon = if (clickerProfiles.size > 1) {
                                {
                                    IconButton(
                                        onClick = { onDeleteClickerProfile(profile.id) },
                                        modifier = Modifier.size(20.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = stringResource(R.string.clicker_profile_delete_cd),
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                            modifier = Modifier.testTag("clicker_profile_chip_${profile.id}"),
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = ConnectedGreen,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(
                                R.string.clicker_profile_firebase_hint,
                                activeClickerProfile.firebaseNodeName,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

            AutoClickerPresetsSection(
                presets = clickerPresets,
                profileCount = clickerProfiles.size,
                totalTargetCount = clickerProfiles.sumOf { it.targets.size },
                isTimerRunning = isTimerRunning,
                onSavePreset = onSaveClickerPreset,
                onLoadPreset = onLoadClickerPreset,
                onOverwritePreset = onOverwriteClickerPreset,
                onRenamePreset = onRenameClickerPreset,
                onDeletePreset = onDeleteClickerPreset,
                onExportAllPresetsJson = onExportAllPresetsJson,
                onExportSinglePresetJson = onExportSinglePresetJson,
                onImportPresetsJson = onImportPresetsJson,
            )

            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

            // Accessibility status banner
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = if (isAccessibilityConnected) {
                        Icons.Rounded.CheckCircle
                    } else {
                        Icons.Rounded.AccessibilityNew
                    },
                    contentDescription = null,
                    tint = if (isAccessibilityConnected) ConnectedGreen else ConnectingAmber,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(
                        if (isAccessibilityConnected) {
                            R.string.clicker_accessibility_ready
                        } else {
                            R.string.clicker_accessibility_needed
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isAccessibilityConnected) {
                        ConnectedGreen
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.weight(1f),
                )
                if (!isAccessibilityConnected) {
                    LiquidGlassTonalButton(
                        onClick = onOpenAccessibilitySettings,
                        modifier = Modifier.testTag("clicker_enable_accessibility_button"),
                    ) {
                        Text(stringResource(R.string.clicker_accessibility_enable))
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

            // 1) Start before proxy connects (sec)
            ClickerNumericEditor(
                title = stringResource(R.string.clicker_lead_title),
                hint = stringResource(R.string.clicker_lead_hint),
                valueText = leadBeforeConnectText,
                unitLabel = stringResource(R.string.timer_unit_sec),
                minValue = 0,
                maxValue = MainViewModel.MAX_TIMER_SECONDS,
                step = 1,
                enabled = !isTimerRunning,
                testTag = "clicker_lead_input",
                onValueTextChange = onLeadTextChange,
                onStep = onLeadStep,
            )

            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

            // 2) Auto clicking duration (sec)
            ClickerNumericEditor(
                title = stringResource(R.string.clicker_duration_title),
                hint = stringResource(R.string.clicker_duration_hint),
                valueText = durationText,
                unitLabel = stringResource(R.string.timer_unit_sec),
                minValue = 1,
                maxValue = MainViewModel.MAX_TIMER_SECONDS,
                step = 1,
                enabled = !isTimerRunning,
                testTag = "clicker_duration_input",
                onValueTextChange = onDurationTextChange,
                onStep = onDurationStep,
            )

            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

            // 3) Next-loop shift (- / + seconds after 1st auto clicking loop)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.clicker_shift_title),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.clicker_shift_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (nextLoopShiftSeconds != 0) {
                        TextButton(onClick = onShiftReset) {
                            Text(stringResource(R.string.clicker_shift_reset))
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(
                        1.dp,
                        if (nextLoopShiftSeconds != 0) {
                            ConnectingAmber.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        LiquidGlassIconButton(
                            onClick = { onShiftStep(-1) },
                            enabled = nextLoopShiftSeconds > -AutoClickerOverlayService.MAX_SHIFT_SECONDS,
                            modifier = Modifier.testTag("clicker_shift_minus"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Remove,
                                contentDescription = stringResource(R.string.clicker_shift_minus_cd),
                            )
                        }

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp),
                        ) {
                            Text(
                                text = when {
                                    nextLoopShiftSeconds > 0 -> "+${nextLoopShiftSeconds}s"
                                    nextLoopShiftSeconds < 0 -> "${nextLoopShiftSeconds}s"
                                    else -> "0s"
                                },
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = if (nextLoopShiftSeconds != 0) {
                                    ConnectingAmber
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                            Text(
                                text = when {
                                    nextLoopShiftSeconds < 0 -> stringResource(
                                        R.string.clicker_shift_earlier,
                                        abs(nextLoopShiftSeconds),
                                    )

                                    nextLoopShiftSeconds > 0 -> stringResource(
                                        R.string.clicker_shift_later,
                                        nextLoopShiftSeconds,
                                    )

                                    else -> stringResource(R.string.clicker_shift_same)
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }

                        LiquidGlassIconButton(
                            onClick = { onShiftStep(+1) },
                            enabled = nextLoopShiftSeconds < AutoClickerOverlayService.MAX_SHIFT_SECONDS,
                            modifier = Modifier.testTag("clicker_shift_plus"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = stringResource(R.string.clicker_shift_plus_cd),
                            )
                        }
                    }
                }

                // Live Cycle 1 vs Cycle 2+ preview
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f),
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.TouchApp,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = loop1Preview,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Spacer(Modifier.width(16.dp))
                            Text(
                                text = nextLoopPreview,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClickerNumericEditor(
    title: String,
    hint: String,
    valueText: String,
    unitLabel: String,
    minValue: Int,
    maxValue: Int,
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
                        text = unitLabel,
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
                enabled = enabled && current < maxValue,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "+$step",
                )
            }
        }
    }
}
