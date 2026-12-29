package tech.xvanturing.freeproxy.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.xvanturing.freeproxy.AppContainer
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.ui.MainActivity

/** Current stage of the automatic proxy connect/disconnect loop. */
enum class TimerPhase {
    IDLE,
    WAITING_INITIAL,
    CONNECTED_COUNTDOWN,
    DISCONNECTED_COUNTDOWN,
}

data class ProxyTimerState(
    val isRunning: Boolean = false,
    val phase: TimerPhase = TimerPhase.IDLE,
    val remainingSeconds: Int = 0,
    val totalPhaseSeconds: Int = 0,
    val completedCycles: Int = 0,
    val isClicking: Boolean = false,
    val clickRemainingSeconds: Int = 0,
) {
    val progress: Float
        get() = if (totalPhaseSeconds <= 0) {
            0f
        } else {
            (1f - remainingSeconds.toFloat() / totalPhaseSeconds.toFloat()).coerceIn(0f, 1f)
        }
}

object ProxyTimerStateHolder {
    private val _state = MutableStateFlow(ProxyTimerState())
    val state: StateFlow<ProxyTimerState> = _state.asStateFlow()

    internal fun updatePhase(
        phase: TimerPhase,
        remainingSeconds: Int,
        totalPhaseSeconds: Int,
        completedCycles: Int,
    ) {
        _state.update { current ->
            current.copy(
                isRunning = phase != TimerPhase.IDLE,
                phase = phase,
                remainingSeconds = remainingSeconds.coerceAtLeast(0),
                totalPhaseSeconds = totalPhaseSeconds.coerceAtLeast(0),
                completedCycles = completedCycles.coerceAtLeast(0),
            )
        }
    }

    internal fun updateClicking(isClicking: Boolean, remainingSeconds: Int) {
        _state.update { current ->
            current.copy(
                isClicking = isClicking,
                clickRemainingSeconds = remainingSeconds.coerceAtLeast(0),
            )
        }
    }

    internal fun reset() {
        _state.value = ProxyTimerState()
    }
}

/**
 * Background foreground service that runs the automatic proxy connect/disconnect timer loop
 * synchronized with the floating Auto Clicker:
 *
 *  - Cycle 1 auto-clicking starts [clickLeadBeforeConnectSeconds] before proxy connects,
 *    and runs for [clickDurationSeconds].
 *  - Cycle 2+ auto-clicking shifts earlier (negative) or later (positive) by
 *    [nextLoopClickShiftSeconds] relative to Cycle 1's timing.
 */
class ProxyTimerService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loopJob: Job? = null
    private var clickBurstJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTimerAndSelf()
            return START_NOT_STICKY
        }

        enterForeground(ProxyTimerStateHolder.state.value)
        startLoop()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cancelJobs()
        ProxyTimerStateHolder.reset()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startLoop() {
        cancelJobs()
        loopJob = serviceScope.launch {
            try {
                val (initialProfile, initialSettings) = withContext(Dispatchers.IO) {
                    AppContainer.proxyRepository.snapshot()
                }

                if (initialProfile == null || initialProfile.host.isBlank()) {
                    showToast(getString(R.string.floating_no_profile_toast))
                    stopTimerAndSelf()
                    return@launch
                }

                if (VpnService.prepare(this@ProxyTimerService) != null) {
                    showToast(getString(R.string.timer_vpn_permission_required))
                    stopTimerAndSelf()
                    return@launch
                }

                var settings = initialSettings
                var completedCycles = 0
                var cycleClickTriggered = false

                // Cycle 1 relative start time (negative = before proxy connects)
                var currentRelativeStartSec = -settings.clickLeadBeforeConnectSeconds.coerceAtLeast(0)
                val initialClickerReady = isAutoClickerReady(settings.autoClickerEnabled)
                val initialLeadSec = if (initialClickerReady && currentRelativeStartSec < 0) {
                    -currentRelativeStartSec
                } else {
                    0
                }
                val initialWaitSec = maxOf(settings.timerInitialDelaySeconds.coerceAtLeast(0), initialLeadSec)

                if (initialWaitSec > 0) {
                    if (VpnStateHolder.state.value.isActive) {
                        FreeProxyVpnService.stop(this@ProxyTimerService)
                    }
                    runCountdown(
                        phase = TimerPhase.WAITING_INITIAL,
                        totalSeconds = initialWaitSec,
                        completedCycles = completedCycles,
                        abortOnVpnError = false,
                    ) { remainingSec, _ ->
                        if (initialLeadSec > 0 && !cycleClickTriggered && remainingSec <= initialLeadSec) {
                            cycleClickTriggered = true
                            launchClickBurst(
                                durationSeconds = settings.clickDurationSeconds.coerceAtLeast(1),
                                autoLoop = settings.clickAutoLoopEnabled,
                            )
                        }
                    }
                }

                while (isActive) {
                    val connectDuration = settings.timerConnectDurationSeconds.coerceAtLeast(1)
                    val loopEnabled = settings.timerLoopEnabled
                    val clickerReady = isAutoClickerReady(settings.autoClickerEnabled)

                    FreeProxyVpnService.start(this@ProxyTimerService)

                    if (clickerReady && !cycleClickTriggered && currentRelativeStartSec <= 0) {
                        cycleClickTriggered = true
                        launchClickBurst(
                            durationSeconds = settings.clickDurationSeconds.coerceAtLeast(1),
                            autoLoop = settings.clickAutoLoopEnabled,
                        )
                    }

                    val postConnectDelaySec = currentRelativeStartSec.coerceAtLeast(0)
                    val ok = runCountdown(
                        phase = TimerPhase.CONNECTED_COUNTDOWN,
                        totalSeconds = connectDuration,
                        completedCycles = completedCycles,
                        abortOnVpnError = true,
                    ) { _, elapsedSec ->
                        if (clickerReady && !cycleClickTriggered && postConnectDelaySec > 0 && elapsedSec >= postConnectDelaySec) {
                            cycleClickTriggered = true
                            launchClickBurst(
                                durationSeconds = settings.clickDurationSeconds.coerceAtLeast(1),
                                autoLoop = settings.clickAutoLoopEnabled,
                            )
                        }
                    }
                    if (!ok) {
                        stopTimerAndSelf()
                        return@launch
                    }

                    FreeProxyVpnService.stop(this@ProxyTimerService)
                    completedCycles++

                    if (!loopEnabled) {
                        showToast(getString(R.string.timer_completed_toast))
                        stopTimerAndSelf()
                        return@launch
                    }

                    // Re-read settings so live +/- next-loop shift tweaks apply immediately on the next cycle.
                    settings = withContext(Dispatchers.IO) {
                        AppContainer.proxyRepository.snapshot().second
                    }
                    val nextDisconnectDuration = settings.timerDisconnectDurationSeconds.coerceAtLeast(1)
                    val nextClickerReady = isAutoClickerReady(settings.autoClickerEnabled)
                    currentRelativeStartSec =
                        -settings.clickLeadBeforeConnectSeconds.coerceAtLeast(0) + settings.nextLoopClickShiftSeconds
                    val nextLeadSec = if (nextClickerReady && currentRelativeStartSec < 0) {
                        (-currentRelativeStartSec).coerceAtMost(nextDisconnectDuration)
                    } else {
                        0
                    }
                    cycleClickTriggered = false

                    runCountdown(
                        phase = TimerPhase.DISCONNECTED_COUNTDOWN,
                        totalSeconds = nextDisconnectDuration,
                        completedCycles = completedCycles,
                        abortOnVpnError = false,
                    ) { remainingSec, _ ->
                        if (nextLeadSec > 0 && !cycleClickTriggered && remainingSec <= nextLeadSec) {
                            cycleClickTriggered = true
                            launchClickBurst(
                                durationSeconds = settings.clickDurationSeconds.coerceAtLeast(1),
                                autoLoop = settings.clickAutoLoopEnabled,
                            )
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Normal stop
            } catch (e: Exception) {
                Log.w(TAG, "Timer loop error: ${e.message}")
                stopTimerAndSelf()
            }
        }
    }

    private fun isAutoClickerReady(autoClickerEnabled: Boolean): Boolean {
        val hasTargets = AutoClickerStateHolder.targetsByProfile.value.values.any { it.isNotEmpty() } ||
            AutoClickerStateHolder.targets.value.isNotEmpty()
        return autoClickerEnabled &&
            AutoClickerStateHolder.isAccessibilityConnected.value &&
            hasTargets
    }

    private fun launchClickBurst(durationSeconds: Int, autoLoop: Boolean) {
        clickBurstJob?.cancel()
        clickBurstJob = serviceScope.launch {
            val endAt = SystemClock.elapsedRealtime() + durationSeconds * 1_000L
            val initialProfiles: Map<String, List<ClickTargetPoint>> =
                AutoClickerStateHolder.targetsByProfile.value
                    .filterValues { it.isNotEmpty() }
                    .ifEmpty {
                        val fallback = AutoClickerStateHolder.targets.value
                        if (fallback.isNotEmpty()) mapOf("active" to fallback) else emptyMap()
                    }
            if (initialProfiles.isEmpty()) return@launch

            try {
                AutoClickerStateHolder.setTimerRunningProfileIds(initialProfiles.keys)
                ProxyTimerStateHolder.updateClicking(isClicking = true, remainingSeconds = durationSeconds)

                coroutineScope {
                    val countdownJob = launch {
                        while (isActive) {
                            val remainingMs = endAt - SystemClock.elapsedRealtime()
                            if (remainingMs <= 0L) break
                            val sec = ((remainingMs + 999L) / 1_000L).toInt().coerceIn(1, durationSeconds)
                            ProxyTimerStateHolder.updateClicking(isClicking = true, remainingSeconds = sec)
                            delay(minOf(TICK_MS, remainingMs))
                        }
                    }

                    // Run every profile (P1, P2, …) concurrently using its own targets and delays
                    val profileJobs = initialProfiles.map { (profileId, fallbackPoints) ->
                        launch {
                            var targetIndex = 0
                            while (isActive) {
                                val remainingMs = endAt - SystemClock.elapsedRealtime()
                                if (remainingMs <= 0L) break
                                if (!AutoClickerStateHolder.isAccessibilityConnected.value) break

                                val livePoints = AutoClickerStateHolder.targetsByProfile.value[profileId]
                                    ?.takeIf { it.isNotEmpty() }
                                    ?: fallbackPoints
                                if (livePoints.isEmpty()) break
                                if (!autoLoop && targetIndex >= livePoints.size) break

                                val point = livePoints[targetIndex % livePoints.size]
                                AutoClickerStateHolder.performClickSerialized(
                                    x = point.x,
                                    y = point.y,
                                    targetId = point.id,
                                    profileId = profileId,
                                )
                                targetIndex++
                                if (!autoLoop && targetIndex >= livePoints.size) break

                                val waitMs = point.delayMs.coerceAtLeast(MIN_TARGET_DELAY_MS)
                                val leftAfterTap = endAt - SystemClock.elapsedRealtime()
                                if (leftAfterTap <= 0L) break
                                delay(minOf(waitMs, leftAfterTap))
                            }
                        }
                    }

                    profileJobs.joinAll()
                    countdownJob.cancel()
                }
            } finally {
                AutoClickerStateHolder.setTimerRunningProfileIds(emptySet())
                AutoClickerStateHolder.setActiveClickTarget(null)
                ProxyTimerStateHolder.updateClicking(isClicking = false, remainingSeconds = 0)
            }
        }
    }

    /**
     * Runs a drift-free countdown using [SystemClock.elapsedRealtime].
     * Returns false if aborted early due to a VPN connection error.
     */
    private suspend fun runCountdown(
        phase: TimerPhase,
        totalSeconds: Int,
        completedCycles: Int,
        abortOnVpnError: Boolean,
        onSecondTick: (remainingSec: Int, elapsedSec: Int) -> Unit = { _, _ -> },
    ): Boolean {
        val startedAt = SystemClock.elapsedRealtime()
        val endAt = startedAt + totalSeconds * 1_000L
        var lastPublished = -1

        while (true) {
            val now = SystemClock.elapsedRealtime()
            val remainingMs = endAt - now
            if (remainingMs <= 0L) break

            if (abortOnVpnError && (now - startedAt) > VPN_ERROR_GRACE_MS) {
                val vpn = VpnStateHolder.state.value
                if (vpn.status == VpnStatus.ERROR) {
                    val errorMsg = vpn.errorMessage ?: getString(R.string.status_error)
                    showToast(errorMsg)
                    return false
                }
            }

            val remainingSec = ((remainingMs + 999L) / 1_000L).toInt().coerceIn(1, totalSeconds)
            if (remainingSec != lastPublished) {
                lastPublished = remainingSec
                val elapsedSec = (totalSeconds - remainingSec).coerceAtLeast(0)
                ProxyTimerStateHolder.updatePhase(
                    phase = phase,
                    remainingSeconds = remainingSec,
                    totalPhaseSeconds = totalSeconds,
                    completedCycles = completedCycles,
                )
                onSecondTick(remainingSec, elapsedSec)
                updateNotification(ProxyTimerStateHolder.state.value)
            }

            delay(minOf(TICK_MS, remainingMs))
        }
        return true
    }

    private suspend fun showToast(message: String) {
        withContext(Dispatchers.Main) {
            Toast.makeText(this@ProxyTimerService, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun cancelJobs() {
        clickBurstJob?.cancel()
        clickBurstJob = null
        loopJob?.cancel()
        loopJob = null
        AutoClickerStateHolder.setTimerRunningProfileIds(emptySet())
        AutoClickerStateHolder.setActiveClickTarget(null)
    }

    private fun stopTimerAndSelf() {
        cancelJobs()
        ProxyTimerStateHolder.reset()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService<NotificationManager>() ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.timer_notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.timer_notif_channel_desc)
            setShowBadge(false)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(state: ProxyTimerState): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            20,
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_TIMER, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val stopIntent = PendingIntent.getService(
            this,
            21,
            Intent(this, ProxyTimerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val phaseText = when (state.phase) {
            TimerPhase.WAITING_INITIAL -> getString(R.string.timer_phase_waiting_initial, state.remainingSeconds)
            TimerPhase.CONNECTED_COUNTDOWN -> getString(R.string.timer_phase_connected, state.remainingSeconds)
            TimerPhase.DISCONNECTED_COUNTDOWN -> getString(R.string.timer_phase_disconnected, state.remainingSeconds)
            TimerPhase.IDLE -> getString(R.string.timer_status_idle)
        }

        val fullText = if (state.isClicking) {
            "$phaseText · ${getString(R.string.clicker_active_badge, state.clickRemainingSeconds)}"
        } else {
            phaseText
        }

        val cycleSuffix = if (state.completedCycles > 0) {
            " · " + getString(R.string.timer_cycle_badge, state.completedCycles + 1)
        } else {
            ""
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.timer_notif_title) + cycleSuffix)
            .setContentText(fullText)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(
                R.drawable.ic_notification,
                getString(R.string.timer_action_stop),
                stopIntent,
            )
            .build()
    }

    private fun enterForeground(state: ProxyTimerState) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(state), type)
    }

    private fun updateNotification(state: ProxyTimerState) {
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        getSystemService<NotificationManager>()?.notify(NOTIFICATION_ID, buildNotification(state))
    }

    companion object {
        private const val TAG = "ProxyTimerService"

        private const val CHANNEL_ID = "proxy_timer"
        private const val NOTIFICATION_ID = 1003

        private const val ACTION_START = "tech.xvanturing.freeproxy.action.TIMER_START"
        private const val ACTION_STOP = "tech.xvanturing.freeproxy.action.TIMER_STOP"

        private const val TICK_MS = 250L
        private const val MIN_TARGET_DELAY_MS = 40L
        private const val VPN_ERROR_GRACE_MS = 1_500L

        fun start(context: Context) {
            val intent = Intent(context, ProxyTimerService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ProxyTimerService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
