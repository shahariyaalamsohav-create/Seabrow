package tech.xvanturing.freeproxy.vpn

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.xvanturing.freeproxy.AppContainer
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.ui.MainActivity
import kotlin.math.abs

/** Tracks whether the floating overlay button is currently attached on screen. */
object FloatingButtonState {
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    internal fun setRunning(running: Boolean) {
        _isRunning.value = running
    }
}

/**
 * System-wide draggable circular floating button that lets the user connect or disconnect
 * the proxy over any app with a single tap (and long-press to open FreeProxy).
 */
class FloatingButtonService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var windowManager: WindowManager
    private var overlayView: FrameLayout? = null
    private var buttonCircle: FrameLayout? = null
    private var iconView: ImageView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var spinAnimator: ObjectAnimator? = null

    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var isDragging = false
    private var longPressTriggered = false
    private var touchSlop = 0

    private val longPressRunnable = Runnable {
        if (!isDragging) {
            longPressTriggered = true
            buttonCircle?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            openMainApp()
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService()!!
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopOverlayAndSelf()
                return START_NOT_STICKY
            }

            ACTION_HIDE -> {
                serviceScope.launch {
                    withContext(Dispatchers.IO) {
                        AppContainer.proxyRepository.updateSettings {
                            it.copy(floatingButtonEnabled = false)
                        }
                    }
                    stopOverlayAndSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_TOGGLE -> {
                handleToggleClick()
                return START_STICKY
            }
        }

        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "Overlay permission not granted; stopping FloatingButtonService")
            serviceScope.launch(Dispatchers.IO) {
                AppContainer.proxyRepository.updateSettings {
                    it.copy(floatingButtonEnabled = false)
                }
            }
            stopOverlayAndSelf()
            return START_NOT_STICKY
        }

        enterForeground(VpnStateHolder.state.value)
        if (overlayView == null) {
            attachOverlay()
            observeVpnState()
        }
        FloatingButtonState.setRunning(true)
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        clampOverlayIntoBounds()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(longPressRunnable)
        spinAnimator?.cancel()
        spinAnimator = null
        detachOverlay()
        FloatingButtonState.setRunning(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("ClickableViewAccessibility")
    private fun attachOverlay() {
        val density = resources.displayMetrics.density
        val buttonSizePx = (BUTTON_SIZE_DP * density).toInt()
        val containerSizePx = (CONTAINER_SIZE_DP * density).toInt()
        val iconSizePx = (ICON_SIZE_DP * density).toInt()
        val edgeMarginPx = (EDGE_MARGIN_DP * density).toInt()

        val container = FrameLayout(this)

        val circle = FrameLayout(this).apply {
            elevation = 8f * density
            isClickable = true
            isFocusable = false
        }

        val icon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setColorFilter(Color.WHITE)
        }

        circle.addView(
            icon,
            FrameLayout.LayoutParams(iconSizePx, iconSizePx, Gravity.CENTER),
        )
        container.addView(
            circle,
            FrameLayout.LayoutParams(buttonSizePx, buttonSizePx, Gravity.CENTER),
        )

        val (screenW, screenH) = screenSize()
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            containerSizePx,
            containerSizePx,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenW - containerSizePx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
            y = (screenH * 0.36f).toInt()
        }

        circle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    longPressTriggered = false
                    view.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start()
                    mainHandler.postDelayed(longPressRunnable, LONG_PRESS_TIMEOUT_MS)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
                        mainHandler.removeCallbacks(longPressRunnable)
                        view.animate().scaleX(1.04f).scaleY(1.04f).setDuration(90).start()
                    }
                    if (isDragging) {
                        val (w, h) = screenSize()
                        val minY = (TOP_BOUND_DP * density).toInt()
                        val maxY = (h - containerSizePx - (BOTTOM_BOUND_DP * density).toInt())
                            .coerceAtLeast(minY)
                        params.x = (initialX + dx).coerceIn(0, (w - containerSizePx).coerceAtLeast(0))
                        params.y = (initialY + dy).coerceIn(minY, maxY)
                        runCatching { windowManager.updateViewLayout(container, params) }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    if (!isDragging && !longPressTriggered) {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        handleToggleClick()
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                    true
                }

                else -> false
            }
        }

        overlayView = container
        buttonCircle = circle
        iconView = icon
        layoutParams = params

        applyStateStyle(VpnStateHolder.state.value)

        runCatching {
            windowManager.addView(container, params)
        }.onFailure { error ->
            Log.e(TAG, "Failed to attach floating button overlay: ${error.message}")
            overlayView = null
            buttonCircle = null
            iconView = null
            layoutParams = null
            stopOverlayAndSelf()
        }
    }

    private fun detachOverlay() {
        val view = overlayView ?: return
        overlayView = null
        buttonCircle = null
        iconView = null
        layoutParams = null
        runCatching { windowManager.removeView(view) }
    }

    private fun clampOverlayIntoBounds() {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val density = resources.displayMetrics.density
        val containerSizePx = params.width
        val (w, h) = screenSize()
        val minY = (TOP_BOUND_DP * density).toInt()
        val maxY = (h - containerSizePx - (BOTTOM_BOUND_DP * density).toInt()).coerceAtLeast(minY)
        params.x = params.x.coerceIn(0, (w - containerSizePx).coerceAtLeast(0))
        params.y = params.y.coerceIn(minY, maxY)
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun observeVpnState() {
        serviceScope.launch {
            VpnStateHolder.state.collect { state ->
                applyStateStyle(state)
                updateNotification(state)
            }
        }
    }

    private fun applyStateStyle(state: VpnState) {
        val circle = buttonCircle ?: return
        val icon = iconView ?: return
        val density = resources.displayMetrics.density

        val fillColor: Int
        val strokeColor: Int
        val iconRes: Int
        val descriptionRes: Int

        when (state.status) {
            VpnStatus.CONNECTED -> {
                fillColor = COLOR_CONNECTED_FILL
                strokeColor = COLOR_CONNECTED_STROKE
                iconRes = R.drawable.ic_floating_connected
                descriptionRes = R.string.floating_cd_disconnect
            }

            VpnStatus.CONNECTING -> {
                fillColor = COLOR_CONNECTING_FILL
                strokeColor = COLOR_CONNECTING_STROKE
                iconRes = R.drawable.ic_floating_connecting
                descriptionRes = R.string.floating_cd_connecting
            }

            VpnStatus.ERROR -> {
                fillColor = COLOR_ERROR_FILL
                strokeColor = COLOR_ERROR_STROKE
                iconRes = R.drawable.ic_floating_error
                descriptionRes = R.string.floating_cd_connect
            }

            VpnStatus.DISCONNECTED -> {
                fillColor = COLOR_DISCONNECTED_FILL
                strokeColor = COLOR_DISCONNECTED_STROKE
                iconRes = R.drawable.ic_floating_power
                descriptionRes = R.string.floating_cd_connect
            }
        }

        circle.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
            setStroke((STROKE_WIDTH_DP * density).toInt().coerceAtLeast(2), strokeColor)
        }
        circle.contentDescription = getString(descriptionRes)
        icon.setImageResource(iconRes)

        if (state.status == VpnStatus.CONNECTING) {
            startSpinAnimation(icon)
        } else {
            stopSpinAnimation(icon)
        }
    }

    private fun startSpinAnimation(target: View) {
        if (spinAnimator?.isRunning == true) return
        spinAnimator = ObjectAnimator.ofFloat(target, View.ROTATION, 0f, 360f).apply {
            duration = 1100L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun stopSpinAnimation(target: View) {
        spinAnimator?.cancel()
        spinAnimator = null
        target.rotation = 0f
    }

    private fun handleToggleClick() {
        val current = VpnStateHolder.state.value
        if (current.isActive) {
            FreeProxyVpnService.stop(this)
            return
        }

        serviceScope.launch {
            val (profile, settings) = withContext(Dispatchers.IO) {
                AppContainer.proxyRepository.snapshot()
            }
            if (profile == null || profile.host.isBlank()) {
                Toast.makeText(
                    this@FloatingButtonService,
                    getString(R.string.floating_no_profile_toast),
                    Toast.LENGTH_SHORT,
                ).show()
                openMainApp()
                return@launch
            }

            if (settings.browserOnlyProxy) {
                FreeProxyVpnService.start(this@FloatingButtonService)
                return@launch
            }

            val prepareIntent = VpnService.prepare(this@FloatingButtonService)
            if (prepareIntent == null) {
                FreeProxyVpnService.start(this@FloatingButtonService)
            } else {
                startActivity(
                    Intent(this@FloatingButtonService, VpnPermissionActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }

    private fun openMainApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }

    private fun stopOverlayAndSelf() {
        detachOverlay()
        FloatingButtonState.setRunning(false)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = resources.displayMetrics
            metrics.widthPixels to metrics.heightPixels
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService<NotificationManager>() ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.floating_notif_channel_name),
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = getString(R.string.floating_notif_channel_desc)
            setShowBadge(false)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(state: VpnState): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val toggleIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, FloatingButtonService::class.java).setAction(ACTION_TOGGLE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val hideIntent = PendingIntent.getService(
            this,
            12,
            Intent(this, FloatingButtonService::class.java).setAction(ACTION_HIDE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val statusText = when (state.status) {
            VpnStatus.CONNECTED -> getString(R.string.status_connected)
            VpnStatus.CONNECTING -> getString(R.string.status_connecting)
            VpnStatus.ERROR -> getString(R.string.status_error)
            VpnStatus.DISCONNECTED -> getString(R.string.status_disconnected)
        }

        val toggleLabel = if (state.isActive) {
            getString(R.string.action_disconnect)
        } else {
            getString(R.string.action_connect)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.floating_notif_title))
            .setContentText(statusText)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(R.drawable.ic_notification, toggleLabel, toggleIntent)
            .addAction(R.drawable.ic_notification, getString(R.string.floating_notif_hide), hideIntent)
            .build()
    }

    private fun enterForeground(state: VpnState) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(state), type)
    }

    private fun updateNotification(state: VpnState) {
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        getSystemService<NotificationManager>()?.notify(NOTIFICATION_ID, buildNotification(state))
    }

    companion object {
        private const val TAG = "FloatingButtonService"

        private const val CHANNEL_ID = "floating_button"
        private const val NOTIFICATION_ID = 1002

        private const val ACTION_START = "tech.xvanturing.freeproxy.action.FLOATING_START"
        private const val ACTION_STOP = "tech.xvanturing.freeproxy.action.FLOATING_STOP"
        private const val ACTION_HIDE = "tech.xvanturing.freeproxy.action.FLOATING_HIDE"
        private const val ACTION_TOGGLE = "tech.xvanturing.freeproxy.action.FLOATING_TOGGLE"

        private const val BUTTON_SIZE_DP = 56f
        private const val CONTAINER_SIZE_DP = 68f
        private const val ICON_SIZE_DP = 26f
        private const val STROKE_WIDTH_DP = 2f
        private const val EDGE_MARGIN_DP = 16f
        private const val TOP_BOUND_DP = 36f
        private const val BOTTOM_BOUND_DP = 56f
        private const val LONG_PRESS_TIMEOUT_MS = 550L

        private val COLOR_DISCONNECTED_FILL = Color.argb(218, 92, 108, 98)
        private val COLOR_DISCONNECTED_STROKE = Color.argb(235, 214, 224, 217)
        private val COLOR_CONNECTED_FILL = Color.argb(238, 46, 158, 91)
        private val COLOR_CONNECTED_STROKE = Color.argb(245, 198, 247, 214)
        private val COLOR_CONNECTING_FILL = Color.argb(238, 224, 161, 38)
        private val COLOR_CONNECTING_STROKE = Color.argb(245, 255, 236, 186)
        private val COLOR_ERROR_FILL = Color.argb(238, 186, 26, 26)
        private val COLOR_ERROR_STROKE = Color.argb(245, 255, 218, 214)

        fun start(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, FloatingButtonService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatingButtonService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
