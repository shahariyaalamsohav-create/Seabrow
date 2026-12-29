package tech.xvanturing.freeproxy.hotreader

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import tech.xvanturing.freeproxy.AppContainer
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.ui.MainActivity
import kotlin.math.abs

data class HotReaderRuntimeStatus(
    val isPolling: Boolean = false,
    val isFloatingVisible: Boolean = false,
    val isCollapsed: Boolean = false,
    val remainingPollSeconds: Long = 0L,
    val isCheckingNow: Boolean = false,
)

object HotReaderStateHolder {
    private val _status = MutableStateFlow(HotReaderRuntimeStatus())
    val status: StateFlow<HotReaderRuntimeStatus> = _status.asStateFlow()

    internal fun update(transform: (HotReaderRuntimeStatus) -> HotReaderRuntimeStatus) {
        _status.value = transform(_status.value)
    }

    internal fun reset() {
        _status.value = HotReaderRuntimeStatus()
    }
}

/**
 * Foreground service that:
 * 1. Polls saved Hot-Reader accounts every 3 seconds for up to 3 hours.
 * 2. Displays a collapsible, draggable floating OTP bar over other apps showing the latest
 *    email and verification code with one-tap copy for both.
 */
class HotReaderService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var windowManager: WindowManager
    private var touchSlop = 0

    private var pollingJob: Job? = null
    private var countdownJob: Job? = null
    private var accountsObserverJob: Job? = null
    private var pollDeadlineElapsedMs = 0L

    private var latestAccount: MailAccount? = null
    private var isCollapsed = false

    private var overlayRoot: FrameLayout? = null
    private var expandedBarView: LinearLayout? = null
    private var collapsedBubbleView: FrameLayout? = null
    private var emailTextView: TextView? = null
    private var otpBadgeContainer: LinearLayout? = null
    private var otpLockIcon: ImageView? = null
    private var otpTextView: TextView? = null
    private var bubbleDotView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var savedExpandedX = 0
    private var savedExpandedY = 0
    private var hasSavedPosition = false

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService()!!
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        ensureNotificationChannel()
        HotReaderAutoCopyManager.ensureStarted(this)
        observeAccounts()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_FLOATING -> {
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(
                        this,
                        getString(R.string.floating_permission_denied),
                        Toast.LENGTH_SHORT,
                    ).show()
                    stopIfIdle()
                    return START_NOT_STICKY
                }
                enterForeground()
                attachOverlayIfNeeded()
                HotReaderStateHolder.update { it.copy(isFloatingVisible = true) }
                // Auto-start 3-second polling if not already polling
                if (pollingJob?.isActive != true) {
                    startPollingLoop()
                }
                updateNotification()
                return START_STICKY
            }

            ACTION_STOP_FLOATING -> {
                detachOverlay()
                HotReaderStateHolder.update {
                    it.copy(isFloatingVisible = false, isCollapsed = false)
                }
                if (pollingJob?.isActive == true) {
                    updateNotification()
                    return START_STICKY
                }
                stopAllAndSelf()
                return START_NOT_STICKY
            }

            ACTION_START_POLLING -> {
                enterForeground()
                startPollingLoop()
                updateNotification()
                return START_STICKY
            }

            ACTION_PAUSE_POLLING -> {
                stopPollingLoop()
                if (overlayRoot != null) {
                    updateNotification()
                    return START_STICKY
                }
                stopAllAndSelf()
                return START_NOT_STICKY
            }

            ACTION_REFRESH_SINGLE -> {
                val accountId = intent.getStringExtra(EXTRA_ACCOUNT_ID)
                if (!accountId.isNullOrBlank()) {
                    serviceScope.launch {
                        refreshSingleAccount(accountId)
                    }
                }
                return if (overlayRoot != null || pollingJob?.isActive == true) {
                    START_STICKY
                } else {
                    START_NOT_STICKY
                }
            }

            ACTION_STOP_ALL -> {
                stopAllAndSelf()
                return START_NOT_STICKY
            }
        }

        if (overlayRoot != null || pollingJob?.isActive == true) {
            enterForeground()
            return START_STICKY
        }
        stopAllAndSelf()
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        clampOverlayIntoBounds()
    }

    override fun onDestroy() {
        stopPollingLoop()
        accountsObserverJob?.cancel()
        detachOverlay()
        HotReaderStateHolder.reset()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun observeAccounts() {
        accountsObserverJob?.cancel()
        accountsObserverJob = serviceScope.launch {
            AppContainer.hotReaderRepository.accounts.collect { list ->
                latestAccount = list.latestForFloatingBar()
                refreshOverlayContent()
                if (overlayRoot != null || pollingJob?.isActive == true) {
                    updateNotification()
                }
                if (list.isEmpty() && pollingJob?.isActive == true) {
                    // Nothing left to poll; pause polling cleanly (keep floating bar if open)
                    stopPollingLoop()
                    if (overlayRoot == null) {
                        stopAllAndSelf()
                    }
                }
            }
        }
    }

    private fun startPollingLoop() {
        stopPollingLoop()
        pollDeadlineElapsedMs = SystemClock.elapsedRealtime() + MAX_POLL_DURATION_MS
        HotReaderStateHolder.update {
            it.copy(
                isPolling = true,
                remainingPollSeconds = MAX_POLL_DURATION_MS / 1000L,
            )
        }

        countdownJob = serviceScope.launch {
            while (isActive) {
                val remainingMs = (pollDeadlineElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                HotReaderStateHolder.update {
                    it.copy(remainingPollSeconds = (remainingMs + 999L) / 1000L)
                }
                if (remainingMs <= 0L) break
                delay(1_000L)
            }
        }

        pollingJob = serviceScope.launch {
            while (isActive && SystemClock.elapsedRealtime() < pollDeadlineElapsedMs) {
                val accounts = AppContainer.hotReaderRepository.snapshotAccounts()
                if (accounts.isNotEmpty()) {
                    HotReaderStateHolder.update { it.copy(isCheckingNow = true) }
                    try {
                        pollAllAccounts(accounts)
                    } catch (e: Exception) {
                        Log.w(TAG, "Poll cycle error: ${e.message}")
                    } finally {
                        HotReaderStateHolder.update { it.copy(isCheckingNow = false) }
                    }
                }
                val remaining = pollDeadlineElapsedMs - SystemClock.elapsedRealtime()
                if (remaining <= 0L) break
                delay(minOf(POLL_INTERVAL_MS, remaining))
            }

            // Reached 3-hour limit or cancelled
            stopPollingLoop()
            if (overlayRoot != null) {
                updateNotification()
            } else {
                stopAllAndSelf()
            }
        }
    }

    private suspend fun pollAllAccounts(accounts: List<MailAccount>) =
        coroutineScope {
            val semaphore = Semaphore(MAX_CONCURRENT_REQUESTS)
            accounts.map { account ->
                async(Dispatchers.IO) {
                    val result = semaphore.withPermit {
                        HotReaderApiClient.fetchCode(account)
                    }
                    AppContainer.hotReaderRepository.updateAccountResults(mapOf(account.id to result))
                }
            }.awaitAll()
        }

    private suspend fun refreshSingleAccount(accountId: String) {
        val account = AppContainer.hotReaderRepository.snapshotAccounts()
            .firstOrNull { it.id == accountId } ?: return
        HotReaderStateHolder.update { it.copy(isCheckingNow = true) }
        try {
            val result = HotReaderApiClient.fetchCode(account)
            AppContainer.hotReaderRepository.updateAccountResults(mapOf(account.id to result))
        } finally {
            HotReaderStateHolder.update { it.copy(isCheckingNow = false) }
        }
    }

    private fun stopPollingLoop() {
        pollingJob?.cancel()
        pollingJob = null
        countdownJob?.cancel()
        countdownJob = null
        pollDeadlineElapsedMs = 0L
        HotReaderStateHolder.update {
            it.copy(
                isPolling = false,
                remainingPollSeconds = 0L,
                isCheckingNow = false,
            )
        }
    }

    private fun stopIfIdle() {
        if (overlayRoot == null && pollingJob?.isActive != true) {
            stopAllAndSelf()
        }
    }

    private fun stopAllAndSelf() {
        stopPollingLoop()
        detachOverlay()
        HotReaderStateHolder.reset()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // -------------------------------------------------------------------------
    // Floating Bar Overlay (Expanded Pill + Collapsed Bubble)
    // -------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private fun attachOverlayIfNeeded() {
        if (overlayRoot != null) {
            refreshOverlayContent()
            return
        }

        val density = resources.displayMetrics.density
        val (screenW, screenH) = screenSize()

        val root = FrameLayout(this)

        // 1) Expanded Pill Bar (matching Image 3 with FreeProxy emerald-dark palette)
        val barWidthPx = minOf(
            (screenW - 24f * density).toInt(),
            (368f * density).toInt(),
        ).coerceAtLeast((260f * density).toInt())
        val barHeightPx = (52f * density).toInt()

        val expandedBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            elevation = 10f * density
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 26f * density
                setColor(COLOR_BAR_BG)
                setStroke((1.2f * density).toInt().coerceAtLeast(1), COLOR_BAR_STROKE)
            }
            setPadding((6f * density).toInt(), (4f * density).toInt(), (6f * density).toInt(), (4f * density).toInt())
        }

        val dragHandle = FrameLayout(this).apply {
            contentDescription = getString(R.string.hot_reader_floating_drag_cd)
        }
        val dragIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_hot_reader_drag)
            setColorFilter(COLOR_ICON_MUTED)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        dragHandle.addView(
            dragIcon,
            FrameLayout.LayoutParams((20f * density).toInt(), (20f * density).toInt(), Gravity.CENTER),
        )
        expandedBar.addView(
            dragHandle,
            LinearLayout.LayoutParams((40f * density).toInt(), (44f * density).toInt()),
        )

        val emailTv = TextView(this).apply {
            setTextColor(COLOR_TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding((2f * density).toInt(), 0, (6f * density).toInt(), 0)
            isClickable = true
            contentDescription = getString(R.string.hot_reader_copy_email)
        }
        emailTv.setOnClickListener { view ->
            val account = latestAccount ?: return@setOnClickListener
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            copyToClipboard("Hot-Reader Email", account.email)
            Toast.makeText(
                this,
                getString(R.string.hot_reader_copied_email),
                Toast.LENGTH_SHORT,
            ).show()
        }
        expandedBar.addView(
            emailTv,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
        )

        val otpContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            setPadding(
                (10f * density).toInt(),
                (6f * density).toInt(),
                (12f * density).toInt(),
                (6f * density).toInt(),
            )
            contentDescription = getString(R.string.hot_reader_copy_code)
        }
        val lockView = ImageView(this).apply {
            setImageResource(R.drawable.ic_hot_reader_lock)
            setColorFilter(COLOR_LOCK_AMBER)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        otpContainer.addView(
            lockView,
            LinearLayout.LayoutParams((14f * density).toInt(), (14f * density).toInt()).apply {
                marginEnd = (5f * density).toInt()
            },
        )
        val otpTv = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        otpContainer.addView(
            otpTv,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        otpContainer.setOnClickListener { view ->
            val code = latestAccount?.lastCode.orEmpty()
            if (code.isBlank()) {
                Toast.makeText(
                    this,
                    getString(R.string.hot_reader_no_code_yet),
                    Toast.LENGTH_SHORT,
                ).show()
                return@setOnClickListener
            }
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            copyToClipboard("Hot-Reader OTP", code)
            Toast.makeText(
                this,
                getString(R.string.hot_reader_copied_code, code),
                Toast.LENGTH_SHORT,
            ).show()
        }
        expandedBar.addView(
            otpContainer,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (36f * density).toInt(),
            ).apply {
                marginEnd = (2f * density).toInt()
            },
        )

        val collapseButton = FrameLayout(this).apply {
            isClickable = true
            contentDescription = getString(R.string.hot_reader_floating_collapse_cd)
        }
        val chevronIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_hot_reader_chevron_down)
            setColorFilter(COLOR_ICON_MUTED)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        collapseButton.addView(
            chevronIcon,
            FrameLayout.LayoutParams((20f * density).toInt(), (20f * density).toInt(), Gravity.CENTER),
        )
        collapseButton.setOnClickListener { view ->
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            setCollapsed(true)
        }
        expandedBar.addView(
            collapseButton,
            LinearLayout.LayoutParams((36f * density).toInt(), (44f * density).toInt()),
        )

        // 2) Collapsed Bubble (matching Image 4 with FreeProxy dark-emerald styling)
        val bubbleSizePx = (52f * density).toInt()
        val bubble = FrameLayout(this).apply {
            elevation = 10f * density
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_BAR_BG)
                setStroke((1.5f * density).toInt().coerceAtLeast(2), COLOR_BAR_STROKE)
            }
            contentDescription = getString(R.string.hot_reader_floating_expand_cd)
            visibility = View.GONE
        }
        val bubbleIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_hot_reader_drag)
            setColorFilter(COLOR_TEXT_PRIMARY)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        bubble.addView(
            bubbleIcon,
            FrameLayout.LayoutParams((22f * density).toInt(), (22f * density).toInt(), Gravity.CENTER),
        )
        val dot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_OTP_ACCENT)
                setStroke((1.5f * density).toInt().coerceAtLeast(1), COLOR_BAR_BG)
            }
            visibility = View.GONE
        }
        bubble.addView(
            dot,
            FrameLayout.LayoutParams(
                (11f * density).toInt(),
                (11f * density).toInt(),
                Gravity.TOP or Gravity.END,
            ).apply {
                topMargin = (6f * density).toInt()
                marginEnd = (6f * density).toInt()
            },
        )

        root.addView(expandedBar, FrameLayout.LayoutParams(barWidthPx, barHeightPx))
        root.addView(bubble, FrameLayout.LayoutParams(bubbleSizePx, bubbleSizePx))

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val initialXPos = if (hasSavedPosition) {
            savedExpandedX
        } else {
            ((screenW - barWidthPx) / 2).coerceAtLeast(0)
        }
        val initialYPos = if (hasSavedPosition) {
            savedExpandedY
        } else {
            (screenH * 0.44f).toInt()
        }

        val params = WindowManager.LayoutParams(
            barWidthPx,
            barHeightPx,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialXPos
            y = initialYPos
        }

        // Attach drag + tap-to-collapse listener to expanded bar drag handle
        attachDragTouchListener(
            touchTarget = dragHandle,
            root = root,
            params = params,
            onTap = {
                dragHandle.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                setCollapsed(true)
            },
        )

        // Attach drag + tap-to-expand listener to collapsed bubble
        attachDragTouchListener(
            touchTarget = bubble,
            root = root,
            params = params,
            onTap = {
                bubble.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                setCollapsed(false)
            },
        )

        overlayRoot = root
        expandedBarView = expandedBar
        collapsedBubbleView = bubble
        emailTextView = emailTv
        otpBadgeContainer = otpContainer
        otpLockIcon = lockView
        otpTextView = otpTv
        bubbleDotView = dot
        layoutParams = params
        isCollapsed = false

        refreshOverlayContent()

        runCatching {
            windowManager.addView(root, params)
        }.onFailure { error ->
            Log.e(TAG, "Failed to add Hot-Reader floating overlay: ${error.message}")
            detachOverlay()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragTouchListener(
        touchTarget: View,
        root: View,
        params: WindowManager.LayoutParams,
        onTap: (() -> Unit)?,
    ) {
        var startX = 0
        var startY = 0
        var startTouchX = 0f
        var startTouchY = 0f
        var dragging = false

        touchTarget.setOnTouchListener { _, event ->
            val density = resources.displayMetrics.density
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    startTouchX = event.rawX
                    startTouchY = event.rawY
                    dragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - startTouchX).toInt()
                    val dy = (event.rawY - startTouchY).toInt()
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                    }
                    if (dragging) {
                        val (w, h) = screenSize()
                        val minY = (TOP_BOUND_DP * density).toInt()
                        val maxY = (h - params.height - (BOTTOM_BOUND_DP * density).toInt())
                            .coerceAtLeast(minY)
                        params.x = (startX + dx).coerceIn(0, (w - params.width).coerceAtLeast(0))
                        params.y = (startY + dy).coerceIn(minY, maxY)
                        savedExpandedX = params.x
                        savedExpandedY = params.y
                        hasSavedPosition = true
                        runCatching { windowManager.updateViewLayout(root, params) }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        onTap?.invoke()
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun setCollapsed(collapse: Boolean) {
        val root = overlayRoot ?: return
        val params = layoutParams ?: return
        val expanded = expandedBarView ?: return
        val bubble = collapsedBubbleView ?: return
        val density = resources.displayMetrics.density
        val (screenW, screenH) = screenSize()

        isCollapsed = collapse
        HotReaderStateHolder.update { it.copy(isCollapsed = collapse) }

        if (collapse) {
            val bubbleSizePx = (52f * density).toInt()
            expanded.visibility = View.GONE
            bubble.visibility = View.VISIBLE
            params.width = bubbleSizePx
            params.height = bubbleSizePx
            params.x = params.x.coerceIn((8f * density).toInt(), (screenW - bubbleSizePx).coerceAtLeast(0))
        } else {
            val barWidthPx = minOf(
                (screenW - 24f * density).toInt(),
                (368f * density).toInt(),
            ).coerceAtLeast((260f * density).toInt())
            val barHeightPx = (52f * density).toInt()
            bubble.visibility = View.GONE
            expanded.visibility = View.VISIBLE
            params.width = barWidthPx
            params.height = barHeightPx
            params.x = ((screenW - barWidthPx) / 2).coerceAtLeast(0)
        }

        val minY = (TOP_BOUND_DP * density).toInt()
        val maxY = (screenH - params.height - (BOTTOM_BOUND_DP * density).toInt()).coerceAtLeast(minY)
        params.y = params.y.coerceIn(minY, maxY)
        savedExpandedX = params.x
        savedExpandedY = params.y
        hasSavedPosition = true
        runCatching { windowManager.updateViewLayout(root, params) }
    }

    private fun refreshOverlayContent() {
        val emailTv = emailTextView ?: return
        val otpContainer = otpBadgeContainer ?: return
        val lockView = otpLockIcon ?: return
        val otpTv = otpTextView ?: return
        val dot = bubbleDotView ?: return
        val density = resources.displayMetrics.density

        val account = latestAccount
        if (account == null) {
            emailTv.text = getString(R.string.hot_reader_floating_empty)
            otpTv.text = getString(R.string.hot_reader_waiting_short)
            otpTv.setTextColor(COLOR_TEXT_MUTED)
            lockView.visibility = View.GONE
            otpContainer.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * density
                setColor(COLOR_OTP_WAITING_BG)
                setStroke((1f * density).toInt().coerceAtLeast(1), COLOR_BAR_STROKE)
            }
            dot.visibility = View.GONE
            return
        }

        emailTv.text = account.email
        val code = account.lastCode
        if (code.isNotBlank()) {
            otpTv.text = getString(R.string.hot_reader_floating_otp_fmt, code)
            otpTv.setTextColor(COLOR_OTP_TEXT)
            lockView.visibility = View.VISIBLE
            otpContainer.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * density
                setColor(COLOR_OTP_BG)
                setStroke((1f * density).toInt().coerceAtLeast(1), COLOR_OTP_STROKE)
            }
            dot.visibility = View.VISIBLE
        } else {
            otpTv.text = getString(R.string.hot_reader_waiting_short)
            otpTv.setTextColor(COLOR_TEXT_MUTED)
            lockView.visibility = View.GONE
            otpContainer.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * density
                setColor(COLOR_OTP_WAITING_BG)
                setStroke((1f * density).toInt().coerceAtLeast(1), COLOR_BAR_STROKE)
            }
            dot.visibility = View.GONE
        }
    }

    private fun clampOverlayIntoBounds() {
        val root = overlayRoot ?: return
        val params = layoutParams ?: return
        val density = resources.displayMetrics.density
        val (w, h) = screenSize()
        if (!isCollapsed) {
            val barWidthPx = minOf(
                (w - 24f * density).toInt(),
                (368f * density).toInt(),
            ).coerceAtLeast((260f * density).toInt())
            params.width = barWidthPx
            expandedBarView?.layoutParams?.width = barWidthPx
        }
        val minY = (TOP_BOUND_DP * density).toInt()
        val maxY = (h - params.height - (BOTTOM_BOUND_DP * density).toInt()).coerceAtLeast(minY)
        params.x = params.x.coerceIn(0, (w - params.width).coerceAtLeast(0))
        params.y = params.y.coerceIn(minY, maxY)
        runCatching { windowManager.updateViewLayout(root, params) }
    }

    private fun detachOverlay() {
        val view = overlayRoot ?: return
        overlayRoot = null
        expandedBarView = null
        collapsedBubbleView = null
        emailTextView = null
        otpBadgeContainer = null
        otpLockIcon = null
        otpTextView = null
        bubbleDotView = null
        layoutParams = null
        runCatching { windowManager.removeView(view) }
    }

    private fun copyToClipboard(label: String, text: String) {
        val clipboard = getSystemService<ClipboardManager>() ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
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

    // -------------------------------------------------------------------------
    // Foreground Notification
    // -------------------------------------------------------------------------

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService<NotificationManager>() ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.hot_reader_notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.hot_reader_notif_channel_desc)
            setShowBadge(false)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            51,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(MainActivity.EXTRA_OPEN_HOT_READER, true)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val stopIntent = PendingIntent.getService(
            this,
            52,
            Intent(this, HotReaderService::class.java).setAction(ACTION_STOP_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val latest = latestAccount
        val statusText = when {
            latest != null && latest.lastCode.isNotBlank() ->
                "${latest.email} · OTP: ${latest.lastCode}"

            pollingJob?.isActive == true ->
                getString(R.string.hot_reader_notif_polling)

            else ->
                getString(R.string.hot_reader_notif_floating)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.hot_reader_title))
            .setContentText(statusText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(R.drawable.ic_notification, getString(R.string.hot_reader_stop_all), stopIntent)
            .build()
    }

    private fun enterForeground() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
    }

    private fun updateNotification() {
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        getSystemService<NotificationManager>()?.notify(NOTIFICATION_ID, buildNotification())
    }

    companion object {
        private const val TAG = "HotReaderService"
        private const val CHANNEL_ID = "hot_reader"
        private const val NOTIFICATION_ID = 1005

        const val POLL_INTERVAL_MS = 3_000L
        const val MAX_POLL_DURATION_MS = 3L * 60L * 60L * 1000L // 3 hours
        private const val MAX_CONCURRENT_REQUESTS = 5

        private const val TOP_BOUND_DP = 32f
        private const val BOTTOM_BOUND_DP = 56f

        private const val ACTION_START_FLOATING = "tech.xvanturing.freeproxy.action.HOT_READER_START_FLOATING"
        private const val ACTION_STOP_FLOATING = "tech.xvanturing.freeproxy.action.HOT_READER_STOP_FLOATING"
        private const val ACTION_START_POLLING = "tech.xvanturing.freeproxy.action.HOT_READER_START_POLLING"
        private const val ACTION_PAUSE_POLLING = "tech.xvanturing.freeproxy.action.HOT_READER_PAUSE_POLLING"
        private const val ACTION_REFRESH_SINGLE = "tech.xvanturing.freeproxy.action.HOT_READER_REFRESH_SINGLE"
        private const val ACTION_STOP_ALL = "tech.xvanturing.freeproxy.action.HOT_READER_STOP_ALL"
        private const val EXTRA_ACCOUNT_ID = "extra_account_id"

        // FreeProxy emerald-dark floating palette
        private val COLOR_BAR_BG = Color.argb(238, 15, 22, 18)
        private val COLOR_BAR_STROKE = Color.argb(215, 68, 96, 78)
        private val COLOR_TEXT_PRIMARY = Color.argb(245, 229, 237, 231)
        private val COLOR_TEXT_MUTED = Color.argb(200, 168, 184, 173)
        private val COLOR_ICON_MUTED = Color.argb(215, 192, 206, 196)
        private val COLOR_OTP_BG = Color.argb(235, 14, 70, 41)
        private val COLOR_OTP_STROKE = Color.argb(235, 46, 158, 91)
        private val COLOR_OTP_TEXT = Color.argb(255, 166, 242, 192)
        private val COLOR_OTP_ACCENT = Color.argb(255, 46, 158, 91)
        private val COLOR_OTP_WAITING_BG = Color.argb(210, 32, 44, 37)
        private val COLOR_LOCK_AMBER = Color.argb(255, 224, 161, 38)

        fun startFloating(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, HotReaderService::class.java).setAction(ACTION_START_FLOATING)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopFloating(context: Context) {
            val intent = Intent(context, HotReaderService::class.java).setAction(ACTION_STOP_FLOATING)
            context.startService(intent)
        }

        fun startPolling(context: Context) {
            val intent = Intent(context, HotReaderService::class.java).setAction(ACTION_START_POLLING)
            ContextCompat.startForegroundService(context, intent)
        }

        fun pausePolling(context: Context) {
            val intent = Intent(context, HotReaderService::class.java).setAction(ACTION_PAUSE_POLLING)
            context.startService(intent)
        }

        fun refreshSingle(context: Context, accountId: String) {
            val intent = Intent(context, HotReaderService::class.java)
                .setAction(ACTION_REFRESH_SINGLE)
                .putExtra(EXTRA_ACCOUNT_ID, accountId)
            context.startService(intent)
        }
    }
}
