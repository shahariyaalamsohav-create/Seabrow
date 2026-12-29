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
import org.json.JSONArray
import org.json.JSONObject
import tech.xvanturing.freeproxy.data.FirebaseRestClient
import tech.xvanturing.freeproxy.data.FirebaseRtdb
import java.util.concurrent.Executors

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
    private const val KEY_LAST_COOKIE_SIG = "last_cookie_req_sig"
    private const val KEY_LAST_CLEAR_SIG = "last_clear_req_sig"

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
    private val ioExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var attached = false
    private var dbRef: FirebaseDatabase? = null
    private var cookieReqRef: DatabaseReference? = null
    private var cookieReqListener: ValueEventListener? = null
    private var clearReqRef: DatabaseReference? = null
    private var clearReqListener: ValueEventListener? = null

    @Volatile
    private var lastCookieSig: String = ""

    @Volatile
    private var lastClearSig: String = ""

    private val sigLock = Any()

    fun attach(database: FirebaseDatabase, context: Context) {
        val appContext = context.applicationContext
        synchronized(this) {
            dbRef = database
            val prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            if (!attached) {
                lastCookieSig = prefs.getString(KEY_LAST_COOKIE_SIG, "").orEmpty()
                lastClearSig = prefs.getString(KEY_LAST_CLEAR_SIG, "").orEmpty()
                BrowserRuntimeBridge.updateSignalStatus {
                    it.copy(
                        listening = true,
                        lastCookieReqTs = prefs.getLong(KEY_LAST_COOKIE_TS, 0L),
                        lastClearReqTs = prefs.getLong(KEY_LAST_CLEAR_TS, 0L),
                        lastMessage = "Listening for cookie_request & clear_request",
                    )
                }
            }
            attached = true

            if (cookieReqListener == null) {
                val cRef = database.getReference(NODE_COOKIE_REQUEST)
                val cListener = object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        if (!snapshot.exists()) return
                        val ts = extractLong(snapshot, "ts", "timestamp", "updatedAt")
                        val action = extractString(snapshot, "action", "command").lowercase()
                        val copyFlag = snapshot.child("copy").getValue(Boolean::class.java) == true
                        val shouldCopy = copyFlag || action == "copy" || action == "copy_cookies" || action == "clipboard"
                        val sig = "$ts|$action|$copyFlag|${snapshot.value}"
                        val targetUrls = extractTargetUrls(snapshot, appContext)
                        handleCookieRequest(
                            appContext = appContext,
                            sig = sig,
                            ts = ts,
                            targetUrls = targetUrls,
                            database = database,
                            copyToClipboard = shouldCopy,
                        )
                    }

                    override fun onCancelled(error: DatabaseError) {
                        Log.w(TAG, "cookie_request listener cancelled: ${error.message}")
                        synchronized(this@BrowserSignalHandler) {
                            if (cookieReqListener === this) {
                                cookieReqRef = null
                                cookieReqListener = null
                            }
                        }
                        BrowserRuntimeBridge.updateSignalStatus {
                            it.copy(lastMessage = "cookie_request error: ${error.message}")
                        }
                        mainHandler.postDelayed({ attach(database, appContext) }, 5_000L)
                    }
                }
                cRef.addValueEventListener(cListener)
                cookieReqRef = cRef
                cookieReqListener = cListener
            }

            if (clearReqListener == null) {
                val clrRef = database.getReference(NODE_CLEAR_REQUEST)
                val clrListener = object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        if (!snapshot.exists()) return
                        val ts = extractLong(snapshot, "ts", "timestamp", "updatedAt")
                        val action = extractString(snapshot, "action", "command").lowercase()
                        val sig = "$ts|$action|${snapshot.value}"
                        handleClearRequest(
                            appContext = appContext,
                            sig = sig,
                            ts = ts,
                            action = action,
                            database = database,
                        )
                    }

                    override fun onCancelled(error: DatabaseError) {
                        Log.w(TAG, "clear_request listener cancelled: ${error.message}")
                        synchronized(this@BrowserSignalHandler) {
                            if (clearReqListener === this) {
                                clearReqRef = null
                                clearReqListener = null
                            }
                        }
                        BrowserRuntimeBridge.updateSignalStatus {
                            it.copy(lastMessage = "clear_request error: ${error.message}")
                        }
                        mainHandler.postDelayed({ attach(database, appContext) }, 5_000L)
                    }
                }
                clrRef.addValueEventListener(clrListener)
                clearReqRef = clrRef
                clearReqListener = clrListener
            }
        }
    }

    fun handleCookieRequestFromJson(appContext: Context, rawJson: String?) {
        if (rawJson.isNullOrBlank() || rawJson.trim() == "null") return
        runCatching {
            val trimmed = rawJson.trim()
            val obj = if (trimmed.startsWith("{")) JSONObject(trimmed) else null
            val ts = if (obj != null) extractLongFromJson(obj, "ts", "timestamp", "updatedAt") else 0L
            val action = if (obj != null) {
                extractStringFromJson(obj, "action", "command").lowercase()
            } else {
                trimmed.trim('"').lowercase()
            }
            val copyFlag = obj?.optBoolean("copy", false) == true
            val shouldCopy = copyFlag || action == "copy" || action == "copy_cookies" || action == "clipboard"
            val sig = "$ts|$action|$copyFlag|$trimmed"
            val targetUrls = mutableListOf<String>()
            if (obj != null) {
                val singleUrl = extractStringFromJson(obj, "url", "domain", "host")
                if (singleUrl.isNotBlank()) {
                    targetUrls.add(BrowserRuntimeBridge.normalizeUrl(singleUrl))
                }
                val domainsArr = obj.optJSONArray("domains")
                if (domainsArr != null) {
                    for (i in 0 until domainsArr.length()) {
                        val v = domainsArr.optString(i).trim()
                        if (v.isNotEmpty()) targetUrls.add(BrowserRuntimeBridge.normalizeUrl(v))
                    }
                }
            }
            val activeUrl = BrowserRuntimeBridge.getActiveUrl(appContext)
            if (activeUrl.isNotBlank() && activeUrl.startsWith("http")) {
                targetUrls.add(activeUrl)
            }
            targetUrls.addAll(DEFAULT_FB_URLS)
            handleCookieRequest(
                appContext = appContext,
                sig = sig,
                ts = ts,
                targetUrls = targetUrls.distinct(),
                database = dbRef,
                copyToClipboard = shouldCopy,
            )
        }.onFailure { err ->
            Log.w(TAG, "Failed parsing cookie_request JSON: ${err.message}")
        }
    }

    fun handleClearRequestFromJson(appContext: Context, rawJson: String?) {
        if (rawJson.isNullOrBlank() || rawJson.trim() == "null") return
        runCatching {
            val trimmed = rawJson.trim()
            val obj = if (trimmed.startsWith("{")) JSONObject(trimmed) else null
            val ts = if (obj != null) extractLongFromJson(obj, "ts", "timestamp", "updatedAt") else 0L
            val action = if (obj != null) {
                extractStringFromJson(obj, "action", "command").lowercase()
            } else {
                trimmed.trim('"').lowercase()
            }
            val sig = "$ts|$action|$trimmed"
            handleClearRequest(
                appContext = appContext,
                sig = sig,
                ts = ts,
                action = action,
                database = dbRef,
            )
        }.onFailure { err ->
            Log.w(TAG, "Failed parsing clear_request JSON: ${err.message}")
        }
    }

    private fun handleCookieRequest(
        appContext: Context,
        sig: String,
        ts: Long,
        targetUrls: List<String>,
        database: FirebaseDatabase?,
        copyToClipboard: Boolean = false,
    ) {
        val prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        synchronized(sigLock) {
            if (lastCookieSig.isEmpty()) {
                lastCookieSig = prefs.getString(KEY_LAST_COOKIE_SIG, "").orEmpty()
            }
            // Compare exact signal signature instead of `ts <= storedLastTs` so counters
            // or different clock bases never get silently dropped.
            if (sig == lastCookieSig) return
            lastCookieSig = sig
            prefs.edit()
                .putString(KEY_LAST_COOKIE_SIG, sig)
                .apply { if (ts > 0L) putLong(KEY_LAST_COOKIE_TS, ts) }
                .apply()
        }

        Log.d(TAG, "cookie_request received (ts=$ts, copy=$copyToClipboard) for $targetUrls")
        publishCookies(
            database = database,
            urls = targetUrls,
            requestTs = if (ts > 0L) ts else System.currentTimeMillis(),
            appContext = appContext,
            showToast = copyToClipboard,
            copyToClipboard = copyToClipboard,
        )
    }

    private fun handleClearRequest(
        appContext: Context,
        sig: String,
        ts: Long,
        action: String,
        database: FirebaseDatabase?,
    ) {
        if (action.isNotEmpty() && action != "clear" && action != "clean" && action != "reset" && action != "true" && action != "1") {
            return
        }
        val prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        synchronized(sigLock) {
            if (lastClearSig.isEmpty()) {
                lastClearSig = prefs.getString(KEY_LAST_CLEAR_SIG, "").orEmpty()
            }
            if (sig == lastClearSig) return
            lastClearSig = sig
            prefs.edit()
                .putString(KEY_LAST_CLEAR_SIG, sig)
                .apply { if (ts > 0L) putLong(KEY_LAST_CLEAR_TS, ts) }
                .apply()
        }

        val ackTs = if (ts > 0L) ts else System.currentTimeMillis()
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
            val onDone = {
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

            if (database != null) {
                database.getReference(NODE_CLEAR_DONE)
                    .setValue(donePayload)
                    .addOnSuccessListener {
                        Log.d(TAG, "clear_done written (ts=$ackTs, ok=$ok, uaRotated=${rotatedUa != null})")
                        onDone()
                    }
                    .addOnFailureListener { err ->
                        Log.w(TAG, "SDK clear_done write failed (${err.message}); falling back to REST")
                        ioExecutor.execute {
                            if (FirebaseRestClient.putJson(NODE_CLEAR_DONE, FirebaseRestClient.mapToJsonString(donePayload))) {
                                onDone()
                            }
                        }
                    }
            } else {
                ioExecutor.execute {
                    if (FirebaseRestClient.putJson(NODE_CLEAR_DONE, FirebaseRestClient.mapToJsonString(donePayload))) {
                        onDone()
                    }
                }
            }
        }
    }

    /**
     * Manual push triggered by the user from Cookie Manager or the Browser Hub tab.
     */
    fun pushCookiesNow(context: Context, customUrl: String? = null, onComplete: ((Boolean, Int) -> Unit)? = null) {
        val database = dbRef ?: runCatching { FirebaseRtdb.getInstance() }.getOrNull()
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
        database: FirebaseDatabase?,
        urls: List<String>,
        requestTs: Long,
        appContext: Context,
        showToast: Boolean,
        copyToClipboard: Boolean = false,
        onComplete: ((Boolean, Int) -> Unit)? = null,
    ) {
        val snapshot = BrowserRuntimeBridge.readCookiesForUrls(urls)
        if (copyToClipboard && snapshot.rawCookieHeader.isNotBlank()) {
            mainHandler.post {
                runCatching {
                    val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("cookies", snapshot.rawCookieHeader))
                    Toast.makeText(
                        appContext,
                        "Copied ${snapshot.cookies.size} cookie(s) to clipboard",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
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
        val listJson = JSONArray(listPayload.map { JSONObject(it) }).toString()

        val onSuccess = {
            BrowserRuntimeBridge.updateSignalStatus {
                it.copy(
                    lastCookieReqTs = requestTs,
                    lastCookieSentAt = now,
                    lastCookieCount = snapshot.cookies.size,
                    lastMessage = if (copyToClipboard) {
                        "Copied & synced ${snapshot.cookies.size} cookie(s)"
                    } else {
                        "Synced ${snapshot.cookies.size} cookie(s) to cookie_result & cookie_list"
                    },
                )
            }
            if (showToast && !copyToClipboard) {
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

        val restFallback = {
            ioExecutor.execute {
                val rOk = FirebaseRestClient.putJson(
                    NODE_COOKIE_RESULT,
                    FirebaseRestClient.mapToJsonString(resultPayload),
                )
                val lOk = FirebaseRestClient.putJson(NODE_COOKIE_LIST, listJson)
                if (rOk && lOk) {
                    onSuccess()
                } else {
                    BrowserRuntimeBridge.updateSignalStatus {
                        it.copy(lastMessage = "cookie_result REST write failed")
                    }
                    onComplete?.invoke(false, 0)
                }
            }
        }

        if (database != null) {
            database.getReference(NODE_COOKIE_RESULT).setValue(resultPayload)
                .addOnSuccessListener {
                    database.getReference(NODE_COOKIE_LIST).setValue(listPayload)
                    onSuccess()
                }
                .addOnFailureListener { err ->
                    Log.w(TAG, "SDK cookie_result write failed (${err.message}); falling back to REST")
                    restFallback()
                }
        } else {
            restFallback()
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

    private fun extractLongFromJson(obj: JSONObject, vararg keys: String): Long {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val v = obj.opt(key)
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

    private fun extractStringFromJson(obj: JSONObject, vararg keys: String): String {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val v = obj.optString(key, "").trim()
            if (v.isNotEmpty()) return v
        }
        return ""
    }
}
