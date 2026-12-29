package tech.xvanturing.freeproxy.vpn

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.xvanturing.freeproxy.AppContainer
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.data.model.AutoClickerProfile

/**
 * Concurrent multi-profile sequential auto-clicker controller triggered by Firebase
 * `auto_clicker` signals (`"profile1"`, `"profile2"`, `"start_click"`, `"start_all"`,
 * `"stop_click"`, `"stop_profile1"`, etc.) or the floating Play button.
 *
 * Each profile (`P1`, `P2`, …) runs in its own independent coroutine job so multiple profiles
 * can stay active and click concurrently whenever their signals arrive — starting `P2` does NOT
 * stop `P1`, and vice versa. Individual tap gestures are serialized via [tapMutex] so Android's
 * Accessibility gesture dispatcher never drops overlapping taps.
 */
object AutoClickerManager {

    private const val TAG = "AutoClicker"
    private const val MIN_DELAY_MS = 40L
    private const val CLICK_THROUGH_SETTLE_MS = 35L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    /** Active click jobs keyed by profile ID (e.g. `"profile1"`, `"profile2"`). */
    private val profileJobs = linkedMapOf<String, Job>()

    val isClicking: Boolean
        get() = profileJobs.values.any { it.isActive }

    fun isProfileRunning(profileId: String): Boolean =
        profileJobs[profileId]?.isActive == true

    fun startSequentialClick(
        context: Context,
        customDelayMillis: Long? = null,
        profileQuery: String? = null,
    ) {
        // When no specific profile is specified, run ALL profiles (P1, P2, …) simultaneously so
        // the user never has to switch profiles manually.
        if (profileQuery.isNullOrBlank()) {
            startAllProfiles(context = context, customDelayMillis = customDelayMillis)
            return
        }

        val appContext = context.applicationContext

        if (!AutoClickerStateHolder.isAccessibilityConnected.value) {
            showToast(appContext, appContext.getString(R.string.clicker_accessibility_required_toast))
            return
        }

        val overrideDelay = customDelayMillis?.coerceAtLeast(MIN_DELAY_MS)

        scope.launch {
            val matched = withContext(Dispatchers.IO) {
                AppContainer.autoClickerProfileRepository.findProfile(profileQuery)
            }
            if (matched == null) {
                showToast(
                    appContext,
                    appContext.getString(R.string.clicker_profile_not_found_toast, profileQuery),
                )
                return@launch
            }

            launchProfileClickLoop(
                appContext = appContext,
                targetProfile = matched,
                overrideDelay = overrideDelay,
            )
        }
    }

    fun startAllProfiles(
        context: Context,
        customDelayMillis: Long? = null,
    ) {
        val appContext = context.applicationContext

        if (!AutoClickerStateHolder.isAccessibilityConnected.value) {
            showToast(appContext, appContext.getString(R.string.clicker_accessibility_required_toast))
            return
        }

        val overrideDelay = customDelayMillis?.coerceAtLeast(MIN_DELAY_MS)
        scope.launch {
            val profiles = withContext(Dispatchers.IO) {
                AppContainer.autoClickerProfileRepository.snapshotProfiles()
            }
            var startedAny = false
            profiles.forEach { profile ->
                val points = resolveInitialPoints(profile)
                if (points.isNotEmpty()) {
                    startedAny = true
                    launchProfileClickLoop(
                        appContext = appContext,
                        targetProfile = profile,
                        overrideDelay = overrideDelay,
                        showStartToast = false,
                    )
                }
            }
            if (startedAny) {
                showToast(appContext, appContext.getString(R.string.clicker_remote_started))
            } else {
                showToast(appContext, appContext.getString(R.string.clicker_no_targets))
            }
        }
    }

    private fun launchProfileClickLoop(
        appContext: Context,
        targetProfile: AutoClickerProfile,
        overrideDelay: Long?,
        showStartToast: Boolean = true,
    ) {
        val initialTargets = resolveInitialPoints(targetProfile)
        if (initialTargets.isEmpty()) {
            showToast(appContext, appContext.getString(R.string.clicker_no_targets))
            return
        }

        val profileId = targetProfile.id
        // Cancel ONLY this profile's previous job so other profiles (e.g. P1 while P2 starts) keep running!
        profileJobs.remove(profileId)?.cancel()

        val wasAnyRunning = isClicking

        lateinit var job: Job
        job = scope.launch {
            try {
                syncRunningProfilesState()
                if (showStartToast) {
                    showToast(
                        appContext,
                        appContext.getString(R.string.clicker_remote_started_profile, targetProfile.name),
                    )
                }

                // Allow overlay targets to switch to FLAG_NOT_TOUCHABLE before the first tap.
                if (!wasAnyRunning) {
                    delay(CLICK_THROUGH_SETTLE_MS)
                }

                var index = 0
                Log.d(
                    TAG,
                    "Starting clicks for ${targetProfile.name} (${initialTargets.size} targets)" +
                        if (overrideDelay != null) " with custom delay ${overrideDelay}ms" else " with per-target delays",
                )

                while (isActive) {
                    val points = resolveCurrentPoints(
                        profileId = profileId,
                        fallbackPoints = initialTargets,
                    )
                    if (points.isEmpty() || !AutoClickerStateHolder.isAccessibilityConnected.value) {
                        break
                    }

                    if (index >= points.size) {
                        val autoLoop = withContext(Dispatchers.IO) {
                            AppContainer.proxyRepository.settings.first().clickAutoLoopEnabled
                        }
                        if (autoLoop) {
                            index = 0
                        } else {
                            Log.d(TAG, "[${targetProfile.shortBadge}] All buttons clicked! Stopping.")
                            break
                        }
                    }

                    val point = points[index]
                    Log.d(TAG, "Clicking [${targetProfile.shortBadge}] Button: ${point.id}")
                    AutoClickerStateHolder.performClickSerialized(
                        x = point.x,
                        y = point.y,
                        targetId = point.id,
                        profileId = profileId,
                    )
                    index++

                    if (index >= points.size) {
                        val autoLoop = withContext(Dispatchers.IO) {
                            AppContainer.proxyRepository.settings.first().clickAutoLoopEnabled
                        }
                        if (!autoLoop) {
                            Log.d(TAG, "[${targetProfile.shortBadge}] All buttons clicked! Stopping.")
                            break
                        }
                        index = 0
                    }

                    val waitMs = overrideDelay ?: point.delayMs.coerceAtLeast(MIN_DELAY_MS)
                    delay(waitMs)
                }
            } catch (_: CancellationException) {
                // Normal stop or profile restart
            } finally {
                if (profileJobs[profileId] === job) {
                    profileJobs.remove(profileId)
                }
                syncRunningProfilesState()
                if (profileJobs.isEmpty()) {
                    AutoClickerStateHolder.setActiveClickTarget(null)
                }
                Log.d(TAG, "Auto Clicker [${targetProfile.shortBadge}] Stopped.")
            }
        }

        profileJobs[profileId] = job
        syncRunningProfilesState()
    }

    private fun resolveInitialPoints(profile: AutoClickerProfile): List<ClickTargetPoint> {
        val liveForProfile = AutoClickerStateHolder.targetsByProfile.value[profile.id].orEmpty()
        return if (liveForProfile.isNotEmpty()) {
            liveForProfile
        } else {
            profile.targets.map { it.toClickTargetPoint() }
        }
    }

    private fun resolveCurrentPoints(
        profileId: String,
        fallbackPoints: List<ClickTargetPoint>,
    ): List<ClickTargetPoint> {
        val live = AutoClickerStateHolder.targetsByProfile.value[profileId].orEmpty()
        return if (live.isNotEmpty()) live else fallbackPoints
    }

    private fun syncRunningProfilesState() {
        val activeIds = profileJobs.filterValues { it.isActive }.keys.toSet()
        AutoClickerStateHolder.setRunningProfileIds(activeIds)
    }

    fun stopClicking(
        context: Context? = null,
        profileQuery: String? = null,
    ) {
        if (!profileQuery.isNullOrBlank()) {
            val appContext = context?.applicationContext
            scope.launch {
                val matched = withContext(Dispatchers.IO) {
                    AppContainer.autoClickerProfileRepository.findProfile(profileQuery)
                }
                val targetId = matched?.id ?: profileQuery.trim().lowercase()
                val removedJob = profileJobs.remove(targetId)
                val wasRunning = removedJob?.isActive == true
                removedJob?.cancel()
                syncRunningProfilesState()
                if (profileJobs.isEmpty()) {
                    AutoClickerStateHolder.setActiveClickTarget(null)
                }
                if (wasRunning && appContext != null) {
                    val label = matched?.name ?: profileQuery
                    showToast(
                        appContext,
                        appContext.getString(R.string.clicker_remote_stopped_profile, label),
                    )
                }
            }
            return
        }

        val wasRunning = isClicking || AutoClickerStateHolder.isRemoteClicking.value
        val jobs = profileJobs.values.toList()
        profileJobs.clear()
        jobs.forEach { it.cancel() }
        AutoClickerStateHolder.setRunningProfileIds(emptySet())
        AutoClickerStateHolder.setActiveClickTarget(null)
        Log.d(TAG, "Auto Clicker Stopped (all profiles).")
        if (wasRunning && context != null) {
            showToast(context.applicationContext, context.getString(R.string.clicker_remote_stopped))
        }
    }

    private fun showToast(context: Context, message: String) {
        mainHandler.post {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
}
