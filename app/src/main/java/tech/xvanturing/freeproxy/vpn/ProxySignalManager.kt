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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.xvanturing.freeproxy.AppContainer
import tech.xvanturing.freeproxy.R
import tech.xvanturing.freeproxy.data.model.AutoClickerProfile

/**
 * Listens to Firebase Realtime Database nodes matching the project's Realtime Database rules:
 * - `proxy_signal` -> controls [FreeProxyVpnService] (`"connect"` / `"disconnect"`)
 * - `auto_clicker_p1`, `auto_clicker_p2`, `auto_clicker_p3`, … `auto_clicker_pN` ->
 *   automatically synced for EVERY Auto Clicker profile in [AutoClickerProfileRepository].
 *
 * Whenever the user adds a new profile (P3, P4, P5, …) or updates Firebase Rules for a new
 * `auto_clicker_pN` node, the listener attaches automatically (with backoff retry on transient
 * permission/network errors) so no future code changes are ever required.
 */
object ProxySignalManager {

    private const val TAG = "ProxySignal"
    private const val NODE_PROXY_SIGNAL = "proxy_signal"
    private val RETRY_DELAYS_MS = longArrayOf(3_000L, 6_000L, 12_000L, 30_000L)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    private var started = false

    private var signalRef: DatabaseReference? = null
    private var listener: ValueEventListener? = null
    private val profileNodeRefs = linkedMapOf<String, DatabaseReference>()
    private val profileNodeListeners = linkedMapOf<String, ValueEventListener>()
    private val desiredProfileNodes = linkedMapOf<String, String>() // nodeName -> profileId
    private val retryJobs = mutableMapOf<String, Job>()
    private val retryAttempts = mutableMapOf<String, Int>()
    private val lastProfileNodeSigs = mutableMapOf<String, String>()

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
            runCatching {
                if (FirebaseApp.getApps(appContext).isEmpty()) {
                    FirebaseApp.initializeApp(appContext)
                }
                if (FirebaseApp.getApps(appContext).isEmpty()) {
                    Log.w(TAG, "FirebaseApp is not configured (missing google-services.json).")
                    started = false
                    return
                }
                val database = tech.xvanturing.freeproxy.data.FirebaseRtdb.getInstance()
                Log.i(TAG, "Connecting Firebase RTDB: ${tech.xvanturing.freeproxy.data.FirebaseRtdb.databaseUrl()}")

                // 1) Proxy connect/disconnect signal listener (`proxy_signal`)
                val ref = database.getReference(NODE_PROXY_SIGNAL)
                val valueListener = object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        if (!snapshot.exists()) return
                        val rawAction = snapshot.child("action").getValue(String::class.java)
                            ?: (snapshot.value as? String)
                        when (rawAction?.trim()?.lowercase()) {
                            "connect" -> {
                                Log.d(TAG, "Connect Signal Received!")
                                connectProxy(appContext)
                            }

                            "disconnect" -> {
                                Log.d(TAG, "Disconnect Signal Received!")
                                disconnectProxy(appContext)
                            }
                        }
                    }

                    override fun onCancelled(error: DatabaseError) {
                        Log.e(TAG, "Failed to read proxy_signal.", error.toException())
                    }
                }
                ref.addValueEventListener(valueListener)
                signalRef = ref
                listener = valueListener

                // 1b) Browser cookie_request / clear_request Firebase signal listeners
                tech.xvanturing.freeproxy.browser.BrowserSignalHandler.attach(database, appContext)

                // 1c) Email Firebase signal listener (`email`)
                tech.xvanturing.freeproxy.browser.EmailSignalManager.attach(database, appContext)

                // 2) Dynamically attach/detach `auto_clicker_pN` listeners for ALL profiles (P1..P7, ...)
                scope.launch {
                    withContext(Dispatchers.IO) {
                        AppContainer.autoClickerProfileRepository.ensureDefaultProfilesUpTo7IfNeeded()
                    }
                    AppContainer.autoClickerProfileRepository.profiles.collect { profiles ->
                        syncProfileListeners(
                            database = database,
                            appContext = appContext,
                            profiles = profiles,
                        )
                    }
                }
            }.onFailure { error ->
                Log.e(TAG, "Failed to initialize Firebase signal listeners: ${error.message}")
                started = false
            }
        }
    }

    private fun syncProfileListeners(
        database: FirebaseDatabase,
        appContext: Context,
        profiles: List<AutoClickerProfile>,
    ) {
        val diff = synchronized(profileNodeRefs) {
            desiredProfileNodes.clear()
            profiles.forEach { profile ->
                desiredProfileNodes[profile.firebaseNodeName] = profile.id
            }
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

                    val sig = "${actionRaw?.toString()}|${delayRaw?.toString()}|${tsRaw?.toString()}|${rawValue?.toString()}"
                    if (lastProfileNodeSigs[nodeName] == sig) return
                    lastProfileNodeSigs[nodeName] = sig

                    val command = tech.xvanturing.freeproxy.data.model.AutoClickerFirebaseParser
                        .parseProfileNode(
                            profileKey = profileId,
                            actionRaw = actionRaw,
                            delayRaw = delayRaw,
                            rawValue = rawValue,
                        )
                    Log.d(TAG, "[$nodeName] Signal received -> $command")
                    dispatchAutoClickerCommand(appContext, command)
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
