package tech.xvanturing.freeproxy.browser

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

enum class UserAgentMode(val key: String) {
    DEFAULT("default"),
    CUSTOM("custom"),
    RANDOMIZE("randomize");

    companion object {
        fun fromKey(key: String?): UserAgentMode =
            entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

enum class UserAgentPoolType(val key: String) {
    MOBILE("mobile"),
    DESKTOP("desktop"),
    ALL("all");

    companion object {
        fun fromKey(key: String?): UserAgentPoolType =
            entries.firstOrNull { it.key == key } ?: MOBILE
    }
}

data class UserAgentState(
    val mode: UserAgentMode = UserAgentMode.DEFAULT,
    val poolType: UserAgentPoolType = UserAgentPoolType.MOBILE,
    val customUserAgent: String = "",
    val activeRandomUserAgent: String = "",
    val intervalMinutes: Int = 5,
    val lastRotatedAtMs: Long = 0L,
    val rotateOnClearRequest: Boolean = true,
) {
    val nextRotateAtMs: Long
        get() = if (mode == UserAgentMode.RANDOMIZE && intervalMinutes > 0 && lastRotatedAtMs > 0L) {
            lastRotatedAtMs + intervalMinutes * 60_000L
        } else {
            0L
        }
}

/**
 * Manages browser User-Agent overrides, randomization across realistic modern browser/device UAs,
 * and automatic rotation every N minutes.
 */
object UserAgentManager {

    private const val PREF_NAME = "sra_user_agent_prefs"
    private const val KEY_MODE = "ua_mode"
    private const val KEY_POOL = "ua_pool"
    private const val KEY_CUSTOM = "ua_custom"
    private const val KEY_ACTIVE_RANDOM = "ua_active_random"
    private const val KEY_INTERVAL_MIN = "ua_interval_minutes"
    private const val KEY_LAST_ROTATED = "ua_last_rotated_ms"
    private const val KEY_ROTATE_ON_CLEAR_REQ = "ua_rotate_on_clear_request"

    val INTERVAL_PRESETS_MINUTES = listOf(1, 2, 5, 10, 15, 30, 60)

    private val FALLBACK_ANDROID_USER_AGENTS: List<String> = listOf(
        "Mozilla/5.0 (Linux; Android 15; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Mobile Safari/537.36",
        "Mozilla/5.0 (Linux; Android 14; Pixel 9 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36",
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36",
        "Mozilla/5.0 (Linux; Android 14; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Mobile Safari/537.36",
        "Mozilla/5.0 (Linux; Android 13; SM-A546B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
        "Mozilla/5.0 (Linux; Android 14; 23127PN0CG) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36",
        "Mozilla/5.0 (Linux; Android 14; CPH2581) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36",
        "Mozilla/5.0 (Linux; Android 14; RMX3851) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Mobile Safari/537.36",
        "Mozilla/5.0 (Linux; Android 13; V2250) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36",
        "Mozilla/5.0 (Linux; Android 14; SM-G998B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
        "Mozilla/5.0 (Android 14; Mobile; rv:136.0) Gecko/136.0 Firefox/136.0",
        "Mozilla/5.0 (Linux; Android 14; SM-S921B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36 EdgA/133.0.0.0",
    )

    private const val ANDROID_UA_ASSET_FILE = "android_user_agents.txt"

    @Volatile
    private var loadedAndroidUserAgents: List<String>? = null

    /** Returns the full Android User-Agent pool (1000 unique strings loaded from assets). */
    val MOBILE_USER_AGENTS: List<String>
        get() = loadedAndroidUserAgents ?: FALLBACK_ANDROID_USER_AGENTS

    fun getAndroidUserAgents(context: Context): List<String> {
        loadedAndroidUserAgents?.let { return it }
        synchronized(this) {
            loadedAndroidUserAgents?.let { return it }
            val loaded = runCatching {
                context.applicationContext.assets.open(ANDROID_UA_ASSET_FILE)
                    .bufferedReader(Charsets.UTF_8)
                    .useLines { lines ->
                        lines.map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .distinct()
                            .toList()
                    }
            }.getOrNull().orEmpty()
            val finalList = loaded.ifEmpty { FALLBACK_ANDROID_USER_AGENTS }
            loadedAndroidUserAgents = finalList
            return finalList
        }
    }

    val DESKTOP_USER_AGENTS: List<String> = listOf(
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36 Edg/134.0.0.0",
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_7_2) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.2 Safari/605.1.15",
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36",
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:136.0) Gecko/20100101 Firefox/136.0",
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var appContextRef: Context? = null
    private var rotationRunnable: Runnable? = null

    private val _state = MutableStateFlow(UserAgentState())
    val state: StateFlow<UserAgentState> = _state.asStateFlow()

    @JvmStatic
    fun init(context: Context) {
        val appContext = context.applicationContext
        appContextRef = appContext
        getAndroidUserAgents(appContext)
        val prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val loaded = UserAgentState(
            mode = UserAgentMode.fromKey(prefs.getString(KEY_MODE, UserAgentMode.DEFAULT.key)),
            poolType = UserAgentPoolType.fromKey(prefs.getString(KEY_POOL, UserAgentPoolType.MOBILE.key)),
            customUserAgent = prefs.getString(KEY_CUSTOM, "").orEmpty(),
            activeRandomUserAgent = prefs.getString(KEY_ACTIVE_RANDOM, "").orEmpty(),
            intervalMinutes = prefs.getInt(KEY_INTERVAL_MIN, 5).coerceIn(1, 1440),
            lastRotatedAtMs = prefs.getLong(KEY_LAST_ROTATED, 0L),
            rotateOnClearRequest = prefs.getBoolean(KEY_ROTATE_ON_CLEAR_REQ, true),
        )
        _state.value = loaded
        if (loaded.mode == UserAgentMode.RANDOMIZE) {
            if (loaded.activeRandomUserAgent.isBlank()) {
                rotateNow(appContext, reloadWebView = false)
            } else {
                checkDueRotation(appContext, reloadWebView = false)
                scheduleNextTick(appContext)
            }
        }
    }

    private fun save(context: Context, newState: UserAgentState) {
        _state.value = newState
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, newState.mode.key)
            .putString(KEY_POOL, newState.poolType.key)
            .putString(KEY_CUSTOM, newState.customUserAgent)
            .putString(KEY_ACTIVE_RANDOM, newState.activeRandomUserAgent)
            .putInt(KEY_INTERVAL_MIN, newState.intervalMinutes)
            .putLong(KEY_LAST_ROTATED, newState.lastRotatedAtMs)
            .putBoolean(KEY_ROTATE_ON_CLEAR_REQ, newState.rotateOnClearRequest)
            .apply()
    }

    fun setRotateOnClearRequest(context: Context, enabled: Boolean) {
        save(context, _state.value.copy(rotateOnClearRequest = enabled))
    }

    fun setMode(context: Context, mode: UserAgentMode) {
        val current = _state.value
        val updated = current.copy(mode = mode)
        save(context, updated)
        if (mode == UserAgentMode.RANDOMIZE) {
            rotateNow(context, reloadWebView = false)
        } else {
            cancelScheduledTick()
        }
        applyToActiveWebView()
    }

    fun setPoolType(context: Context, poolType: UserAgentPoolType) {
        val updated = _state.value.copy(poolType = poolType)
        save(context, updated)
        if (updated.mode == UserAgentMode.RANDOMIZE) {
            rotateNow(context, reloadWebView = true)
        }
    }

    fun setCustomUserAgent(context: Context, ua: String) {
        val updated = _state.value.copy(customUserAgent = ua.trim())
        save(context, updated)
        if (updated.mode == UserAgentMode.CUSTOM) {
            applyToActiveWebView()
        }
    }

    fun setIntervalMinutes(context: Context, minutes: Int) {
        val clamped = minutes.coerceIn(1, 1440)
        val updated = _state.value.copy(
            intervalMinutes = clamped,
            lastRotatedAtMs = if (_state.value.lastRotatedAtMs > 0L) _state.value.lastRotatedAtMs else System.currentTimeMillis(),
        )
        save(context, updated)
        if (updated.mode == UserAgentMode.RANDOMIZE) {
            scheduleNextTick(context)
        }
    }

    @JvmStatic
    fun rotateNow(context: Context, reloadWebView: Boolean = true): String {
        val current = _state.value
        val androidList = getAndroidUserAgents(context)
        val pool = when (current.poolType) {
            UserAgentPoolType.MOBILE -> androidList
            UserAgentPoolType.DESKTOP -> DESKTOP_USER_AGENTS
            UserAgentPoolType.ALL -> androidList + DESKTOP_USER_AGENTS
        }
        val candidates = pool.filter { it != current.activeRandomUserAgent }.ifEmpty { pool }
        val chosen = candidates[Random.nextInt(candidates.size)]
        val updated = current.copy(
            activeRandomUserAgent = chosen,
            lastRotatedAtMs = System.currentTimeMillis(),
        )
        save(context, updated)
        if (updated.mode == UserAgentMode.RANDOMIZE) {
            scheduleNextTick(context)
        }
        if (reloadWebView) {
            applyToActiveWebView()
        }
        return chosen
    }

    /**
     * Called when Firebase `clear_request` is received.
     * When [UserAgentState.rotateOnClearRequest] is enabled, switches to a new random UA
     * from the selected pool (1000 Android UAs by default) and applies it immediately.
     */
    @JvmStatic
    fun rotateOnClearRequestIfEnabled(context: Context): String? {
        if (appContextRef == null) {
            init(context)
        }
        val current = _state.value
        if (!current.rotateOnClearRequest) return null
        val androidList = getAndroidUserAgents(context)
        val pool = when (current.poolType) {
            UserAgentPoolType.MOBILE -> androidList
            UserAgentPoolType.DESKTOP -> DESKTOP_USER_AGENTS
            UserAgentPoolType.ALL -> androidList + DESKTOP_USER_AGENTS
        }
        val candidates = pool.filter { it != current.activeRandomUserAgent }.ifEmpty { pool }
        val chosen = candidates[Random.nextInt(candidates.size)]
        val updated = current.copy(
            mode = UserAgentMode.RANDOMIZE,
            activeRandomUserAgent = chosen,
            lastRotatedAtMs = System.currentTimeMillis(),
        )
        save(context, updated)
        scheduleNextTick(context)
        applyToActiveWebView()
        return chosen
    }

    @JvmStatic
    fun getEffectiveUserAgent(context: Context): String? {
        if (appContextRef == null) {
            init(context)
        }
        val s = _state.value
        return when (s.mode) {
            UserAgentMode.DEFAULT -> null
            UserAgentMode.CUSTOM -> s.customUserAgent.takeIf { it.isNotBlank() }
            UserAgentMode.RANDOMIZE -> {
                if (s.activeRandomUserAgent.isBlank() || isRotationDue(s)) {
                    rotateNow(context, reloadWebView = false)
                } else {
                    s.activeRandomUserAgent
                }
            }
        }
    }

    @JvmStatic
    fun getSummary(context: Context): String {
        if (appContextRef == null) init(context)
        val s = _state.value
        val count = when (s.poolType) {
            UserAgentPoolType.MOBILE -> getAndroidUserAgents(context).size
            UserAgentPoolType.DESKTOP -> DESKTOP_USER_AGENTS.size
            UserAgentPoolType.ALL -> getAndroidUserAgents(context).size + DESKTOP_USER_AGENTS.size
        }
        return when (s.mode) {
            UserAgentMode.DEFAULT -> "Default (${getAndroidUserAgents(context).size} Android UAs ready)"
            UserAgentMode.CUSTOM -> if (s.customUserAgent.isBlank()) "Custom (not set)" else "Custom UA active"
            UserAgentMode.RANDOMIZE -> "Randomize every ${s.intervalMinutes} min ($count UAs)"
        }
    }

    private fun isRotationDue(s: UserAgentState): Boolean {
        if (s.mode != UserAgentMode.RANDOMIZE || s.intervalMinutes <= 0) return false
        if (s.lastRotatedAtMs <= 0L) return true
        return System.currentTimeMillis() >= s.lastRotatedAtMs + s.intervalMinutes * 60_000L
    }

    private fun checkDueRotation(context: Context, reloadWebView: Boolean) {
        if (isRotationDue(_state.value)) {
            rotateNow(context, reloadWebView = reloadWebView)
        }
    }

    private fun scheduleNextTick(context: Context) {
        cancelScheduledTick()
        val s = _state.value
        if (s.mode != UserAgentMode.RANDOMIZE) return
        val intervalMs = s.intervalMinutes.coerceIn(1, 1440) * 60_000L
        val elapsed = (System.currentTimeMillis() - s.lastRotatedAtMs).coerceAtLeast(0L)
        val delayMs = (intervalMs - elapsed).coerceAtLeast(5_000L)

        val appCtx = context.applicationContext
        val r = Runnable {
            if (_state.value.mode == UserAgentMode.RANDOMIZE) {
                rotateNow(appCtx, reloadWebView = true)
            }
        }
        rotationRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun cancelScheduledTick() {
        rotationRunnable?.let { mainHandler.removeCallbacks(it) }
        rotationRunnable = null
    }

    private fun applyToActiveWebView() {
        mainHandler.post {
            val wv = BrowserRuntimeBridge.getActiveWebView() ?: return@post
            val ua = getEffectiveUserAgent(wv.context)
            runCatching {
                if (ua != null) {
                    wv.settings.userAgentString = ua
                } else if (wv is de.baumann.browser.view.NinjaWebView) {
                    wv.initPreferences(wv.url)
                }
            }
        }
    }
}
