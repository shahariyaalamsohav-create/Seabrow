package tech.xvanturing.freeproxy.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.hotreader.HotReaderService
import tech.xvanturing.freeproxy.ui.components.FirstLaunchPermissionsDialog
import tech.xvanturing.freeproxy.ui.components.checkAppPermissionsStatus
import tech.xvanturing.freeproxy.ui.components.isWideLayout
import tech.xvanturing.freeproxy.ui.screens.AppsScreen
import tech.xvanturing.freeproxy.ui.screens.BrowserHubScreen
import tech.xvanturing.freeproxy.ui.screens.CUserExtractorScreen
import tech.xvanturing.freeproxy.ui.screens.DnsBlockScreen
import tech.xvanturing.freeproxy.ui.screens.HomeScreen
import tech.xvanturing.freeproxy.ui.screens.HotReaderScreen
import tech.xvanturing.freeproxy.ui.screens.LiveUidCheckerScreen
import tech.xvanturing.freeproxy.ui.screens.LoggingScreen
import tech.xvanturing.freeproxy.ui.screens.MToolHubScreen
import tech.xvanturing.freeproxy.ui.screens.NotepadScreen
import tech.xvanturing.freeproxy.ui.screens.ProfilesScreen
import tech.xvanturing.freeproxy.ui.screens.RPasswordScreen
import tech.xvanturing.freeproxy.ui.screens.SettingsScreen
import tech.xvanturing.freeproxy.ui.screens.TimerScreen
import tech.xvanturing.freeproxy.vpn.AutoClickerOverlayService
import tech.xvanturing.freeproxy.vpn.FloatingButtonService
import tech.xvanturing.freeproxy.vpn.FloatingButtonState
import tech.xvanturing.freeproxy.vpn.FreeProxyVpnService
import tech.xvanturing.freeproxy.vpn.ProxyTimerService

/** 底部导航的主目的地。 */
private enum class Destination(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
) {
    HOME("home", R.string.nav_home, Icons.Rounded.Shield),
    PROFILES("profiles", R.string.nav_configs, Icons.Rounded.Dns),
    MTOOL("mtool", R.string.nav_mtool, Icons.Rounded.Build),
    HOT_READER("hot-reader", R.string.nav_hot_reader, Icons.Rounded.MarkEmailRead),
    BROWSER("browser", R.string.nav_browser, Icons.Rounded.Language),
}

/** 设置页现在从首页右上角图标进入，不再占用底部导航栏。 */
private const val ROUTE_SETTINGS = "settings"

/** 日志页面现在从配置页左下角按钮进入。 */
private const val ROUTE_LOGGING = "logging"

/** MTOOL 子工具路由。 */
private const val ROUTE_MTOOL_CUSER = "mtool-cuser"
private const val ROUTE_MTOOL_LIVE = "mtool-live"
private const val ROUTE_MTOOL_NOTEPAD = "mtool-notepad"
private const val ROUTE_MTOOL_RPASSWORD = "mtool-rpassword"

/** 分应用代理是低频配置，做成设置里的二级页面而不占用底部导航。 */
private const val ROUTE_PER_APP = "per-app"

/** DNS 拦截同理：拦截规则、应用名单都放在二级页面。 */
private const val ROUTE_DNS_BLOCK = "dns-blocking"

/** 定时自动连接与断开循环配置页。 */
private const val ROUTE_TIMER = "timer-loop"

private enum class OverlayPermissionTarget {
    FLOATING_BUTTON,
    AUTO_CLICKER,
    HOT_READER,
}

@Composable
fun FreeProxyRoot(
    viewModel: MainViewModel,
    hotReaderViewModel: HotReaderViewModel,
    mToolViewModel: MToolViewModel,
    openTimerTrigger: Int = 0,
    openHotReaderTrigger: Int = 0,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val permissionsOnboardingShown by viewModel.permissionsOnboardingShown.collectAsStateWithLifecycle()
    var overlayDialogTarget by remember { mutableStateOf<OverlayPermissionTarget?>(null) }
    var pendingOverlayTarget by remember { mutableStateOf<OverlayPermissionTarget?>(null) }
    var showPermissionsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(permissionsOnboardingShown) {
        if (permissionsOnboardingShown == false) {
            if (!checkAppPermissionsStatus(context).allGranted) {
                showPermissionsDialog = true
            } else {
                viewModel.markPermissionsOnboardingShown()
            }
        }
    }

    LaunchedEffect(openTimerTrigger) {
        if (openTimerTrigger > 0) {
            navController.navigate(ROUTE_TIMER) { launchSingleTop = true }
        }
    }

    LaunchedEffect(openHotReaderTrigger) {
        if (openHotReaderTrigger > 0) {
            navController.navigate(Destination.HOT_READER.route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    // 系统的 VPN 授权对话框：同意后才能建立隧道
    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            FreeProxyVpnService.start(context)
        }
    }

    val timerVpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            ProxyTimerService.start(context)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* 拒绝也不影响连通性，只是通知栏不显示状态 */ }

    val overlayPermissionDeniedMessage = stringResource(R.string.floating_permission_denied)
    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        val target = pendingOverlayTarget
        pendingOverlayTarget = null
        if (Settings.canDrawOverlays(context)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            when (target) {
                OverlayPermissionTarget.AUTO_CLICKER -> AutoClickerOverlayService.start(context)
                OverlayPermissionTarget.HOT_READER -> HotReaderService.startFloating(context)
                else -> {
                    viewModel.setFloatingButtonEnabled(true)
                    FloatingButtonService.start(context)
                }
            }
        } else {
            if (target == OverlayPermissionTarget.FLOATING_BUTTON) {
                viewModel.setFloatingButtonEnabled(false)
            }
            scope.launch {
                snackbarHostState.showSnackbar(overlayPermissionDeniedMessage)
            }
        }
    }

    val onToggleFloatingButton: (Boolean) -> Unit = { enabled ->
        if (enabled) {
            if (Settings.canDrawOverlays(context)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                viewModel.setFloatingButtonEnabled(true)
                FloatingButtonService.start(context)
            } else {
                overlayDialogTarget = OverlayPermissionTarget.FLOATING_BUTTON
            }
        } else {
            viewModel.setFloatingButtonEnabled(false)
            FloatingButtonService.stop(context)
        }
    }

    val onToggleClickerOverlay: (Boolean) -> Unit = { show ->
        if (show) {
            if (Settings.canDrawOverlays(context)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                AutoClickerOverlayService.start(context)
            } else {
                overlayDialogTarget = OverlayPermissionTarget.AUTO_CLICKER
            }
        } else {
            AutoClickerOverlayService.stop(context)
        }
    }

    val onOpenAccessibilitySettings: () -> Unit = {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }

    val onToggleHotReaderFloating: (Boolean) -> Unit = { start ->
        if (start) {
            if (Settings.canDrawOverlays(context)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                HotReaderService.startFloating(context)
            } else {
                overlayDialogTarget = OverlayPermissionTarget.HOT_READER
            }
        } else {
            HotReaderService.stopFloating(context)
        }
    }

    val onToggleHotReaderPolling: (Boolean) -> Unit = { start ->
        if (start) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            HotReaderService.startPolling(context)
        } else {
            HotReaderService.pausePolling(context)
        }
    }

    LaunchedEffect(settings.floatingButtonEnabled) {
        if (settings.floatingButtonEnabled) {
            if (Settings.canDrawOverlays(context)) {
                if (!FloatingButtonState.isRunning.value) {
                    FloatingButtonService.start(context)
                }
            } else {
                viewModel.setFloatingButtonEnabled(false)
            }
        } else if (FloatingButtonState.isRunning.value) {
            FloatingButtonService.stop(context)
        }
    }

    val onToggleConnection: (Boolean) -> Unit = { isActive ->
        if (isActive) {
            FreeProxyVpnService.stop(context)
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (settings.browserOnlyProxy) {
                FreeProxyVpnService.start(context)
            } else {
                val prepareIntent = VpnService.prepare(context)
                if (prepareIntent == null) {
                    FreeProxyVpnService.start(context)
                } else {
                    vpnPermissionLauncher.launch(prepareIntent)
                }
            }
        }
    }

    val onToggleTimer: (Boolean) -> Unit = { start ->
        if (!start) {
            ProxyTimerService.stop(context)
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (settings.browserOnlyProxy) {
                ProxyTimerService.start(context)
            } else {
                val prepareIntent = VpnService.prepare(context)
                if (prepareIntent == null) {
                    ProxyTimerService.start(context)
                } else {
                    timerVpnPermissionLauncher.launch(prepareIntent)
                }
            }
        }
    }

    val wideLayout = isWideLayout()

    val navigateTo: (Destination) -> Unit = { destination ->
        navController.navigate(destination.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    val isSelected: (Destination) -> Boolean = { destination ->
        val route = currentRoute?.route
        currentRoute?.hierarchy?.any { it.route == destination.route } == true ||
            (destination == Destination.MTOOL && route?.startsWith("mtool-") == true)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        // 宽屏改用侧边导航栏，底部栏在横屏平板上既浪费高度也不合规范
        bottomBar = {
            if (!wideLayout) {
                NavigationBar {
                    Destination.entries.forEach { destination ->
                        NavigationBarItem(
                            selected = isSelected(destination),
                            onClick = { navigateTo(destination) },
                            icon = { Icon(destination.icon, contentDescription = null) },
                            label = {
                                Text(
                                    text = stringResource(destination.labelRes),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Row(modifier = Modifier.fillMaxSize()) {
            if (wideLayout) {
                NavigationRail(
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(top = padding.calculateTopPadding()),
                ) {
                    Spacer(Modifier.weight(1f))
                    Destination.entries.forEach { destination ->
                        NavigationRailItem(
                            selected = isSelected(destination),
                            onClick = { navigateTo(destination) },
                            icon = { Icon(destination.icon, contentDescription = null) },
                            label = { Text(stringResource(destination.labelRes)) },
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
            }
            NavHost(
                navController = navController,
                startDestination = Destination.HOME.route,
                modifier = Modifier.fillMaxSize(),
            ) {
                composable(Destination.HOME.route) {
                    HomeScreen(
                        viewModel = viewModel,
                        contentPadding = padding,
                        onToggleConnection = onToggleConnection,
                        onToggleFloatingButton = onToggleFloatingButton,
                        onToggleBrowserOnlyProxy = { enabled ->
                            viewModel.setBrowserOnlyProxy(enabled)
                            if (viewModel.vpnState.value.isActive) {
                                FreeProxyVpnService.stop(context)
                            }
                        },
                        onOpenTimer = {
                            navController.navigate(ROUTE_TIMER) { launchSingleTop = true }
                        },
                        onOpenSettings = {
                            navController.navigate(ROUTE_SETTINGS) { launchSingleTop = true }
                        },
                        // 走和底部导航同一套栈管理：配置页是平级目的地，不能压在首页上面，
                        // 否则它落在 tab 的 saveState/restoreState 之外，点回“首页”会没反应
                        onNavigateToProfiles = { navigateTo(Destination.PROFILES) },
                        // Keep the Home connection control available while the destination is active.
                        fabEnabled = true,
                    )
                }
                composable(Destination.PROFILES.route) {
                    ProfilesScreen(
                        viewModel = viewModel,
                        contentPadding = padding,
                        onOpenLogging = {
                            navController.navigate(ROUTE_LOGGING) { launchSingleTop = true }
                        },
                        fabEnabled = true,
                    )
                }
                composable(Destination.MTOOL.route) {
                    MToolHubScreen(
                        contentPadding = padding,
                        onOpenCUser = {
                            navController.navigate(ROUTE_MTOOL_CUSER) { launchSingleTop = true }
                        },
                        onOpenLive = {
                            navController.navigate(ROUTE_MTOOL_LIVE) { launchSingleTop = true }
                        },
                        onOpenNotepad = {
                            navController.navigate(ROUTE_MTOOL_NOTEPAD) { launchSingleTop = true }
                        },
                        onOpenRPassword = {
                            navController.navigate(ROUTE_MTOOL_RPASSWORD) { launchSingleTop = true }
                        },
                    )
                }
                composable(ROUTE_LOGGING) {
                    LoggingScreen(
                        viewModel = viewModel,
                        contentPadding = padding,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_MTOOL_CUSER) {
                    CUserExtractorScreen(
                        viewModel = mToolViewModel,
                        contentPadding = padding,
                        onBack = { navController.popBackStack() },
                        onOpenLiveWithExtracted = {
                            navController.navigate(ROUTE_MTOOL_LIVE) { launchSingleTop = true }
                        },
                    )
                }
                composable(ROUTE_MTOOL_LIVE) {
                    LiveUidCheckerScreen(
                        viewModel = mToolViewModel,
                        contentPadding = padding,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_MTOOL_NOTEPAD) {
                    NotepadScreen(
                        viewModel = mToolViewModel,
                        contentPadding = padding,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_MTOOL_RPASSWORD) {
                    RPasswordScreen(
                        viewModel = mToolViewModel,
                        contentPadding = padding,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(Destination.HOT_READER.route) {
                    HotReaderScreen(
                        viewModel = hotReaderViewModel,
                        contentPadding = padding,
                        onToggleFloatingBar = onToggleHotReaderFloating,
                        onTogglePolling = onToggleHotReaderPolling,
                    )
                }
                composable(Destination.BROWSER.route) {
                    BrowserHubScreen(contentPadding = padding)
                }
                composable(ROUTE_SETTINGS) {
                    SettingsScreen(
                        viewModel = viewModel,
                        contentPadding = padding,
                        onToggleFloatingButton = onToggleFloatingButton,
                        onOpenTimer = {
                            navController.navigate(ROUTE_TIMER) { launchSingleTop = true }
                        },
                        onOpenPerAppProxy = {
                            navController.navigate(ROUTE_PER_APP) { launchSingleTop = true }
                        },
                        onOpenDnsBlock = {
                            navController.navigate(ROUTE_DNS_BLOCK) { launchSingleTop = true }
                        },
                        onOpenPermissions = { showPermissionsDialog = true },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_TIMER) {
                    TimerScreen(
                        viewModel = viewModel,
                        contentPadding = padding,
                        onToggleTimer = onToggleTimer,
                        onToggleClickerOverlay = onToggleClickerOverlay,
                        onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                        onNavigateToProfiles = { navigateTo(Destination.PROFILES) },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_PER_APP) {
                    AppsScreen(
                        contentPadding = padding,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable(ROUTE_DNS_BLOCK) {
                    DnsBlockScreen(
                        viewModel = viewModel,
                        contentPadding = padding,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
        }
    }

    if (overlayDialogTarget != null) {
        val currentTarget = overlayDialogTarget
        AlertDialog(
            onDismissRequest = { overlayDialogTarget = null },
            title = { Text(stringResource(R.string.floating_permission_title)) },
            text = { Text(stringResource(R.string.floating_permission_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingOverlayTarget = currentTarget
                        overlayDialogTarget = null
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}"),
                        )
                        overlayPermissionLauncher.launch(intent)
                    },
                ) {
                    Text(stringResource(R.string.floating_permission_grant))
                }
            },
            dismissButton = {
                TextButton(onClick = { overlayDialogTarget = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    if (showPermissionsDialog) {
        FirstLaunchPermissionsDialog(
            onDismiss = {
                showPermissionsDialog = false
                viewModel.markPermissionsOnboardingShown()
            },
        )
    }
}
