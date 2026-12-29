package tech.xvanturing.freeproxy.vpn

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.google.firebase.FirebaseApp
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import tech.xvanturing.freeproxy.AppContainer
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.browser.BrowserRuntimeBridge
import tech.xvanturing.freeproxy.browser.BrowserSignalHandler
import tech.xvanturing.freeproxy.browser.EmailSignalManager
import tech.xvanturing.freeproxy.data.FirebaseRestClient
import tech.xvanturing.freeproxy.data.FirebaseRtdb
import tech.xvanturing.freeproxy.data.model.AutoClickerFirebaseParser
import tech.xvanturing.freeproxy.data.model.AutoClickerProfile
import tech.xvanturing.freeproxy.hotreader.HotReaderAutoCopyManager
import java.util.concurrent.ConcurrentHashMap

/**
 * Listens to Firebase Realtime Database nodes matching the project's Realtime Database rules:
 * - `proxy_signal` -> controls [FreeProxyVpnService] (`"connect"` / `"disconnect"`)
 * - `auto_clicker_p1` .. `auto_clicker_pN` -> synced for every Auto Clicker profile
 * - `cookie_request` / `clear_request` -> routed to [BrowserSignalHandler]
 * - `email` -> routed to [EmailSignalManager]
 * - `otp_signal` -> routed to [HotReaderAutoCopyManager]
 *
 * Uses the Firebase Android SDK WebSocket listener as primary transport and automatically
 * falls back to lightweight ETag-based HTTPS REST polling when the WebSocket is disconnected.
 */
object ProxySignalManager {

    private const val TAG = "ProxySignal"
    private const val NODE_PROXY_SIGNAL = "proxy_signal"
    private const val REST_POLL_INTERVAL_MS = 2_500L
    private val RETRY_DELAYS_MS = longArrayOf(3_000L, 6_000L, 12_000L, 30_000L)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    private var started = false

    @Volatile
    private var sdkConnected = false

    @Volatile
    private var lastProxySig: String = ""

    private var signalRef: DatabaseReference? = null
    private var listener: ValueEventListener? = null
    private var connectedRef: DatabaseReference? = null
    private var connectedListener: ValueEventListener? = null
    private var restFallbackJob: Job? = null
    private var proxyRetryJob: Job? = null
    private var proxyRetryAttempt = 0

    private val profileNodeRefs = linkedMapOf<String, DatabaseReference>()
    private val profileNodeListeners = linkedMapOf<String, ValueEventListener>()
    private val desiredProfileNodes = linkedMapOf<String, String>() // nodeName -> profileId
    private val retryJobs = mutableMapOf<String, Job>()
    private val retryAttempts = mutableMapOf<String, Int>()
    private val lastProfileNodeSigs = ConcurrentHashMap<String, String>()
    private val restETags = ConcurrentHashMap<String, String>()

    internal data class ListenerSyncDiff(
        val toAttach: Map<String, String>,
        val toDetach: Set<String>,
    )

    internal fun computeListenerDiff(
        currentlyAttachedNodes: Set<String>,
        profiles: List<AutoClickerProfile>,
    ): ListenerSyncDiff {
        val desired = linkedMapOf<String, String>()
        profiles.forEach { profile ->
            desired[profile.firebaseNodeName] = profile.id
        }
        val toAttach = desired.filterKeys { it !in currentlyAttachedNodes }
        val toDetach = currentlyAttachedNodes.filterTo(linkedSetOf()) { it !in desired }
        return ListenerSyncDiff(toAttach = toAttach, toDetach = toDetach)
    }

    fun ensureStarted(context: Context) {
        if (started) return
        val appContext = context.applicationContext
        synchronized(this) {
            if (started) return
            started = true

            // Always start the HTTPS REST fallback watcher so signals still execute even if
            // WebSocket connections are blocked or FirebaseApp fails to initialize.
            startRestFallbackWatcher(appContext)

            // Ensure default P1..P7 profiles exist and keep desiredProfileNodes populated for both SDK & REST.
            scope.launch {
                withContext(Dispatchers.IO) {
                    AppContainer.autoClickerProfileRepository.ensureDefaultProfilesUpTo7IfNeeded()
                }
                val database = initializeFirebaseSdk(appContext)
                if (database != null) {
                    attachConnectedMonitor(database)
                    attachProxySignalListener(database, appContext)
                    BrowserSignalHandler.attach(database, appContext)
                    EmailSignalManager.attach(database, appContext)
                }
                AppContainer.autoClickerProfileRepository.profiles.collect { profiles ->
                    synchronized(profileNodeRefs) {
                        desiredProfileNodes.clear()
                        profiles.forEach { profile ->
                            desiredProfileNodes[profile.firebaseNodeName] = profile.id
                        }
                    }
                    if (database != null) {
                        syncProfileListeners(
                            database = database,
                            appContext = appContext,
                            profiles = profiles,
                        )
                    }
                }
            }
        }
    }

    private fun initializeFirebaseSdk(appContext: Context): FirebaseDatabase? {
        return runCatching {
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                FirebaseApp.initializeApp(appContext)
            }
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                Log.w(TAG, "FirebaseApp not configured; using HTTPS REST fallback only.")
                BrowserRuntimeBridge.updateSignalStatus {
                    it.copy(listening = true, lastMessage = "Using HTTPS REST fallback (no google-services.json)")
                }
                return null
            }
            val database = FirebaseRtdb.getInstance()
            runCatching { database.goOnline() }
            Log.i(TAG, "Connecting Firebase RTDB: ${FirebaseRtdb.databaseUrl()}")
            database
        }.onFailure { error ->
            Log.e(TAG, "Firebase SDK init failed (${error.message}); using HTTPS REST fallback.")
            BrowserRuntimeBridge.updateSignalStatus {
                it.copy(listening = true, lastMessage = "REST fallback active (${error.message})")
            }
        }.getOrNull()
    }

    private fun attachConnectedMonitor(database: FirebaseDatabase) {
        if (connectedListener != null) return
        val ref = database.getReference(".info/connected")
        val monitor = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val connected = snapshot.getValue(Boolean::class.java) == true
                sdkConnected = connected
                Log.i(TAG, "Firebase RTDB SDK connected=$connected (${FirebaseRtdb.databaseUrl()})")
                BrowserRuntimeBridge.updateSignalStatus {
                    it.copy(
                        listening = true,
                        lastMessage = if (connected) {
                            "Connected to Firebase RTDB (live)"
                        } else {
                            "SDK reconnecting… HTTPS REST fallback active"
                        },
                    )
                }
            }

            override fun onCancelled(error: DatabaseError) {
                sdkConnected = false
            }
        }
        ref.addValueEventListener(monitor)
        connectedRef = ref
        connectedListener = monitor
    }

    private fun attachProxySignalListener(database: FirebaseDatabase, appContext: Context) {
        synchronized(this) {
            if (listener != null) return
            proxyRetryJob?.cancel()
            val ref = database.getReference(NODE_PROXY_SIGNAL)
            val valueListener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    proxyRetryAttempt = 0
                    if (!snapshot.exists()) return
                    val actionRaw = snapshot.child("action").value
                        ?: snapshot.child("command").value
                        ?: snapshot.child("status").value
                        ?: snapshot.child("state").value
                        ?: snapshot.child("connect").value
                    val tsRaw = snapshot.child("ts").value
                        ?: snapshot.child("timestamp").value
                        ?: snapshot.child("updatedAt").value
                    handleProxySignal(
                        appContext = appContext,
                        actionRaw = actionRaw,
                        rawValue = snapshot.value,
                        tsRaw = tsRaw,
                    )
                }

                override fun onCancelled(error: DatabaseError) {
                    Log.e(TAG, "Failed to read proxy_signal (${error.message}); will retry.")
                    synchronized(this@ProxySignalManager) {
                        if (listener === this) {
                            signalRef = null
                            listener = null
                        }
                    }
                    val delayMs = RETRY_DELAYS_MS[proxyRetryAttempt.coerceAtMost(RETRY_DELAYS_MS.lastIndex)]
                    proxyRetryAttempt++
                    proxyRetryJob = scope.launch {
                        delay(delayMs)
                        attachProxySignalListener(database, appContext)
                    }
                }
            }
            ref.addValueEventListener(valueListener)
            signalRef = ref
            listener = valueListener
        }
    }

    private fun handleProxySignal(
        appContext: Context,
        actionRaw: Any?,
        rawValue: Any?,
        tsRaw: Any?,
    ) {
        val sig = "${actionRaw?.toString()}|${tsRaw?.toString()}|${rawValue?.toString()}"
        synchronized(this) {
            if (sig == lastProxySig) return
            lastProxySig = sig
        }

        val normalized = when {
            actionRaw is Boolean -> if (actionRaw) "connect" else "disconnect"
            rawValue is Boolean -> if (rawValue) "connect" else "disconnect"
            actionRaw is Number -> if (actionRaw.toLong() > 0L) "connect" else "disconnect"
            rawValue is Number -> if (rawValue.toLong() > 0L) "connect" else "disconnect"
            else -> (actionRaw?.toString() ?: (rawValue as? String))?.trim()?.lowercase().orEmpty()
        }

        when (normalized) {
            "connect", "on", "start", "true", "1", "enable", "enabled" -> {
                Log.d(TAG, "Connect Signal Received!")
                connectProxy(appContext)
            }

            "disconnect", "off", "stop", "false", "0", "disable", "disabled" -> {
                Log.d(TAG, "Disconnect Signal Received!")
                disconnectProxy(appContext)
            }
        }
    }

    private fun handleProxySignalFromJson(appContext: Context, rawJson: String?) {
        if (rawJson.isNullOrBlank() || rawJson.trim() == "null") return
        val trimmed = rawJson.trim()
        runCatching {
            if (trimmed.startsWith("{")) {
                val obj = JSONObject(trimmed)
                val actionRaw: Any? = listOf("action", "command", "status", "state", "connect")
                    .firstOrNull { obj.has(it) && !obj.isNull(it) }
                    ?.let { obj.opt(it) }
                val tsRaw: Any? = listOf("ts", "timestamp", "updatedAt")
                    .firstOrNull { obj.has(it) && !obj.isNull(it) }
                    ?.let { obj.opt(it) }
                handleProxySignal(appContext, actionRaw, trimmed, tsRaw)
            } else {
                val cleaned = trimmed.trim('"')
                val value: Any = when (cleaned.lowercase()) {
                    "true" -> true
                    "false" -> false
                    else -> cleaned.toLongOrNull() ?: cleaned
                }
                handleProxySignal(appContext, null, value, null)
            }
        }
    }

    private fun handleProfileNodeFromJson(
        nodeName: String,
        profileId: String,
        appContext: Context,
        rawJson: String?,
    ) {
        if (rawJson.isNullOrBlank() || rawJson.trim() == "null") return
        val trimmed = rawJson.trim()
        runCatching {
            val actionRaw: Any?
            val delayRaw: Any?
            val tsRaw: Any?
            val rawValue: Any?
            if (trimmed.startsWith("{")) {
                val obj = JSONObject(trimmed)
                actionRaw = listOf("action", "command", "status", "state", "running", "enabled")
                    .firstOrNull { obj.has(it) && !obj.isNull(it) }
                    ?.let { obj.opt(it) }
                delayRaw = listOf("delay", "delay_ms")
                    .firstOrNull { obj.has(it) && !obj.isNull(it) }
                    ?.let { obj.opt(it) }
                tsRaw = listOf("timestamp", "ts", "updatedAt")
                    .firstOrNull { obj.has(it) && !obj.isNull(it) }
                    ?.let { obj.opt(it) }
                rawValue = trimmed
            } else {
                val cleaned = trimmed.trim('"')
                actionRaw = null
                delayRaw = null
                tsRaw = null
                rawValue = when (cleaned.lowercase()) {
                    "true" -> true
                    "false" -> false
                    else -> cleaned.toLongOrNull() ?: cleaned
                }
            }
            dispatchProfileNode(nodeName, profileId, appContext, actionRaw, delayRaw, tsRaw, rawValue)
        }
    }

    private fun dispatchProfileNode(
        nodeName: String,
        profileId: String,
        appContext: Context,
        actionRaw: Any?,
        delayRaw: Any?,
        tsRaw: Any?,
        rawValue: Any?,
    ) {
        val sig = "${actionRaw?.toString()}|${delayRaw?.toString()}|${tsRaw?.toString()}|${rawValue?.toString()}"
        if (lastProfileNodeSigs.put(nodeName, sig) == sig) return

        val command = AutoClickerFirebaseParser.parseProfileNode(
            profileKey = profileId,
            actionRaw = actionRaw,
            delayRaw = delayRaw,
            rawValue = rawValue,
        )
        Log.d(TAG, "[$nodeName] Signal received -> $command")
        dispatchAutoClickerCommand(appContext, command)
    }

    private fun startRestFallbackWatcher(appContext: Context) {
        restFallbackJob?.cancel()
        restFallbackJob = scope.launch(Dispatchers.IO) {
            // Brief grace window so the WebSocket SDK gets first chance on startup.
            delay(2_000L)
            while (isActive) {
                if (!sdkConnected) {
                    pollNodesViaRest(appContext)
                }
                delay(REST_POLL_INTERVAL_MS)
            }
        }
    }

    private fun pollNodesViaRest(appContext: Context) {
        val fetchNode: (String, (String) -> Unit) -> Unit = { node, onBody ->
            val res = FirebaseRestClient.getNode(node, restETags[node])
            if (!res.notModified && res.body != null) {
                res.eTag?.let { restETags[node] = it }
                onBody(res.body)
            } else if (res.errorMessage != null) {
                Log.w(TAG, "REST poll $node error: ${res.errorMessage}")
            }
        }

        fetchNode(NODE_PROXY_SIGNAL) { handleProxySignalFromJson(appContext, it) }
        fetchNode("cookie_request") { BrowserSignalHandler.handleCookieRequestFromJson(appContext, it) }
        fetchNode("clear_request") { BrowserSignalHandler.handleClearRequestFromJson(appContext, it) }
        fetchNode("email") { EmailSignalManager.handleEmailFromJson(appContext, it) }
        fetchNode("otp_signal") { HotReaderAutoCopyManager.handleOtpSignalFromJson(appContext, it) }

        val profileNodes = synchronized(profileNodeRefs) {
            desiredProfileNodes.entries.map { it.key to it.value }
        }
        profileNodes.forEach { (nodeName, profileId) ->
            fetchNode(nodeName) { body ->
                handleProfileNodeFromJson(nodeName, profileId, appContext, body)
            }
        }
    }

    private fun syncProfileListeners(
        database: FirebaseDatabase,
        appContext: Context,
        profiles: List<AutoClickerProfile>,
    ) {
        val diff = synchronized(profileNodeRefs) {
            computeListenerDiff(
                currentlyAttachedNodes = profileNodeRefs.keys.toSet(),
                profiles = profiles,
            )
        }

        diff.toDetach.forEach { nodeName ->
            detachProfileNodeListener(nodeName)
        }
        diff.toAttach.forEach { (nodeName, profileId) ->
            attachProfileNodeListener(
                database = database,
                appContext = appContext,
                nodeName = nodeName,
                profileId = profileId,
            )
        }
    }

    private fun attachProfileNodeListener(
        database: FirebaseDatabase,
        appContext: Context,
        nodeName: String,
        profileId: String,
    ) {
        synchronized(profileNodeRefs) {
            if (profileNodeRefs.containsKey(nodeName)) return
            if (!desiredProfileNodes.containsKey(nodeName)) return
            retryJobs.remove(nodeName)?.cancel()

            val nodeRef = database.getReference(nodeName)
            val nodeListener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    synchronized(profileNodeRefs) {
                        retryAttempts.remove(nodeName)
                    }
                    if (!snapshot.exists()) return
                    val actionRaw = snapshot.child("action").value
                        ?: snapshot.child("command").value
                        ?: snapshot.child("status").value
                        ?: snapshot.child("state").value
                        ?: snapshot.child("running").value
                        ?: snapshot.child("enabled").value
                    val delayRaw = snapshot.child("delay").value
                        ?: snapshot.child("delay_ms").value
                    val tsRaw = snapshot.child("timestamp").value
                        ?: snapshot.child("ts").value
                        ?: snapshot.child("updatedAt").value
                    val rawValue = snapshot.value

                    dispatchProfileNode(nodeName, profileId, appContext, actionRaw, delayRaw, tsRaw, rawValue)
                }

                override fun onCancelled(error: DatabaseError) {
                    Log.w(TAG, "Failed to read $nodeName (${error.message}); will retry while profile exists.")
                    val retryDelayMs: Long?
                    val latestProfileId: String?
                    synchronized(profileNodeRefs) {
                        if (profileNodeListeners[nodeName] === this) {
                            profileNodeRefs.remove(nodeName)
                            profileNodeListeners.remove(nodeName)
                        }
                        latestProfileId = desiredProfileNodes[nodeName]
                        if (latestProfileId != null) {
                            val attempt = retryAttempts[nodeName] ?: 0
                            retryAttempts[nodeName] = attempt + 1
                            retryDelayMs = RETRY_DELAYS_MS[attempt.coerceAtMost(RETRY_DELAYS_MS.lastIndex)]
                        } else {
                            retryAttempts.remove(nodeName)
                            retryDelayMs = null
                        }
                    }
                    if (latestProfileId != null && retryDelayMs != null) {
                        scheduleRetry(
                            database = database,
                            appContext = appContext,
                            nodeName = nodeName,
                            profileId = latestProfileId,
                            delayMs = retryDelayMs,
                        )
                    }
                }
            }
            nodeRef.addValueEventListener(nodeListener)
            profileNodeRefs[nodeName] = nodeRef
            profileNodeListeners[nodeName] = nodeListener
            Log.d(TAG, "Attached Firebase listener for $nodeName ($profileId)")
        }
    }

    private fun scheduleRetry(
        database: FirebaseDatabase,
        appContext: Context,
        nodeName: String,
        profileId: String,
        delayMs: Long,
    ) {
        synchronized(profileNodeRefs) {
            retryJobs.remove(nodeName)?.cancel()
            retryJobs[nodeName] = scope.launch {
                delay(delayMs)
                attachProfileNodeListener(
                    database = database,
                    appContext = appContext,
                    nodeName = nodeName,
                    profileId = profileId,
                )
            }
        }
    }

    private fun detachProfileNodeListener(nodeName: String) {
        synchronized(profileNodeRefs) {
            retryJobs.remove(nodeName)?.cancel()
            retryAttempts.remove(nodeName)
            val ref = profileNodeRefs.remove(nodeName)
            val nodeListener = profileNodeListeners.remove(nodeName)
            if (ref != null && nodeListener != null) {
                runCatching { ref.removeEventListener(nodeListener) }
            }
            lastProfileNodeSigs.remove(nodeName)
            restETags.remove(nodeName)
            Log.d(TAG, "Detached Firebase listener for $nodeName")
        }
    }

    private fun dispatchAutoClickerCommand(
        appContext: Context,
        command: tech.xvanturing.freeproxy.data.model.AutoClickerFirebaseCommand?,
    ) {
        when (command) {
            is tech.xvanturing.freeproxy.data.model.AutoClickerFirebaseCommand.StartClick -> {
                Log.d(
                    TAG,
                    "Start Click Signal Received! profile=${command.profileQuery ?: "active"} delay=${command.customDelayMs}",
                )
                AutoClickerManager.startSequentialClick(
                    context = appContext,
                    customDelayMillis = command.customDelayMs,
                    profileQuery = command.profileQuery,
                )
            }

            is tech.xvanturing.freeproxy.data.model.AutoClickerFirebaseCommand.StartAll -> {
                Log.d(TAG, "Start All Profiles Signal Received! delay=${command.customDelayMs}")
                AutoClickerManager.startAllProfiles(
                    context = appContext,
                    customDelayMillis = command.customDelayMs,
                )
            }

            is tech.xvanturing.freeproxy.data.model.AutoClickerFirebaseCommand.StopClick -> {
                Log.d(TAG, "Stop Click Signal Received! profile=${command.profileQuery ?: "all"}")
                AutoClickerManager.stopClicking(
                    context = appContext,
                    profileQuery = command.profileQuery,
                )
            }

            null -> Unit
        }
    }

    private fun connectProxy(context: Context) {
        scope.launch {
            val (profile, settings) = withContext(Dispatchers.IO) {
                AppContainer.proxyRepository.snapshot()
            }
            if (profile == null || profile.host.isBlank()) {
                showToast(context, context.getString(R.string.floating_no_profile_toast))
                return@launch
            }

            if (settings.browserOnlyProxy) {
                runCatching {
                    FreeProxyVpnService.start(context)
                    showToast(context, "Connecting browser-only proxy…")
                }.onFailure { error ->
                    Log.w(TAG, "Unable to start browser-only proxy from signal: ${error.message}")
                }
                return@launch
            }

            val prepareIntent = VpnService.prepare(context)
            if (prepareIntent == null) {
                runCatching {
                    FreeProxyVpnService.start(context)
                    showToast(context, context.getString(R.string.proxy_signal_connecting))
                }.onFailure { error ->
                    Log.w(TAG, "Unable to start VPN service from signal: ${error.message}")
                }
            } else {
                showToast(context, context.getString(R.string.proxy_signal_connecting))
                runCatching {
                    context.startActivity(
                        Intent(context, VpnPermissionActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.onFailure { error ->
                    Log.w(TAG, "Unable to launch VPN permission prompt: ${error.message}")
                }
            }
        }
    }

    private fun disconnectProxy(context: Context) {
        if (VpnStateHolder.state.value.isActive) {
            runCatching {
                FreeProxyVpnService.stop(context)
            }.onFailure { error ->
                Log.w(TAG, "Unable to stop VPN service from signal: ${error.message}")
            }
        }
        showToast(context, context.getString(R.string.proxy_signal_disconnected))
    }

    private fun showToast(context: Context, message: String) {
        mainHandler.post {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
}
