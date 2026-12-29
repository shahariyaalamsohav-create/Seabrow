package tech.xvanturing.freeproxy.vpn

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Screen coordinate and post-click delay of a numbered floating click target. */
data class ClickTargetPoint(
    val id: Int,
    val x: Float,
    val y: Float,
    val delayMs: Long = 300L,
)

/** Shared runtime state between the AccessibilityService, OverlayService, TimerService, and Compose UI. */
object AutoClickerStateHolder {
    private const val TAP_GESTURE_HOLD_MS = 55L

    private val tapMutex = Mutex()
    private val runningLock = Any()
    private var remoteRunningIds: Set<String> = emptySet()
    private var timerRunningIds: Set<String> = emptySet()

    private val _isAccessibilityConnected = MutableStateFlow(false)
    val isAccessibilityConnected: StateFlow<Boolean> = _isAccessibilityConnected.asStateFlow()

    private val _isOverlayShowing = MutableStateFlow(false)
    val isOverlayShowing: StateFlow<Boolean> = _isOverlayShowing.asStateFlow()

    private val _targets = MutableStateFlow<List<ClickTargetPoint>>(emptyList())
    val targets: StateFlow<List<ClickTargetPoint>> = _targets.asStateFlow()

    private val _targetsByProfile = MutableStateFlow<Map<String, List<ClickTargetPoint>>>(emptyMap())
    val targetsByProfile: StateFlow<Map<String, List<ClickTargetPoint>>> = _targetsByProfile.asStateFlow()

    private val _activeClickTargetId = MutableStateFlow<Int?>(null)
    val activeClickTargetId: StateFlow<Int?> = _activeClickTargetId.asStateFlow()

    private val _activeClickTargetKey = MutableStateFlow<Pair<String, Int>?>(null)
    val activeClickTargetKey: StateFlow<Pair<String, Int>?> = _activeClickTargetKey.asStateFlow()

    private val _clickPulse = MutableSharedFlow<Pair<String?, Int>>(extraBufferCapacity = 32)
    val clickPulse: SharedFlow<Pair<String?, Int>> = _clickPulse.asSharedFlow()

    private val _runningProfileIds = MutableStateFlow<Set<String>>(emptySet())
    val runningProfileIds: StateFlow<Set<String>> = _runningProfileIds.asStateFlow()

    private val _isRemoteClicking = MutableStateFlow(false)
    val isRemoteClicking: StateFlow<Boolean> = _isRemoteClicking.asStateFlow()

    private val _isMinimized = MutableStateFlow(false)
    val isMinimized: StateFlow<Boolean> = _isMinimized.asStateFlow()

    private val _presetReloadVersion = MutableStateFlow(0L)
    val presetReloadVersion: StateFlow<Long> = _presetReloadVersion.asStateFlow()

    @Volatile
    private var serviceInstance: AutoClickerAccessibilityService? = null

    internal fun onServiceConnected(service: AutoClickerAccessibilityService) {
        serviceInstance = service
        _isAccessibilityConnected.value = true
    }

    internal fun onServiceDisconnected() {
        serviceInstance = null
        _isAccessibilityConnected.value = false
    }

    internal fun setOverlayShowing(showing: Boolean) {
        _isOverlayShowing.value = showing
        if (!showing) {
            _isMinimized.value = false
        }
    }

    internal fun updateTargets(points: List<ClickTargetPoint>) {
        _targets.value = points
    }

    internal fun updateTargetsByProfile(
        byProfile: Map<String, List<ClickTargetPoint>>,
        activeProfileId: String,
    ) {
        _targetsByProfile.value = byProfile
        _targets.value = byProfile[activeProfileId].orEmpty()
    }

    internal fun notifyPresetApplied() {
        _presetReloadVersion.value = _presetReloadVersion.value + 1L
    }

    internal fun setActiveClickTarget(id: Int?, profileId: String? = null) {
        _activeClickTargetId.value = id
        _activeClickTargetKey.value = if (id != null && !profileId.isNullOrBlank()) {
            profileId to id
        } else {
            null
        }
        if (id != null) {
            _clickPulse.tryEmit(profileId?.takeIf { it.isNotBlank() } to id)
        }
    }

    internal fun setRunningProfileIds(ids: Set<String>) {
        synchronized(runningLock) {
            remoteRunningIds = ids
            _runningProfileIds.value = remoteRunningIds + timerRunningIds
            _isRemoteClicking.value = remoteRunningIds.isNotEmpty()
        }
    }

    internal fun setTimerRunningProfileIds(ids: Set<String>) {
        synchronized(runningLock) {
            timerRunningIds = ids
            _runningProfileIds.value = remoteRunningIds + timerRunningIds
        }
    }

    internal fun setRemoteClicking(clicking: Boolean) {
        synchronized(runningLock) {
            _isRemoteClicking.value = clicking
            if (!clicking) {
                remoteRunningIds = emptySet()
                _runningProfileIds.value = timerRunningIds
            }
        }
    }

    internal fun setMinimized(minimized: Boolean) {
        _isMinimized.value = minimized
    }

    /** Performs a real tap gesture at screen coordinates ([x], [y]) via AccessibilityService. */
    fun performClick(x: Float, y: Float, targetId: Int? = null, profileId: String? = null): Boolean {
        val service = serviceInstance ?: return false
        setActiveClickTarget(targetId, profileId)
        return service.dispatchTap(x, y)
    }

    /**
     * Serializes Accessibility tap gestures across concurrently running profiles (P1, P2, …)
     * and across both standalone/Firebase clicking and timer-synced bursts so taps never collide.
     */
    suspend fun performClickSerialized(
        x: Float,
        y: Float,
        targetId: Int? = null,
        profileId: String? = null,
    ): Boolean {
        return tapMutex.withLock {
            val dispatched = performClick(x = x, y = y, targetId = targetId, profileId = profileId)
            delay(TAP_GESTURE_HOLD_MS)
            dispatched
        }
    }
}

/**
 * AccessibilityService responsible for dispatching real screen tap gestures
 * at the coordinates of the floating auto-clicker targets.
 */
class AutoClickerAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        AutoClickerStateHolder.onServiceConnected(this)
        Log.i(TAG, "AutoClickerAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No UI scraping needed; used strictly for dispatching user-configured tap gestures.
    }

    override fun onInterrupt() {
        // Nothing to clean up on interrupt.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        AutoClickerStateHolder.onServiceDisconnected()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        AutoClickerStateHolder.onServiceDisconnected()
        super.onDestroy()
    }

    fun dispatchTap(x: Float, y: Float): Boolean {
        if (x < 0f || y < 0f) return false
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, TAP_DURATION_MS)
        val gesture = GestureDescription.Builder()
            .addStroke(stroke)
            .build()
        return runCatching { dispatchGesture(gesture, null, null) }
            .onFailure { Log.w(TAG, "dispatchGesture failed: ${it.message}") }
            .getOrDefault(false)
    }

    private companion object {
        const val TAG = "AutoClickerA11y"
        const val TAP_DURATION_MS = 45L
    }
}
