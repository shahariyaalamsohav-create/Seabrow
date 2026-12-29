package tech.xvanturing.freeproxy.browser

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener

/**
 * Listens to Firebase Realtime Database browser signals:
 * - `cookie_request` -> reads current WebView cookies via CookieManager.getCookie() (incl. HttpOnly)
 *   and writes `cookie_result` + `cookie_list`
 * - `clear_request` -> runs CookieManager.removeAllCookies() + WebStorage.deleteAllData() + cache clear
 *   and writes `clear_done` with `{ ts, ok: true }`
 */
object BrowserSignalHandler {

    private const val TAG = "BrowserSignal"
    private const val PREF_NAME = "sra_browser_signal_state"
    private const val KEY_LAST_COOKIE_TS = "last_cookie_req_ts"
    private const val KEY_LAST_CLEAR_TS = "last_clear_req_ts"

    private const val NODE_COOKIE_REQUEST = "cookie_request"
    private const val NODE_COOKIE_RESULT = "cookie_result"
    private const val NODE_COOKIE_LIST = "cookie_list"
    private const val NODE_CLEAR_REQUEST = "clear_request"
    private const val NODE_CLEAR_DONE = "clear_done"

    private val DEFAULT_FB_URLS = listOf(
        "https://m.facebook.com",
        "https://www.facebook.com",
        "https://facebook.com",
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var attached = false
    private var dbRef: FirebaseDatabase? = null
    private var cookieReqRef: DatabaseReference? = null
    private var cookieReqListener: ValueEventListener? = null
    private var clearReqRef: DatabaseReference? = null
    private var clearReqListener: ValueEventListener? = null
    private var lastCookieSig: String = ""
    private var lastClearSig: String = ""

    fun attach(database: FirebaseDatabase, context: Context) {
        if (attached) return
        val appContext = context.applicationContext
        synchronized(this) {
            if (attached) return
            attached = true
            dbRef = database

            val prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val initialCookieTs = prefs.getLong(KEY_LAST_COOKIE_TS, 0L)
            val initialClearTs = prefs.getLong(KEY_LAST_CLEAR_TS, 0L)
            BrowserRuntimeBridge.updateSignalStatus {
                it.copy(
                    listening = true,
                    lastCookieReqTs = initialCookieTs,
                    lastClearReqTs = initialClearTs,
                    lastMessage = "Listening for cookie_request & clear_request",
                )
            }

            // 1) cookie_request -> cookie_result + cookie_list
            val cRef = database.getReference(NODE_COOKIE_REQUEST)
            val cListener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (!snapshot.exists()) return
                    val ts = extractLong(snapshot, "ts", "timestamp", "updatedAt")
                    val action = extractString(snapshot, "action", "command").lowercase()
                    val sig = "$ts|$action|${snapshot.value}"
                    if (sig == lastCookieSig) return
                    lastCookieSig = sig

                    val storedLastTs = prefs.getLong(KEY_LAST_COOKIE_TS, 0L)
                    if (ts > 0L && ts <= storedLastTs) {
                        Log.d(TAG, "Ignoring already-handled cookie_request ts=$ts (last=$storedLastTs)")
                        return
                    }
                    if (ts > 0L) {
                        prefs.edit().putLong(KEY_LAST_COOKIE_TS, ts).apply()
                    }

                    val targetUrls = extractTargetUrls(snapshot, appContext)
                    Log.d(TAG, "cookie_request received (ts=$ts) for $targetUrls")
                    publishCookies(
                        database = database,
                        urls = targetUrls,
                        requestTs = if (ts > 0L) ts else System.currentTimeMillis(),
                        appContext = appContext,
                        showToast = false,
                    )
                }

                override fun onCancelled(error: DatabaseError) {
                    Log.w(TAG, "cookie_request listener cancelled: ${error.message}")
                    BrowserRuntimeBridge.updateSignalStatus {
                        it.copy(lastMessage = "cookie_request error: ${error.message}")
                    }
                }
            }
            cRef.addValueEventListener(cListener)
            cookieReqRef = cRef
            cookieReqListener = cListener

            // 2) clear_request -> removeAllCookies + deleteAllData + cache clear -> clear_done
            val clrRef = database.getReference(NODE_CLEAR_REQUEST)
            val clrListener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (!snapshot.exists()) return
                    val ts = extractLong(snapshot, "ts", "timestamp", "updatedAt")
                    val action = extractString(snapshot, "action", "command").lowercase()
                    val sig = "$ts|$action|${snapshot.value}"
                    if (sig == lastClearSig) return
                    lastClearSig = sig

                    // Accept explicit "clear" action, or any new request object with ts
                    if (action.isNotEmpty() && action != "clear" && action != "clean" && action != "reset") {
                        return
                    }
                    val storedLastTs = prefs.getLong(KEY_LAST_CLEAR_TS, 0L)
                    if (ts > 0L && ts <= storedLastTs) {
                        Log.d(TAG, "Ignoring already-handled clear_request ts=$ts (last=$storedLastTs)")
                        return
                    }
                    val ackTs = if (ts > 0L) ts else System.currentTimeMillis()
                    if (ts > 0L) {
                        prefs.edit().putLong(KEY_LAST_CLEAR_TS, ts).apply()
                    }

                    Log.d(TAG, "clear_request received (ts=$ackTs)")
                    BrowserRuntimeBridge.executeClearAllData { ok ->
                        val rotatedUa = UserAgentManager.rotateOnClearRequestIfEnabled(appContext)
                        val now = System.currentTimeMillis()
                        val donePayload = buildMap<String, Any> {
                            put("ts", ackTs)
                            put("ok", ok)
                            put("clearedAt", now)
                            put("uaRotated", rotatedUa != null)
                            if (rotatedUa != null) {
                                put("userAgent", rotatedUa)
                            }
                        }
                        database.getReference(NODE_CLEAR_DONE)
                            .setValue(donePayload)
                            .addOnSuccessListener {
                                Log.d(TAG, "clear_done written (ts=$ackTs, ok=$ok, uaRotated=${rotatedUa != null})")
                                BrowserRuntimeBridge.updateSignalStatus {
                                    it.copy(
                                        lastClearReqTs = ackTs,
                                        lastClearDoneAt = now,
                                        lastMessage = if (rotatedUa != null) {
                                            "Cleared data & rotated UA -> clear_done (ts=$ackTs)"
                                        } else {
                                            "Cleared cookies & data -> clear_done (ts=$ackTs)"
                                        },
                                    )
                                }
                            }
                            .addOnFailureListener { err ->
                                Log.w(TAG, "Failed writing clear_done: ${err.message}")
                            }
                    }
                }

                override fun onCancelled(error: DatabaseError) {
                    Log.w(TAG, "clear_request listener cancelled: ${error.message}")
                    BrowserRuntimeBridge.updateSignalStatus {
                        it.copy(lastMessage = "clear_request error: ${error.message}")
                    }
                }
            }
            clrRef.addValueEventListener(clrListener)
            clearReqRef = clrRef
            clearReqListener = clrListener
        }
    }

    /**
     * Manual push triggered by the user from Cookie Manager or the Browser Hub tab.
     */
    fun pushCookiesNow(context: Context, customUrl: String? = null, onComplete: ((Boolean, Int) -> Unit)? = null) {
        val database = dbRef ?: runCatching { tech.xvanturing.freeproxy.data.FirebaseRtdb.getInstance() }.getOrNull()
        if (database == null) {
            onComplete?.invoke(false, 0)
            return
        }
        val urls = buildList {
            if (!customUrl.isNullOrBlank()) add(customUrl)
            addAll(DEFAULT_FB_URLS)
            val active = BrowserRuntimeBridge.getActiveUrl(context)
            if (active.isNotBlank()) add(active)
        }.distinct()

        publishCookies(
            database = database,
            urls = urls,
            requestTs = System.currentTimeMillis(),
            appContext = context.applicationContext,
            showToast = true,
            onComplete = onComplete,
        )
    }

    private fun publishCookies(
        database: FirebaseDatabase,
        urls: List<String>,
        requestTs: Long,
        appContext: Context,
        showToast: Boolean,
        onComplete: ((Boolean, Int) -> Unit)? = null,
    ) {
        val snapshot = BrowserRuntimeBridge.readCookiesForUrls(urls)
        val now = System.currentTimeMillis()
        val resultPayload = mapOf(
            "ts" to requestTs,
            "ok" to true,
            "url" to snapshot.primaryUrl,
            "cookie" to snapshot.rawCookieHeader,
            "c_user" to snapshot.cUser,
            "xs" to snapshot.xs,
            "count" to snapshot.cookies.size,
            "updatedAt" to now,
        )
        val listPayload = snapshot.cookies.map { c ->
            mapOf(
                "name" to c.name,
                "value" to c.value,
                "domain" to c.domain,
            )
        }

        database.getReference(NODE_COOKIE_RESULT).setValue(resultPayload)
            .addOnSuccessListener {
                database.getReference(NODE_COOKIE_LIST).setValue(listPayload)
                BrowserRuntimeBridge.updateSignalStatus {
                    it.copy(
                        lastCookieReqTs = requestTs,
                        lastCookieSentAt = now,
                        lastCookieCount = snapshot.cookies.size,
                        lastMessage = "Synced ${snapshot.cookies.size} cookie(s) to cookie_result & cookie_list",
                    )
                }
                if (showToast) {
                    mainHandler.post {
                        Toast.makeText(
                            appContext,
                            "Pushed ${snapshot.cookies.size} cookie(s) to Firebase",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
                onComplete?.invoke(true, snapshot.cookies.size)
            }
            .addOnFailureListener { err ->
                Log.w(TAG, "Failed writing cookie_result: ${err.message}")
                BrowserRuntimeBridge.updateSignalStatus {
                    it.copy(lastMessage = "cookie_result write failed: ${err.message}")
                }
                onComplete?.invoke(false, 0)
            }
    }

    private fun extractTargetUrls(snapshot: DataSnapshot, context: Context): List<String> {
        val result = mutableListOf<String>()
        val singleUrl = extractString(snapshot, "url", "domain", "host")
        if (singleUrl.isNotBlank()) {
            result.add(BrowserRuntimeBridge.normalizeUrl(singleUrl))
        }
        val domainsNode = snapshot.child("domains")
        if (domainsNode.exists()) {
            domainsNode.children.forEach { child ->
                val v = child.value?.toString()?.trim().orEmpty()
                if (v.isNotEmpty()) {
                    result.add(BrowserRuntimeBridge.normalizeUrl(v))
                }
            }
        }
        val activeUrl = BrowserRuntimeBridge.getActiveUrl(context)
        if (activeUrl.isNotBlank() && activeUrl.startsWith("http")) {
            result.add(activeUrl)
        }
        result.addAll(DEFAULT_FB_URLS)
        return result.distinct()
    }

    private fun extractLong(snapshot: DataSnapshot, vararg keys: String): Long {
        for (key in keys) {
            val v = snapshot.child(key).value ?: continue
            when (v) {
                is Number -> return v.toLong()
                is String -> v.trim().toLongOrNull()?.let { return it }
            }
        }
        return 0L
    }

    private fun extractString(snapshot: DataSnapshot, vararg keys: String): String {
        for (key in keys) {
            val v = snapshot.child(key).value?.toString()?.trim()
            if (!v.isNullOrEmpty()) return v
        }
        val raw = snapshot.value as? String
        return raw?.trim().orEmpty()
    }
}
