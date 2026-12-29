package tech.xvanturing.freeproxy.vpn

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
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.xvanturing.freeproxy.AppContainer
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.data.model.AutoClickerProfile
import tech.xvanturing.freeproxy.data.model.SavedClickTarget
import tech.xvanturing.freeproxy.ui.MainActivity
import kotlin.math.abs

private enum class DelayUnit(val labelRes: Int, val multiplierMs: Long) {
    MILLISECONDS(R.string.clicker_unit_milliseconds, 1L),
    SECONDS(R.string.clicker_unit_seconds, 1_000L),
    MINUTES(R.string.clicker_unit_minutes, 60_000L),
    ;

    companion object {
        fun fromNameOrDefault(name: String): DelayUnit =
            entries.firstOrNull { it.name == name } ?: MILLISECONDS
    }
}

/**
 * Floating Auto Clicker overlay service:
 *  - Vertical dark pill control bar (Play/Stop, Profile picker, + target, - target, Auto Loop,
 *    next-loop +/-1s shift, Settings, Drag/Minimize handle)
 *  - Tap the bottom drag handle to minimize the bar and hide all clicker targets (tap again to expand)
 *  - Draggable numbered circular target markers (1, 2, ...); tap any target to edit its individual delay
 *  - Per-profile target persistence (`Profile 1`, `Profile 2`, …) synced with Firebase signals
 */
class AutoClickerOverlayService : Service() {

    private data class TargetPalette(
        val ring: Int,
        val ringActive: Int,
        val fill: Int,
        val fillActive: Int,
        val dot: Int,
        val number: Int,
        val badgeBg: Int,
        val badgeStroke: Int,
        val badgeText: Int,
    )

    private data class TargetHolder(
        val profileId: String,
        val profileNumber: Int,
        val profileBadge: String,
        val id: Int,
        val root: FrameLayout,
        val ringView: View,
        val params: WindowManager.LayoutParams,
        var delayValue: Long = DEFAULT_DELAY_VALUE,
        var delayUnit: DelayUnit = DelayUnit.MILLISECONDS,
        var lastCenterX: Float = 0f,
        var lastCenterY: Float = 0f,
    ) {
        val delayMs: Long
            get() = (delayValue * delayUnit.multiplierMs).coerceAtLeast(MIN_DELAY_MS)
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private var touchSlop = 0

    private var barView: LinearLayout? = null
    private var barParams: WindowManager.LayoutParams? = null
    private var playStopIcon: ImageView? = null
    private var profilesBarContainer: LinearLayout? = null
    private var loopIcon: ImageView? = null
    private var shiftLabel: TextView? = null
    private var dragHandleView: ImageView? = null
    private var delayDialogView: View? = null
    private var profileDialogView: View? = null
    private val collapsibleBarItems = mutableListOf<View>()

    private var currentShiftSeconds = 0
    private var currentAutoLoopEnabled = true
    private var isMinimized = false
    private var isClickingActive = false

    private var activeProfileId: String = "profile1"
    private var activeProfileNumber: Int = 1
    private var activeProfileBadge: String = "P1"
    private var loadedProfiles: List<AutoClickerProfile> = emptyList()
    private var currentRunningProfileIds: Set<String> = emptySet()
    private val syncedProfileIds = mutableSetOf<String>()
    private var isLoadingProfileTargets = false
    private var lastPresetReloadVersion = AutoClickerStateHolder.presetReloadVersion.value

    private val targets = mutableListOf<TargetHolder>()

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService()!!
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopOverlayAndSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            Log.w(TAG, "Overlay permission missing; stopping AutoClickerOverlayService")
            stopOverlayAndSelf()
            return START_NOT_STICKY
        }

        enterForeground()
        if (barView == null) {
            attachControlBar()
            observeRuntimeState()
        }
        AutoClickerStateHolder.setOverlayShowing(true)
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        clampAllViews()
    }

    override fun onDestroy() {
        detachAll()
        AutoClickerStateHolder.setOverlayShowing(false)
        AutoClickerStateHolder.setMinimized(false)
        AutoClickerStateHolder.updateTargetsByProfile(emptyMap(), activeProfileId)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("ClickableViewAccessibility")
    private fun attachControlBar() {
        val d = resources.displayMetrics.density
        val barWidthPx = (BAR_WIDTH_DP * d).toInt()
        val btnSizePx = (BTN_SIZE_DP * d).toInt()
        val iconSizePx = (ICON_SIZE_DP * d).toInt()
        val padPx = (6 * d).toInt()

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, padPx, 0, padPx)
            elevation = 10f * d
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * d
                setColor(COLOR_BAR_BG)
                setStroke((1f * d).toInt().coerceAtLeast(1), COLOR_BAR_STROKE)
            }
        }

        fun makeIconButton(iconRes: Int, contentDesc: String, onClick: () -> Unit): ImageView {
            return ImageView(this).apply {
                setImageResource(iconRes)
                contentDescription = contentDesc
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                val inset = ((btnSizePx - iconSizePx) / 2).coerceAtLeast(0)
                setPadding(inset, inset, inset, inset)
                isClickable = true
                isFocusable = false
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onClick()
                }
            }
        }

        val playBtn = makeIconButton(
            iconRes = R.drawable.ic_clicker_play,
            contentDesc = getString(R.string.timer_action_start),
        ) {
            handlePlayStopToggle()
        }
        playStopIcon = playBtn

        // Inline P1 / P2 profile pills right on the bar (tap to pick for +/- without modal switching;
        // long-press to manage/add extra profiles; live dot shows each concurrently running profile)
        val profilesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        profilesBarContainer = profilesContainer
        rebuildProfileBarPills()

        val addBtn = makeIconButton(
            iconRes = R.drawable.ic_clicker_add,
            contentDesc = getString(R.string.clicker_add_target),
        ) {
            addTarget()
        }

        val removeBtn = makeIconButton(
            iconRes = R.drawable.ic_clicker_remove,
            contentDesc = getString(R.string.clicker_remove_target),
        ) {
            removeLastTarget()
        }

        val loopBtn = makeIconButton(
            iconRes = R.drawable.ic_clicker_loop,
            contentDesc = getString(R.string.clicker_auto_loop_title),
        ) {
            toggleAutoLoop()
        }
        loopIcon = loopBtn
        updateLoopButtonStyle()

        // Compact next-loop shift (+/- 1s) pill directly inside the vertical bar
        val shiftBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((3 * d).toInt(), (4 * d).toInt(), (3 * d).toInt(), (4 * d).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * d
                setColor(COLOR_SHIFT_BG)
                setStroke((1f * d).toInt().coerceAtLeast(1), COLOR_SHIFT_STROKE)
            }
        }

        val plusShiftBtn = TextView(this).apply {
            text = "+"
            setTextColor(COLOR_SHIFT_ACCENT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = getString(R.string.clicker_shift_plus_cd)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                adjustNextLoopShift(+1)
            }
        }

        val shiftText = TextView(this).apply {
            text = formatShiftCompact(currentShiftSeconds)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
        }
        shiftLabel = shiftText

        val minusShiftBtn = TextView(this).apply {
            text = "−"
            setTextColor(COLOR_SHIFT_ACCENT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = getString(R.string.clicker_shift_minus_cd)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                adjustNextLoopShift(-1)
            }
        }

        val shiftBtnHeight = (24 * d).toInt()
        shiftBox.addView(plusShiftBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, shiftBtnHeight))
        shiftBox.addView(shiftText, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        shiftBox.addView(minusShiftBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, shiftBtnHeight))

        val settingsBtn = makeIconButton(
            iconRes = R.drawable.ic_clicker_settings,
            contentDesc = getString(R.string.clicker_open_settings),
        ) {
            openTimerSettings()
        }

        val dragHandle = ImageView(this).apply {
            setImageResource(R.drawable.ic_clicker_drag)
            contentDescription = getString(R.string.clicker_minimize_cd)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val inset = ((btnSizePx - iconSizePx) / 2).coerceAtLeast(0)
            setPadding(inset, inset, inset, inset)
        }
        dragHandleView = dragHandle

        val btnLp = LinearLayout.LayoutParams(btnSizePx, btnSizePx)
        val profilesLp = LinearLayout.LayoutParams(
            (barWidthPx - 8 * d).toInt(),
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = (2 * d).toInt()
            bottomMargin = (3 * d).toInt()
        }
        val shiftLp = LinearLayout.LayoutParams((barWidthPx - 10 * d).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = (3 * d).toInt()
            bottomMargin = (3 * d).toInt()
        }

        collapsibleBarItems.clear()
        collapsibleBarItems.addAll(
            listOf(playBtn, profilesContainer, addBtn, removeBtn, loopBtn, shiftBox, settingsBtn),
        )

        bar.addView(playBtn, btnLp)
        bar.addView(profilesContainer, profilesLp)
        bar.addView(addBtn, btnLp)
        bar.addView(removeBtn, btnLp)
        bar.addView(loopBtn, btnLp)
        bar.addView(shiftBox, shiftLp)
        bar.addView(settingsBtn, btnLp)
        bar.addView(dragHandle, btnLp)

        val (_, screenH) = screenSize()
        val params = createOverlayParams(
            width = barWidthPx,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            x = (10 * d).toInt(),
            y = (screenH * 0.22f).toInt(),
            touchable = true,
        )

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        dragHandle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        moved = true
                    }
                    if (moved) {
                        val (w, h) = screenSize()
                        val minBottom = if (isMinimized) (64 * d).toInt() else (120 * d).toInt()
                        params.x = (startX + dx).coerceIn(0, (w - barWidthPx).coerceAtLeast(0))
                        params.y = (startY + dy).coerceIn((24 * d).toInt(), (h - minBottom).coerceAtLeast(24))
                        runCatching { windowManager.updateViewLayout(bar, params) }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        setMinimized(!isMinimized)
                    }
                    true
                }

                else -> false
            }
        }

        barView = bar
        barParams = params

        runCatching {
            windowManager.addView(bar, params)
        }.onFailure { e ->
            Log.e(TAG, "Failed to add AutoClicker bar: ${e.message}")
            barView = null
            barParams = null
            stopOverlayAndSelf()
        }
    }

    private fun setMinimized(minimized: Boolean) {
        if (isMinimized == minimized) return
        if (minimized) {
            // Snapshot exact visible coordinates for all profiles right before hiding targets
            syncTargetCoordinates(persistAll = true)
            dismissDelayDialog()
            dismissProfileDialog()
        }

        isMinimized = minimized
        AutoClickerStateHolder.setMinimized(minimized)

        val d = resources.displayMetrics.density
        collapsibleBarItems.forEach { item ->
            item.visibility = if (minimized) View.GONE else View.VISIBLE
        }

        barView?.let { bar ->
            val vPad = if (minimized) (4 * d).toInt() else (6 * d).toInt()
            bar.setPadding(0, vPad, 0, vPad)
            bar.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = if (minimized) 26f * d else 18f * d
                setColor(COLOR_BAR_BG)
                setStroke(
                    (1.2f * d).toInt().coerceAtLeast(1),
                    if (minimized && isClickingActive) COLOR_PROFILE_STROKE else COLOR_BAR_STROKE,
                )
            }
        }

        dragHandleView?.let { handle ->
            handle.contentDescription = getString(
                if (minimized) R.string.clicker_expand_cd else R.string.clicker_minimize_cd,
            )
            if (minimized) {
                handle.setColorFilter(if (isClickingActive) COLOR_PROFILE_TEXT else Color.WHITE)
            } else {
                handle.clearColorFilter()
            }
        }

        // Hide/show all clicker targets and make hidden targets non-touchable so they never block taps
        targets.forEach { holder ->
            holder.root.visibility = if (minimized) View.GONE else View.VISIBLE
            updateTargetWindowFlags(holder)
        }

        barView?.let { bar ->
            barParams?.let { params ->
                val (w, h) = screenSize()
                val minBottom = if (minimized) (64 * d).toInt() else (120 * d).toInt()
                params.x = params.x.coerceIn(0, (w - params.width).coerceAtLeast(0))
                params.y = params.y.coerceIn((24 * d).toInt(), (h - minBottom).coerceAtLeast(24))
                runCatching { windowManager.updateViewLayout(bar, params) }
            }
        }
    }

    private fun updateTargetWindowFlags(holder: TargetHolder) {
        val nonTouchable = isMinimized || isClickingActive
        val newFlags = if (nonTouchable) {
            BASE_OVERLAY_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            BASE_OVERLAY_FLAGS
        }
        if (holder.params.flags != newFlags) {
            holder.params.flags = newFlags
            runCatching { windowManager.updateViewLayout(holder.root, holder.params) }
        }
    }

    private fun addTarget(
        saved: SavedClickTarget? = null,
        persistImmediately: Boolean = true,
    ) {
        addTargetForProfile(
            profileId = activeProfileId,
            profileNumber = activeProfileNumber,
            profileBadge = activeProfileBadge,
            saved = saved,
            persistImmediately = persistImmediately,
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addTargetForProfile(
        profileId: String,
        profileNumber: Int,
        profileBadge: String,
        saved: SavedClickTarget? = null,
        persistImmediately: Boolean = true,
    ) {
        val profileTargets = targets.filter { it.profileId == profileId }
        if (profileTargets.size >= MAX_TARGETS) {
            if (saved == null) {
                Toast.makeText(
                    this,
                    getString(R.string.clicker_max_targets_toast, MAX_TARGETS),
                    Toast.LENGTH_SHORT,
                ).show()
            }
            return
        }
        val d = resources.displayMetrics.density
        val sizePx = (TARGET_SIZE_DP * d).toInt()
        val id = saved?.id ?: ((profileTargets.maxOfOrNull { it.id } ?: 0) + 1)
        val palette = profilePalette(profileNumber)

        val root = FrameLayout(this).apply {
            visibility = if (isMinimized) View.GONE else View.VISIBLE
            alpha = 1.0f
        }

        val ring = View(this).apply {
            background = createTargetRingDrawable(d, profileNumber, active = false)
        }
        root.addView(ring, FrameLayout.LayoutParams(sizePx, sizePx, Gravity.CENTER))

        val dotSizePx = (6 * d).toInt()
        val dot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.dot)
            }
        }
        root.addView(dot, FrameLayout.LayoutParams(dotSizePx, dotSizePx, Gravity.CENTER))

        val label = TextView(this).apply {
            text = id.toString()
            setTextColor(palette.number)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(0, 0, 0, (10 * d).toInt())
            setShadowLayer(3f * d, 0f, 1f * d, Color.argb(190, 0, 0, 0))
        }
        root.addView(
            label,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER,
            ),
        )

        val profileTag = TextView(this).apply {
            text = profileBadge
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            setPadding((5 * d).toInt(), (1 * d).toInt(), (5 * d).toInt(), (1 * d).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 7f * d
                setColor(palette.ring)
                setStroke((0.8f * d).toInt().coerceAtLeast(1), Color.argb(190, 255, 255, 255))
            }
        }
        root.addView(
            profileTag,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply {
                bottomMargin = (2 * d).toInt()
            },
        )

        val (screenW, screenH) = screenSize()
        val offsetStep = (26 * d).toInt()
        val offsetIndex = (id - 1) % 5
        val (profileOffsetX, profileOffsetY) = defaultProfileOffset(profileNumber, d)
        val initialX = if (saved != null) {
            (saved.x - sizePx / 2f).toInt().coerceIn(0, (screenW - sizePx).coerceAtLeast(0))
        } else {
            (screenW / 2 - sizePx / 2 + profileOffsetX + offsetIndex * (14 * d).toInt())
                .coerceIn(0, (screenW - sizePx).coerceAtLeast(0))
        }
        val initialY = if (saved != null) {
            (saved.y - sizePx / 2f).toInt().coerceIn(0, (screenH - sizePx).coerceAtLeast(0))
        } else {
            (screenH / 2 - sizePx / 2 + profileOffsetY + offsetIndex * offsetStep)
                .coerceIn((40 * d).toInt(), (screenH - sizePx - (40 * d).toInt()).coerceAtLeast(40))
        }

        val params = createOverlayParams(
            width = sizePx,
            height = sizePx,
            x = initialX,
            y = initialY,
            touchable = !isClickingActive && !isMinimized,
        )

        val holder = TargetHolder(
            profileId = profileId,
            profileNumber = profileNumber,
            profileBadge = profileBadge,
            id = id,
            root = root,
            ringView = ring,
            params = params,
            delayValue = saved?.delayValue ?: DEFAULT_DELAY_VALUE,
            delayUnit = saved?.let { DelayUnit.fromNameOrDefault(it.delayUnitName) }
                ?: DelayUnit.MILLISECONDS,
            lastCenterX = saved?.x ?: (initialX + sizePx / 2f),
            lastCenterY = saved?.y ?: (initialY + sizePx / 2f),
        )

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        root.setOnTouchListener { _, event ->
            if (isClickingActive || isMinimized) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    root.animate().scaleX(1.08f).scaleY(1.08f).setDuration(80).start()
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        moved = true
                    }
                    if (moved) {
                        val (w, h) = screenSize()
                        params.x = (startX + dx).coerceIn(0, (w - sizePx).coerceAtLeast(0))
                        params.y = (startY + dy).coerceIn(0, (h - sizePx).coerceAtLeast(0))
                        runCatching { windowManager.updateViewLayout(root, params) }
                        syncTargetCoordinates()
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    root.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                    if (!moved) {
                        root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        showTargetDelayDialog(holder)
                    } else {
                        syncTargetCoordinates(persistProfileIds = setOf(holder.profileId))
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    root.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                    syncTargetCoordinates(persistProfileIds = setOf(holder.profileId))
                    true
                }

                else -> false
            }
        }

        runCatching {
            windowManager.addView(root, params)
            targets += holder
            if (persistImmediately) {
                root.post { syncTargetCoordinates(persistProfileIds = setOf(profileId)) }
            }
        }.onFailure { e ->
            Log.w(TAG, "Failed to add click target $profileBadge-$id: ${e.message}")
        }
    }

    private fun showTargetDelayDialog(holder: TargetHolder) {
        dismissDelayDialog()
        val d = resources.displayMetrics.density
        var selectedUnit = holder.delayUnit
        var dropdownExpanded = false

        val backdrop = FrameLayout(this).apply {
            setBackgroundColor(COLOR_DIALOG_BACKDROP)
            isClickable = true
            isFocusable = true
            setOnClickListener { dismissDelayDialog() }
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = (24 * d).toInt()
            val vPad = (20 * d).toInt()
            setPadding(hPad, vPad, hPad, (12 * d).toInt())
            elevation = 16f * d
            isClickable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8f * d
                setColor(COLOR_DIALOG_BG)
            }
        }

        // Top profile+target pill badge (e.g. P1 · 1 or P2 · 1)
        val palette = profilePalette(holder.profileNumber)
        val badge = TextView(this).apply {
            text = "${holder.profileBadge} · ${holder.id}"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding((14 * d).toInt(), (6 * d).toInt(), (14 * d).toInt(), (6 * d).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * d
                setColor(palette.ring)
            }
        }
        card.addView(
            badge,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        // Prompt label
        val prompt = TextView(this).apply {
            text = getString(R.string.clicker_target_delay_prompt)
            setTextColor(COLOR_DIALOG_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }
        card.addView(
            prompt,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = (16 * d).toInt()
            },
        )

        // Input + Unit selector row
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }

        val valueContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val valueInput = EditText(this).apply {
            setText(holder.delayValue.toString())
            setSelection(text.length)
            setTextColor(Color.WHITE)
            setHintTextColor(COLOR_DIALOG_HINT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            gravity = Gravity.CENTER_HORIZONTAL
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(6))
            background = null
            setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt())
        }
        val underline = View(this).apply {
            setBackgroundColor(COLOR_DIALOG_UNDERLINE)
        }
        valueContainer.addView(
            valueInput,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        valueContainer.addView(
            underline,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (1.2f * d).toInt().coerceAtLeast(1),
            ),
        )

        val unitText = TextView(this).apply {
            text = getString(selectedUnit.labelRes)
            setTextColor(COLOR_DIALOG_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            maxLines = 1
        }
        val arrowText = TextView(this).apply {
            text = "▾"
            setTextColor(COLOR_DIALOG_HINT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setPadding((10 * d).toInt(), 0, 0, 0)
        }
        val unitPickerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * d).toInt(), (8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt())
            isClickable = true
            addView(
                unitText,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(arrowText)
        }

        inputRow.addView(
            valueContainer,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.44f),
        )
        inputRow.addView(
            unitPickerRow,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.56f),
        )
        card.addView(
            inputRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = (20 * d).toInt()
            },
        )

        // Inline unit dropdown list (avoids Spinner sub-window BadTokenException on OEM overlays)
        val unitDropdown = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, (4 * d).toInt(), 0, (4 * d).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 8f * d
                setColor(COLOR_DIALOG_DROPDOWN_BG)
            }
        }

        DelayUnit.entries.forEach { unit ->
            val option = TextView(this).apply {
                text = getString(unit.labelRes)
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPadding((16 * d).toInt(), (11 * d).toInt(), (16 * d).toInt(), (11 * d).toInt())
                isClickable = true
                setOnClickListener {
                    selectedUnit = unit
                    unitText.text = getString(unit.labelRes)
                    dropdownExpanded = false
                    unitDropdown.visibility = View.GONE
                }
            }
            unitDropdown.addView(
                option,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        unitPickerRow.setOnClickListener {
            dropdownExpanded = !dropdownExpanded
            unitDropdown.visibility = if (dropdownExpanded) View.VISIBLE else View.GONE
        }

        card.addView(
            unitDropdown,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = (8 * d).toInt()
            },
        )

        // CANCEL / OK action row
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }

        val cancelBtn = TextView(this).apply {
            text = getString(R.string.cancel).uppercase()
            setTextColor(COLOR_DIALOG_ACTION)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = (48 * d).toInt()
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
            isClickable = true
            setOnClickListener { dismissDelayDialog() }
        }

        val okBtn = TextView(this).apply {
            text = getString(R.string.clicker_dialog_ok).uppercase()
            setTextColor(COLOR_DIALOG_ACTION)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = (48 * d).toInt()
            setPadding((20 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
            isClickable = true
            setOnClickListener {
                val parsed = valueInput.text.toString().trim().toLongOrNull() ?: holder.delayValue
                val minForUnit = if (selectedUnit == DelayUnit.MILLISECONDS) MIN_DELAY_MS else 1L
                holder.delayValue = parsed.coerceAtLeast(minForUnit)
                holder.delayUnit = selectedUnit
                syncTargetCoordinates(persistProfileIds = setOf(holder.profileId))
                dismissDelayDialog()
            }
        }

        actionsRow.addView(cancelBtn)
        actionsRow.addView(okBtn)
        card.addView(
            actionsRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = (24 * d).toInt()
            },
        )

        val (screenW, _) = screenSize()
        val cardWidth = minOf((336 * d).toInt(), (screenW - 40 * d).toInt().coerceAtLeast((240 * d).toInt()))
        backdrop.addView(
            card,
            FrameLayout.LayoutParams(cardWidth, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val dialogParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT,
        ).apply {
            dimAmount = 0.55f
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        runCatching {
            windowManager.addView(backdrop, dialogParams)
            delayDialogView = backdrop
        }.onFailure { e ->
            Log.w(TAG, "Failed to open target delay dialog: ${e.message}")
        }
    }

    private fun dismissDelayDialog() {
        val view = delayDialogView ?: return
        delayDialogView = null
        runCatching { windowManager.removeView(view) }
    }

    private fun showProfilePickerDialog() {
        dismissDelayDialog()
        dismissProfileDialog()
        serviceScope.launch {
            val profiles = withContext(Dispatchers.IO) {
                AppContainer.autoClickerProfileRepository.snapshotProfiles()
            }
            val currentId = activeProfileId
            val d = resources.displayMetrics.density

            val backdrop = FrameLayout(this@AutoClickerOverlayService).apply {
                setBackgroundColor(COLOR_DIALOG_BACKDROP)
                isClickable = true
                isFocusable = true
                setOnClickListener { dismissProfileDialog() }
            }

            val card = LinearLayout(this@AutoClickerOverlayService).apply {
                orientation = LinearLayout.VERTICAL
                val hPad = (20 * d).toInt()
                val vPad = (18 * d).toInt()
                setPadding(hPad, vPad, hPad, (12 * d).toInt())
                elevation = 16f * d
                isClickable = true
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 14f * d
                    setColor(COLOR_DIALOG_BG)
                }
            }

            val title = TextView(this@AutoClickerOverlayService).apply {
                text = getString(R.string.clicker_profiles_title)
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = Typeface.DEFAULT_BOLD
            }
            card.addView(title)

            val subtitle = TextView(this@AutoClickerOverlayService).apply {
                text = getString(R.string.clicker_profiles_subtitle)
                setTextColor(COLOR_DIALOG_HINT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            }
            card.addView(
                subtitle,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = (4 * d).toInt()
                    bottomMargin = (12 * d).toInt()
                },
            )

            val listContainer = LinearLayout(this@AutoClickerOverlayService).apply {
                orientation = LinearLayout.VERTICAL
            }

            profiles.forEach { profile ->
                val isSelected = profile.id == currentId
                val row = LinearLayout(this@AutoClickerOverlayService).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
                    isClickable = true
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 10f * d
                        setColor(if (isSelected) COLOR_PROFILE_ROW_ACTIVE_BG else COLOR_DIALOG_DROPDOWN_BG)
                        if (isSelected) {
                            setStroke((1.2f * d).toInt().coerceAtLeast(1), COLOR_PROFILE_STROKE)
                        }
                    }
                    setOnClickListener {
                        dismissProfileDialog()
                        serviceScope.launch {
                            withContext(Dispatchers.IO) {
                                AppContainer.autoClickerProfileRepository.setActiveProfile(profile.id)
                            }
                            Toast.makeText(
                                this@AutoClickerOverlayService,
                                getString(R.string.clicker_profile_switched_toast, profile.name),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }

                val rowPalette = profilePalette(profile.number)
                val badge = TextView(this@AutoClickerOverlayService).apply {
                    text = profile.shortBadge
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 8f * d
                        setColor(rowPalette.ring)
                    }
                }
                row.addView(
                    badge,
                    LinearLayout.LayoutParams((36 * d).toInt(), (30 * d).toInt()).apply {
                        marginEnd = (12 * d).toInt()
                    },
                )

                val infoCol = LinearLayout(this@AutoClickerOverlayService).apply {
                    orientation = LinearLayout.VERTICAL
                }
                val isRunning = profile.id in AutoClickerStateHolder.runningProfileIds.value
                val nameTv = TextView(this@AutoClickerOverlayService).apply {
                    text = if (isRunning) "${profile.name}  ●" else profile.name
                    setTextColor(if (isRunning) COLOR_PROFILE_TEXT else Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = if (isSelected || isRunning) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                }
                val metaTv = TextView(this@AutoClickerOverlayService).apply {
                    text = getString(R.string.clicker_profile_targets_fmt, profile.targets.size, profile.firebaseNodeName)
                    setTextColor(COLOR_DIALOG_HINT)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                }
                infoCol.addView(nameTv)
                infoCol.addView(metaTv)
                row.addView(
                    infoCol,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
                )

                if (isSelected) {
                    val checkTv = TextView(this@AutoClickerOverlayService).apply {
                        text = "✓"
                        setTextColor(COLOR_PROFILE_TEXT)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                        typeface = Typeface.DEFAULT_BOLD
                    }
                    row.addView(checkTv)
                }

                listContainer.addView(
                    row,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        bottomMargin = (8 * d).toInt()
                    },
                )
            }

            val scroll = ScrollView(this@AutoClickerOverlayService).apply {
                addView(listContainer)
            }
            val (_, screenH) = screenSize()
            val maxScrollH = minOf((280 * d).toInt(), (screenH * 0.42f).toInt())
            card.addView(
                scroll,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (profiles.size > 4) {
                        height = maxScrollH
                    }
                },
            )

            val actionsRow = LinearLayout(this@AutoClickerOverlayService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val addProfileBtn = TextView(this@AutoClickerOverlayService).apply {
                text = "+ ${getString(R.string.clicker_profile_add)}"
                setTextColor(COLOR_PROFILE_TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER_VERTICAL
                minHeight = (48 * d).toInt()
                setPadding((8 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
                isClickable = true
                setOnClickListener {
                    dismissProfileDialog()
                    serviceScope.launch {
                        val created = withContext(Dispatchers.IO) {
                            AppContainer.autoClickerProfileRepository.createProfile()
                        }
                        Toast.makeText(
                            this@AutoClickerOverlayService,
                            getString(R.string.clicker_profile_created_toast, created.name),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }

            val closeBtn = TextView(this@AutoClickerOverlayService).apply {
                text = getString(R.string.clicker_dialog_close).uppercase()
                setTextColor(COLOR_DIALOG_ACTION)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minHeight = (48 * d).toInt()
                setPadding((16 * d).toInt(), (10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt())
                isClickable = true
                setOnClickListener { dismissProfileDialog() }
            }

            actionsRow.addView(
                addProfileBtn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            actionsRow.addView(closeBtn)
            card.addView(
                actionsRow,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = (8 * d).toInt()
                },
            )

            val (screenW, _) = screenSize()
            val cardWidth = minOf((336 * d).toInt(), (screenW - 40 * d).toInt().coerceAtLeast((240 * d).toInt()))
            backdrop.addView(
                card,
                FrameLayout.LayoutParams(cardWidth, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
            )

            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }

            val dialogParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                type,
                WindowManager.LayoutParams.FLAG_DIM_BEHIND,
                PixelFormat.TRANSLUCENT,
            ).apply {
                dimAmount = 0.55f
            }

            runCatching {
                windowManager.addView(backdrop, dialogParams)
                profileDialogView = backdrop
            }.onFailure { e ->
                Log.w(TAG, "Failed to open profile picker dialog: ${e.message}")
            }
        }
    }

    private fun dismissProfileDialog() {
        val view = profileDialogView ?: return
        profileDialogView = null
        runCatching { windowManager.removeView(view) }
    }

    private fun removeLastTarget() {
        val idx = targets.indexOfLast { it.profileId == activeProfileId }
        if (idx < 0) return
        val removed = targets.removeAt(idx)
        runCatching { windowManager.removeView(removed.root) }
        syncTargetCoordinates(persistProfileIds = setOf(activeProfileId))
    }

    private fun clearAllTargetViewsForReload() {
        targets.forEach { holder ->
            runCatching { windowManager.removeView(holder.root) }
        }
        targets.clear()
        syncedProfileIds.clear()
    }

    private fun syncAllProfileTargets(profiles: List<AutoClickerProfile>) {
        isLoadingProfileTargets = true
        val profilesNeedingPersist = mutableSetOf<String>()
        try {
            val validIds = profiles.mapTo(mutableSetOf()) { it.id }

            // Remove targets belonging to deleted profiles
            val removedIds = syncedProfileIds.filter { it !in validIds }
            if (removedIds.isNotEmpty()) {
                val iterator = targets.iterator()
                while (iterator.hasNext()) {
                    val holder = iterator.next()
                    if (holder.profileId !in validIds) {
                        runCatching { windowManager.removeView(holder.root) }
                        iterator.remove()
                    }
                }
                syncedProfileIds.removeAll(removedIds.toSet())
            }

            // Materialize targets for every profile not yet shown on screen (P1, P2, P3, ...)
            profiles.forEach { profile ->
                if (profile.id !in syncedProfileIds) {
                    syncedProfileIds += profile.id
                    if (profile.targets.isNotEmpty()) {
                        profile.targets.forEachIndexed { index, saved ->
                            addTargetForProfile(
                                profileId = profile.id,
                                profileNumber = profile.number,
                                profileBadge = profile.shortBadge,
                                saved = saved.copy(id = index + 1),
                                persistImmediately = false,
                            )
                        }
                    } else {
                        addTargetForProfile(
                            profileId = profile.id,
                            profileNumber = profile.number,
                            profileBadge = profile.shortBadge,
                            saved = null,
                            persistImmediately = false,
                        )
                        profilesNeedingPersist += profile.id
                    }
                }
            }

            // Keep every profile's target circles at full brightness so P1 & P2 are equally prominent on screen
            targets.forEach { holder ->
                holder.root.alpha = 1.0f
            }
        } finally {
            isLoadingProfileTargets = false
        }

        syncTargetCoordinates(persistProfileIds = profilesNeedingPersist)
    }

    private fun rebuildProfileBarPills() {
        val container = profilesBarContainer ?: return
        val d = resources.displayMetrics.density
        container.removeAllViews()

        val displayProfiles = if (loadedProfiles.isNotEmpty()) {
            if (loadedProfiles.size <= 3) {
                loadedProfiles
            } else {
                val base = loadedProfiles.take(2).toMutableList()
                val active = loadedProfiles.firstOrNull { it.id == activeProfileId }
                if (active != null && base.none { it.id == active.id }) {
                    base += active
                } else {
                    base += loadedProfiles[2]
                }
                base
            }
        } else {
            listOf(
                AutoClickerProfile(id = activeProfileId, name = "Profile $activeProfileNumber", number = activeProfileNumber),
            )
        }

        val pillHeightPx = (24 * d).toInt()
        val gapPx = (3 * d).toInt()

        displayProfiles.forEachIndexed { idx, profile ->
            val palette = profilePalette(profile.number)
            val isRunning = profile.id in currentRunningProfileIds
            val isSelected = profile.id == activeProfileId

            val pill = TextView(this).apply {
                text = if (isRunning) "${profile.shortBadge}●" else profile.shortBadge
                setTextColor(if (isRunning || isSelected) Color.WHITE else palette.badgeText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isRunning) 10.5f else 11f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                maxLines = 1
                includeFontPadding = false
                contentDescription = "${profile.name} (${getString(R.string.clicker_profile_picker_cd)})"
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * d
                    setColor(
                        when {
                            isRunning -> palette.ring
                            isSelected -> palette.badgeBg
                            else -> Color.argb(38, Color.red(palette.ring), Color.green(palette.ring), Color.blue(palette.ring))
                        },
                    )
                    val strokeWidth = if (isSelected || isRunning) {
                        (1.6f * d).toInt().coerceAtLeast(2)
                    } else {
                        (0.8f * d).toInt().coerceAtLeast(1)
                    }
                    setStroke(
                        strokeWidth,
                        when {
                            isRunning -> palette.ringActive
                            isSelected -> palette.badgeStroke
                            else -> Color.argb(110, Color.red(palette.badgeStroke), Color.green(palette.badgeStroke), Color.blue(palette.badgeStroke))
                        },
                    )
                }
                isClickable = true
                isLongClickable = true
                isFocusable = false
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (profile.id != activeProfileId) {
                        serviceScope.launch(Dispatchers.IO) {
                            AppContainer.autoClickerProfileRepository.setActiveProfile(profile.id)
                        }
                    }
                }
                setOnLongClickListener {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    showProfilePickerDialog()
                    true
                }
            }

            container.addView(
                pill,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, pillHeightPx).apply {
                    if (idx > 0) topMargin = gapPx
                },
            )
        }

        if (loadedProfiles.size > 3) {
            val morePill = TextView(this).apply {
                text = "•••"
                setTextColor(COLOR_DIALOG_HINT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                includeFontPadding = false
                contentDescription = getString(R.string.clicker_profile_picker_cd)
                isClickable = true
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    showProfilePickerDialog()
                }
            }
            container.addView(
                morePill,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (18 * d).toInt()).apply {
                    topMargin = (2 * d).toInt()
                },
            )
        }
    }

    private fun syncTargetCoordinates(
        persistProfileIds: Set<String> = emptySet(),
        persistAll: Boolean = false,
    ) {
        val loc = IntArray(2)
        val pointsByProfile = linkedMapOf<String, MutableList<ClickTargetPoint>>()
        val savedByProfile = linkedMapOf<String, MutableList<SavedClickTarget>>()

        syncedProfileIds.forEach { pid ->
            pointsByProfile[pid] = mutableListOf()
            savedByProfile[pid] = mutableListOf()
        }

        targets.forEach { holder ->
            val width = holder.root.width.takeIf { it > 0 } ?: holder.params.width
            val height = holder.root.height.takeIf { it > 0 } ?: holder.params.height
            val cx: Float
            val cy: Float
            if (holder.root.visibility == View.VISIBLE) {
                holder.root.getLocationOnScreen(loc)
                cx = if (loc[0] == 0 && loc[1] == 0 && (holder.params.x != 0 || holder.params.y != 0)) {
                    holder.params.x + width / 2f
                } else {
                    loc[0] + width / 2f
                }
                cy = if (loc[0] == 0 && loc[1] == 0 && (holder.params.x != 0 || holder.params.y != 0)) {
                    holder.params.y + height / 2f
                } else {
                    loc[1] + height / 2f
                }
                holder.lastCenterX = cx
                holder.lastCenterY = cy
            } else {
                cx = holder.lastCenterX.takeIf { it > 0f } ?: (holder.params.x + width / 2f)
                cy = holder.lastCenterY.takeIf { it > 0f } ?: (holder.params.y + height / 2f)
            }

            pointsByProfile.getOrPut(holder.profileId) { mutableListOf() } +=
                ClickTargetPoint(id = holder.id, x = cx, y = cy, delayMs = holder.delayMs)
            savedByProfile.getOrPut(holder.profileId) { mutableListOf() } +=
                SavedClickTarget(
                    id = holder.id,
                    x = cx,
                    y = cy,
                    delayValue = holder.delayValue,
                    delayUnitName = holder.delayUnit.name,
                )
        }

        val sortedPoints = pointsByProfile.mapValues { (_, list) -> list.sortedBy { it.id } }
        AutoClickerStateHolder.updateTargetsByProfile(sortedPoints, activeProfileId)

        if (!isLoadingProfileTargets) {
            val toPersist = if (persistAll) savedByProfile.keys.toSet() else persistProfileIds
            if (toPersist.isNotEmpty()) {
                val snapshot = toPersist.associateWith { pid ->
                    savedByProfile[pid].orEmpty().sortedBy { it.id }
                }
                serviceScope.launch(Dispatchers.IO) {
                    snapshot.forEach { (pid, list) ->
                        if (pid.isNotBlank()) {
                            AppContainer.autoClickerProfileRepository.saveTargetsForProfile(
                                profileId = pid,
                                targets = list,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun setTargetsClickThrough(clickThrough: Boolean) {
        isClickingActive = clickThrough
        targets.forEach { holder ->
            updateTargetWindowFlags(holder)
        }
        if (isMinimized) {
            // Refresh minimized handle tint/stroke so user can tell clicking is running while minimized
            val d = resources.displayMetrics.density
            barView?.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 26f * d
                setColor(COLOR_BAR_BG)
                setStroke(
                    (1.2f * d).toInt().coerceAtLeast(1),
                    if (isClickingActive) COLOR_PROFILE_STROKE else COLOR_BAR_STROKE,
                )
            }
            dragHandleView?.setColorFilter(if (isClickingActive) COLOR_PROFILE_TEXT else Color.WHITE)
        }
        syncTargetCoordinates()
    }

    private fun observeRuntimeState() {
        serviceScope.launch {
            combine(
                AppContainer.autoClickerProfileRepository.profiles,
                AppContainer.autoClickerProfileRepository.activeProfileId,
                AutoClickerStateHolder.presetReloadVersion,
            ) { profiles, activeId, reloadVersion ->
                Triple(profiles, activeId, reloadVersion)
            }.collect { (profiles, activeId, reloadVersion) ->
                val forceReload = reloadVersion != lastPresetReloadVersion
                if (forceReload) {
                    lastPresetReloadVersion = reloadVersion
                    clearAllTargetViewsForReload()
                }
                loadedProfiles = profiles
                val active = profiles.firstOrNull { it.id == activeId } ?: profiles.firstOrNull()
                if (active != null) {
                    activeProfileId = active.id
                    activeProfileNumber = active.number
                    activeProfileBadge = active.shortBadge
                }
                rebuildProfileBarPills()
                syncAllProfileTargets(profiles)
            }
        }

        serviceScope.launch {
            combine(
                ProxyTimerStateHolder.state,
                AutoClickerStateHolder.isRemoteClicking,
                AutoClickerStateHolder.runningProfileIds,
            ) { timerState, remoteClicking, runningIds ->
                Triple(timerState.isRunning || remoteClicking || runningIds.isNotEmpty(), runningIds, Unit)
            }.collect { (active, runningIds, _) ->
                currentRunningProfileIds = runningIds
                rebuildProfileBarPills()
                playStopIcon?.setImageResource(
                    if (active) R.drawable.ic_clicker_stop else R.drawable.ic_clicker_play,
                )
                playStopIcon?.contentDescription = getString(
                    if (active) R.string.timer_action_stop else R.string.timer_action_start,
                )
                setTargetsClickThrough(active)
            }
        }

        serviceScope.launch {
            AppContainer.proxyRepository.settings.collect { settings ->
                currentShiftSeconds = settings.nextLoopClickShiftSeconds
                shiftLabel?.text = formatShiftCompact(currentShiftSeconds)
                currentAutoLoopEnabled = settings.clickAutoLoopEnabled
                updateLoopButtonStyle()
            }
        }

        serviceScope.launch {
            val d = resources.displayMetrics.density
            AutoClickerStateHolder.clickPulse.collect { (pulseProfileId, targetId) ->
                val resolvedProfileId = pulseProfileId ?: activeProfileId
                val holder = targets.firstOrNull {
                    it.profileId == resolvedProfileId && it.id == targetId
                } ?: return@collect
                if (holder.root.visibility != View.VISIBLE) return@collect
                // Launch per-pulse flash so P1 and P2 rings can highlight simultaneously
                launch {
                    holder.ringView.background = createTargetRingDrawable(d, holder.profileNumber, active = true)
                    delay(110L)
                    holder.ringView.background = createTargetRingDrawable(d, holder.profileNumber, active = false)
                }
            }
        }
    }

    private fun toggleAutoLoop() {
        val next = !currentAutoLoopEnabled
        currentAutoLoopEnabled = next
        updateLoopButtonStyle()
        serviceScope.launch(Dispatchers.IO) {
            AppContainer.proxyRepository.updateSettings {
                it.copy(clickAutoLoopEnabled = next)
            }
        }
        Toast.makeText(
            this,
            getString(
                if (next) R.string.clicker_auto_loop_on_toast else R.string.clicker_auto_loop_off_toast,
            ),
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun updateLoopButtonStyle() {
        val icon = loopIcon ?: return
        val d = resources.displayMetrics.density
        if (currentAutoLoopEnabled) {
            icon.setColorFilter(Color.rgb(46, 204, 113))
            icon.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(46, 46, 204, 113))
            }
        } else {
            icon.setColorFilter(Color.argb(145, 190, 196, 204))
            icon.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke((1f * d).toInt().coerceAtLeast(1), Color.argb(60, 190, 196, 204))
            }
        }
    }

    private fun adjustNextLoopShift(delta: Int) {
        val updated = (currentShiftSeconds + delta).coerceIn(-MAX_SHIFT_SECONDS, MAX_SHIFT_SECONDS)
        currentShiftSeconds = updated
        shiftLabel?.text = formatShiftCompact(updated)
        serviceScope.launch(Dispatchers.IO) {
            AppContainer.proxyRepository.updateSettings {
                it.copy(nextLoopClickShiftSeconds = updated)
            }
        }
    }

    private fun handlePlayStopToggle() {
        val remoteActive = AutoClickerStateHolder.isRemoteClicking.value
        val timerActive = ProxyTimerStateHolder.state.value.isRunning
        if (remoteActive || timerActive) {
            if (remoteActive) {
                AutoClickerManager.stopClicking(this)
            }
            if (timerActive) {
                ProxyTimerService.stop(this)
            }
            return
        }

        if (targets.isEmpty()) {
            addTarget()
        }
        syncTargetCoordinates()

        if (!AutoClickerStateHolder.isAccessibilityConnected.value) {
            Toast.makeText(
                this,
                getString(R.string.clicker_accessibility_required_toast),
                Toast.LENGTH_LONG,
            ).show()
            openAccessibilitySettings()
            return
        }

        serviceScope.launch {
            val (profile, settings) = withContext(Dispatchers.IO) {
                AppContainer.proxyRepository.snapshot()
            }

            // Never auto-enable "Sync auto clicker with timer" when the user turned it OFF.
            // Start ALL profiles (P1, P2, …) simultaneously so no manual profile switching is needed.
            if (!settings.autoClickerEnabled) {
                AutoClickerManager.startAllProfiles(this@AutoClickerOverlayService)
                return@launch
            }

            if (profile == null || profile.host.isBlank()) {
                Toast.makeText(
                    this@AutoClickerOverlayService,
                    getString(R.string.floating_no_profile_toast),
                    Toast.LENGTH_SHORT,
                ).show()
                openTimerSettings()
                return@launch
            }

            val prepareIntent = VpnService.prepare(this@AutoClickerOverlayService)
            if (prepareIntent == null) {
                ProxyTimerService.start(this@AutoClickerOverlayService)
            } else {
                startActivity(
                    Intent(this@AutoClickerOverlayService, VpnPermissionActivity::class.java)
                        .putExtra(VpnPermissionActivity.EXTRA_START_TIMER, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }

    private fun openAccessibilitySettings() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    private fun openTimerSettings() {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_TIMER, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }

    private fun clampAllViews() {
        val d = resources.displayMetrics.density
        val (w, h) = screenSize()
        barView?.let { bar ->
            barParams?.let { p ->
                p.x = p.x.coerceIn(0, (w - p.width).coerceAtLeast(0))
                p.y = p.y.coerceIn((24 * d).toInt(), (h - (120 * d).toInt()).coerceAtLeast(24))
                runCatching { windowManager.updateViewLayout(bar, p) }
            }
        }
        targets.forEach { holder ->
            holder.params.x = holder.params.x.coerceIn(0, (w - holder.params.width).coerceAtLeast(0))
            holder.params.y = holder.params.y.coerceIn(0, (h - holder.params.height).coerceAtLeast(0))
            runCatching { windowManager.updateViewLayout(holder.root, holder.params) }
        }
        syncTargetCoordinates()
    }

    private fun detachAll() {
        dismissDelayDialog()
        dismissProfileDialog()
        barView?.let { runCatching { windowManager.removeView(it) } }
        barView = null
        barParams = null
        playStopIcon = null
        profilesBarContainer = null
        loopIcon = null
        shiftLabel = null
        dragHandleView = null
        collapsibleBarItems.clear()
        isMinimized = false
        currentRunningProfileIds = emptySet()
        syncedProfileIds.clear()
        targets.forEach { runCatching { windowManager.removeView(it.root) } }
        targets.clear()
    }

    private fun stopOverlayAndSelf() {
        detachAll()
        AutoClickerStateHolder.setOverlayShowing(false)
        AutoClickerStateHolder.setMinimized(false)
        AutoClickerStateHolder.updateTargetsByProfile(emptyMap(), activeProfileId)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createOverlayParams(
        width: Int,
        height: Int,
        x: Int,
        y: Int,
        touchable: Boolean,
    ): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val flags = if (touchable) {
            BASE_OVERLAY_FLAGS
        } else {
            BASE_OVERLAY_FLAGS or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        return WindowManager.LayoutParams(
            width,
            height,
            type,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }
    }

    private fun defaultProfileOffset(profileNumber: Int, density: Float): Pair<Int, Int> {
        val hStep = (54 * density).toInt()
        val vStep = (68 * density).toInt()
        return when (profileNumber) {
            1 -> -hStep to 0
            2 -> hStep to 0
            3 -> 0 to vStep
            4 -> -hStep to vStep
            else -> {
                val col = ((profileNumber - 1) % 3) - 1
                val row = ((profileNumber - 1) / 3)
                (col * hStep) to (row * vStep)
            }
        }
    }

    private fun profilePalette(profileNumber: Int): TargetPalette {
        val idx = (profileNumber - 1).coerceAtLeast(0) % PROFILE_PALETTES.size
        return PROFILE_PALETTES[idx]
    }

    private fun createTargetRingDrawable(
        density: Float,
        profileNumber: Int,
        active: Boolean,
    ): GradientDrawable {
        val palette = profilePalette(profileNumber)
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (active) palette.fillActive else palette.fill)
            setStroke(
                (TARGET_STROKE_DP * density).toInt().coerceAtLeast(3),
                if (active) palette.ringActive else palette.ring,
            )
        }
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

    private fun formatShiftCompact(seconds: Int): String = when {
        seconds > 0 -> "+${seconds}s"
        seconds < 0 -> "${seconds}s"
        else -> "0s"
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService<NotificationManager>() ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.clicker_notif_channel_name),
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = getString(R.string.clicker_notif_channel_desc)
            setShowBadge(false)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            30,
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_TIMER, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val hideIntent = PendingIntent.getService(
            this,
            31,
            Intent(this, AutoClickerOverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.clicker_notif_title))
            .setContentText(getString(R.string.clicker_notif_desc))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(
                R.drawable.ic_notification,
                getString(R.string.floating_notif_hide),
                hideIntent,
            )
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

    companion object {
        private const val TAG = "AutoClickerOverlay"

        private const val CHANNEL_ID = "auto_clicker_overlay"
        private const val NOTIFICATION_ID = 1004

        private const val ACTION_START = "tech.xvanturing.freeproxy.action.CLICKER_OVERLAY_START"
        private const val ACTION_STOP = "tech.xvanturing.freeproxy.action.CLICKER_OVERLAY_STOP"

        private const val BAR_WIDTH_DP = 52f
        private const val BTN_SIZE_DP = 44f
        private const val ICON_SIZE_DP = 24f
        private const val TARGET_SIZE_DP = 54f
        private const val TARGET_STROKE_DP = 3.5f
        private const val MAX_TARGETS = 10
        private const val DEFAULT_DELAY_VALUE = 300L
        private const val MIN_DELAY_MS = 40L
        const val MAX_SHIFT_SECONDS = 300

        private const val BASE_OVERLAY_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

        private val COLOR_BAR_BG = Color.argb(232, 16, 19, 22)
        private val COLOR_BAR_STROKE = Color.argb(56, 255, 255, 255)
        private val COLOR_PROFILE_BG = Color.argb(52, 46, 204, 113)
        private val COLOR_PROFILE_STROKE = Color.argb(175, 46, 204, 113)
        private val COLOR_PROFILE_TEXT = Color.rgb(122, 240, 170)
        private val COLOR_PROFILE_ROW_ACTIVE_BG = Color.argb(52, 46, 204, 113)
        private val COLOR_SHIFT_BG = Color.argb(46, 255, 179, 0)
        private val COLOR_SHIFT_STROKE = Color.argb(120, 255, 179, 0)
        private val COLOR_SHIFT_ACCENT = Color.rgb(255, 193, 7)

        private val PROFILE_PALETTES = listOf(
            // P1 — Blue ring + Orange number
            TargetPalette(
                ring = Color.rgb(21, 101, 192),
                ringActive = Color.rgb(64, 196, 255),
                fill = Color.argb(46, 21, 101, 192),
                fillActive = Color.argb(110, 64, 196, 255),
                dot = Color.argb(150, 21, 101, 192),
                number = Color.rgb(255, 111, 0),
                badgeBg = Color.argb(60, 33, 150, 243),
                badgeStroke = Color.argb(190, 64, 196, 255),
                badgeText = Color.rgb(130, 210, 255),
            ),
            // P2 — Emerald Green ring + Bright Gold number
            TargetPalette(
                ring = Color.rgb(46, 125, 50),
                ringActive = Color.rgb(0, 230, 118),
                fill = Color.argb(48, 46, 125, 50),
                fillActive = Color.argb(110, 0, 230, 118),
                dot = Color.argb(150, 46, 125, 50),
                number = Color.rgb(255, 213, 79),
                badgeBg = Color.argb(56, 46, 204, 113),
                badgeStroke = Color.argb(190, 46, 204, 113),
                badgeText = Color.rgb(122, 240, 170),
            ),
            // P3 — Purple ring + Soft Magenta number
            TargetPalette(
                ring = Color.rgb(142, 36, 170),
                ringActive = Color.rgb(234, 128, 252),
                fill = Color.argb(48, 142, 36, 170),
                fillActive = Color.argb(110, 234, 128, 252),
                dot = Color.argb(150, 142, 36, 170),
                number = Color.rgb(255, 224, 130),
                badgeBg = Color.argb(60, 171, 71, 188),
                badgeStroke = Color.argb(190, 224, 128, 252),
                badgeText = Color.rgb(238, 170, 255),
            ),
            // P4 — Deep Amber/Orange ring + Warm Yellow number
            TargetPalette(
                ring = Color.rgb(239, 108, 0),
                ringActive = Color.rgb(255, 213, 79),
                fill = Color.argb(48, 239, 108, 0),
                fillActive = Color.argb(110, 255, 213, 79),
                dot = Color.argb(150, 239, 108, 0),
                number = Color.rgb(255, 255, 255),
                badgeBg = Color.argb(60, 255, 152, 0),
                badgeStroke = Color.argb(190, 255, 193, 7),
                badgeText = Color.rgb(255, 213, 128),
            ),
            // P5 — Teal ring + Cyan-White number
            TargetPalette(
                ring = Color.rgb(0, 137, 123),
                ringActive = Color.rgb(29, 233, 182),
                fill = Color.argb(48, 0, 137, 123),
                fillActive = Color.argb(110, 29, 233, 182),
                dot = Color.argb(150, 0, 137, 123),
                number = Color.rgb(255, 241, 118),
                badgeBg = Color.argb(60, 0, 150, 136),
                badgeStroke = Color.argb(190, 29, 233, 182),
                badgeText = Color.rgb(128, 245, 220),
            ),
        )

        private val COLOR_DIALOG_BACKDROP = Color.argb(145, 0, 0, 0)
        private val COLOR_DIALOG_BG = Color.rgb(43, 43, 43)
        private val COLOR_DIALOG_DROPDOWN_BG = Color.rgb(58, 58, 58)
        private val COLOR_DIALOG_TEXT = Color.rgb(224, 224, 224)
        private val COLOR_DIALOG_HINT = Color.rgb(160, 160, 160)
        private val COLOR_DIALOG_UNDERLINE = Color.rgb(158, 158, 158)
        private val COLOR_DIALOG_ACTION = Color.rgb(216, 27, 96)

        fun start(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, AutoClickerOverlayService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, AutoClickerOverlayService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
