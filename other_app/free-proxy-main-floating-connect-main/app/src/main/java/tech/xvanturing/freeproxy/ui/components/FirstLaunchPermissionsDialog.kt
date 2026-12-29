package tech.xvanturing.freeproxy.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.ui.theme.ConnectedGreen
import tech.xvanturing.freeproxy.vpn.AutoClickerAccessibilityService
import tech.xvanturing.freeproxy.vpn.AutoClickerStateHolder

enum class AppPermissionKind {
    NOTIFICATIONS,
    OVERLAY,
    VPN,
    ACCESSIBILITY,
}

data class AppPermissionsStatus(
    val notificationsGranted: Boolean,
    val overlayGranted: Boolean,
    val vpnGranted: Boolean,
    val accessibilityGranted: Boolean,
    val needsNotificationsPrompt: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
) {
    val totalCount: Int
        get() = if (needsNotificationsPrompt) 4 else 3

    val grantedCount: Int
        get() =
            (if (needsNotificationsPrompt && notificationsGranted) 1 else 0) +
                (if (overlayGranted) 1 else 0) +
                (if (vpnGranted) 1 else 0) +
                (if (accessibilityGranted) 1 else 0)

    val allGranted: Boolean
        get() = grantedCount >= totalCount

    fun isGranted(kind: AppPermissionKind): Boolean = when (kind) {
        AppPermissionKind.NOTIFICATIONS -> !needsNotificationsPrompt || notificationsGranted
        AppPermissionKind.OVERLAY -> overlayGranted
        AppPermissionKind.VPN -> vpnGranted
        AppPermissionKind.ACCESSIBILITY -> accessibilityGranted
    }
}

fun checkAppPermissionsStatus(context: Context): AppPermissionsStatus {
    val needsNotif = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    val notificationsGranted = if (!needsNotif) {
        true
    } else {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }
    val overlayGranted = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
    val vpnGranted = runCatching { VpnService.prepare(context) == null }.getOrDefault(false)
    val accessibilityGranted = isAutoClickerAccessibilityEnabled(context)
    return AppPermissionsStatus(
        notificationsGranted = notificationsGranted,
        overlayGranted = overlayGranted,
        vpnGranted = vpnGranted,
        accessibilityGranted = accessibilityGranted,
        needsNotificationsPrompt = needsNotif,
    )
}

private fun isAutoClickerAccessibilityEnabled(context: Context): Boolean {
    if (AutoClickerStateHolder.isAccessibilityConnected.value) return true
    val enabledServices = runCatching {
        Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        )
    }.getOrNull().orEmpty()
    if (enabledServices.isBlank()) return false
    val fullName = "${context.packageName}/${AutoClickerAccessibilityService::class.java.name}"
    val shortName = "${context.packageName}/.vpn.AutoClickerAccessibilityService"
    return enabledServices.contains(fullName, ignoreCase = true) ||
        enabledServices.contains(shortName, ignoreCase = true)
}

@Composable
fun FirstLaunchPermissionsDialog(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val accessibilityConnected by AutoClickerStateHolder.isAccessibilityConnected.collectAsStateWithLifecycle()

    var status by remember { mutableStateOf(checkAppPermissionsStatus(context)) }
    var guidedQueue by remember { mutableStateOf<List<AppPermissionKind>>(emptyList()) }

    fun refreshStatus(): AppPermissionsStatus {
        val updated = checkAppPermissionsStatus(context)
        status = updated
        return updated
    }

    // Keep Accessibility badge live if service binds while dialog is visible.
    if (accessibilityConnected && !status.accessibilityGranted) {
        status = status.copy(accessibilityGranted = true)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var pendingPermissionRequest by remember { mutableStateOf<AppPermissionKind?>(null) }

    fun continueGuidedQueue() {
        val latest = refreshStatus()
        val remaining = guidedQueue.dropWhile { latest.isGranted(it) }
        if (remaining.isEmpty()) {
            guidedQueue = emptyList()
        } else {
            guidedQueue = remaining.drop(1)
            pendingPermissionRequest = remaining.first()
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        continueGuidedQueue()
    }

    val overlayLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        continueGuidedQueue()
    }

    val vpnLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        continueGuidedQueue()
    }

    val accessibilityLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        continueGuidedQueue()
    }

    androidx.compose.runtime.LaunchedEffect(pendingPermissionRequest) {
        val kind = pendingPermissionRequest ?: return@LaunchedEffect
        pendingPermissionRequest = null
        when (kind) {
            AppPermissionKind.NOTIFICATIONS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    continueGuidedQueue()
                }
            }
            AppPermissionKind.OVERLAY -> {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}"),
                )
                runCatching { overlayLauncher.launch(intent) }
                    .onFailure { continueGuidedQueue() }
            }
            AppPermissionKind.VPN -> {
                val prepareIntent = runCatching { VpnService.prepare(context) }.getOrNull()
                if (prepareIntent != null) {
                    runCatching { vpnLauncher.launch(prepareIntent) }
                        .onFailure { continueGuidedQueue() }
                } else {
                    continueGuidedQueue()
                }
            }
            AppPermissionKind.ACCESSIBILITY -> {
                runCatching {
                    accessibilityLauncher.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }.onFailure { continueGuidedQueue() }
            }
        }
    }

    fun requestSinglePermission(kind: AppPermissionKind) {
        guidedQueue = emptyList()
        pendingPermissionRequest = kind
    }

    fun startAllowAllFlow() {
        val latest = refreshStatus()
        val pending = buildList {
            if (latest.needsNotificationsPrompt && !latest.notificationsGranted) {
                add(AppPermissionKind.NOTIFICATIONS)
            }
            if (!latest.overlayGranted) add(AppPermissionKind.OVERLAY)
            if (!latest.vpnGranted) add(AppPermissionKind.VPN)
            if (!latest.accessibilityGranted) add(AppPermissionKind.ACCESSIBILITY)
        }
        if (pending.isEmpty()) {
            onDismiss()
            return
        }
        guidedQueue = pending.drop(1)
        pendingPermissionRequest = pending.first()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .widthIn(max = 460.dp)
                .testTag("first_launch_permissions_dialog"),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (status.allGranted) {
                            ConnectedGreen.copy(alpha = 0.16f)
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                        modifier = Modifier.size(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                tint = if (status.allGranted) {
                                    ConnectedGreen
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                },
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.permissions_dialog_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (status.allGranted) {
                                stringResource(R.string.permissions_all_granted)
                            } else {
                                stringResource(
                                    R.string.permissions_progress,
                                    status.grantedCount,
                                    status.totalCount,
                                )
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (status.allGranted) {
                                ConnectedGreen
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    text = stringResource(R.string.permissions_dialog_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(Modifier.height(14.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (status.needsNotificationsPrompt) {
                        PermissionItemRow(
                            icon = Icons.Rounded.NotificationsActive,
                            title = stringResource(R.string.permissions_notifications_title),
                            description = stringResource(R.string.permissions_notifications_desc),
                            granted = status.notificationsGranted,
                            onAllow = { requestSinglePermission(AppPermissionKind.NOTIFICATIONS) },
                            buttonTag = "permission_allow_notifications",
                        )
                    }
                    PermissionItemRow(
                        icon = Icons.Rounded.Layers,
                        title = stringResource(R.string.permissions_overlay_title),
                        description = stringResource(R.string.permissions_overlay_desc),
                        granted = status.overlayGranted,
                        onAllow = { requestSinglePermission(AppPermissionKind.OVERLAY) },
                        buttonTag = "permission_allow_overlay",
                    )
                    PermissionItemRow(
                        icon = Icons.Rounded.VpnKey,
                        title = stringResource(R.string.permissions_vpn_title),
                        description = stringResource(R.string.permissions_vpn_desc),
                        granted = status.vpnGranted,
                        onAllow = { requestSinglePermission(AppPermissionKind.VPN) },
                        buttonTag = "permission_allow_vpn",
                    )
                    PermissionItemRow(
                        icon = Icons.Rounded.TouchApp,
                        title = stringResource(R.string.permissions_accessibility_title),
                        description = stringResource(R.string.permissions_accessibility_desc),
                        granted = status.accessibilityGranted,
                        onAllow = { requestSinglePermission(AppPermissionKind.ACCESSIBILITY) },
                        buttonTag = "permission_allow_accessibility",
                    )
                }

                Spacer(Modifier.height(18.dp))

                if (status.allGranted) {
                    LiquidGlassButton(
                        onClick = onDismiss,
                        tintColor = ConnectedGreen,
                        contentColor = Color.White,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("permissions_done_button"),
                    ) {
                        Text(stringResource(R.string.permissions_done))
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        LiquidGlassOutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("permissions_later_button"),
                        ) {
                            Text(stringResource(R.string.permissions_later))
                        }
                        LiquidGlassButton(
                            onClick = ::startAllowAllFlow,
                            modifier = Modifier
                                .weight(1.35f)
                                .testTag("permissions_allow_all_button"),
                        ) {
                            Text(stringResource(R.string.permissions_allow_all))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionItemRow(
    icon: ImageVector,
    title: String,
    description: String,
    granted: Boolean,
    onAllow: () -> Unit,
    buttonTag: String,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (granted) {
            ConnectedGreen.copy(alpha = 0.10f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = if (granted) {
                    ConnectedGreen.copy(alpha = 0.18f)
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                modifier = Modifier.size(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (granted) {
                            ConnectedGreen
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (granted) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = ConnectedGreen.copy(alpha = 0.16f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = stringResource(R.string.permissions_granted),
                            tint = ConnectedGreen,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.permissions_granted),
                            style = MaterialTheme.typography.labelSmall,
                            color = ConnectedGreen,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            } else {
                LiquidGlassTonalButton(
                    onClick = onAllow,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier.testTag(buttonTag),
                ) {
                    Text(
                        text = stringResource(R.string.permissions_allow),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
