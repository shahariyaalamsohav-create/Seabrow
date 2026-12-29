package tech.xvanturing.freeproxy.browser

import android.content.ClipData
import android.content.ClipboardManager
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class EmailSignalState(
    val listening: Boolean = false,
    val currentEmail: String = "",
    val updatedAt: Long = 0L,
    val lastMessage: String = "",
)

/**
 * Listens to and writes the Firebase Realtime Database `email` node.
 *
 * Accepts either a plain string value (`"user@outlook.com"`) or a JSON object containing
 * `email` / `mail` / `value` (plus optional `ts` / `updatedAt`).
 */
object EmailSignalManager {

    private const val TAG = "EmailSignal"
    private const val PREF_NAME = "sra_email_signal_state"
    private const val KEY_EMAIL = "last_email"
    private const val KEY_UPDATED_AT = "last_email_updated_at"
    private const val NODE_EMAIL = "email"

    private val RETRY_DELAYS_MS = longArrayOf(3_000L, 6_000L, 12_000L, 30_000L)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var attached = false
    private var dbRef: FirebaseDatabase? = null
    private var emailRef: DatabaseReference? = null
    private var emailListener: ValueEventListener? = null
    private var retryAttempt = 0
    private var retryRunnable: Runnable? = null

    private val _state = MutableStateFlow(EmailSignalState())
    val state: StateFlow<EmailSignalState> = _state.asStateFlow()

    fun attach(database: FirebaseDatabase, context: Context) {
        val appContext = context.applicationContext
        synchronized(this) {
            dbRef = database
            val prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            if (!attached) {
                val savedEmail = prefs.getString(KEY_EMAIL, "").orEmpty()
                val savedAt = prefs.getLong(KEY_UPDATED_AT, 0L)
                _state.value = _state.value.copy(
                    currentEmail = savedEmail,
                    updatedAt = savedAt,
                    lastMessage = if (savedEmail.isNotBlank()) "Loaded saved email" else "Listening for email",
                )
            }
            if (emailListener != null) return
            attached = true

            retryRunnable?.let { mainHandler.removeCallbacks(it) }
            retryRunnable = null

            val ref = database.getReference(NODE_EMAIL)
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    retryAttempt = 0
                    if (!snapshot.exists()) {
                        _state.value = _state.value.copy(
                            listening = true,
                            lastMessage = "email node is empty",
                        )
                        return
                    }
                    val parsedEmail = extractEmail(snapshot)
                    val ts = extractLong(snapshot, "ts", "timestamp", "updatedAt")
                        .takeIf { it > 0L } ?: System.currentTimeMillis()

                    if (parsedEmail.isNotBlank()) {
                        prefs.edit()
                            .putString(KEY_EMAIL, parsedEmail)
                            .putLong(KEY_UPDATED_AT, ts)
                            .apply()
                        _state.value = EmailSignalState(
                            listening = true,
                            currentEmail = parsedEmail,
                            updatedAt = ts,
                            lastMessage = "Synced email from Firebase",
                        )
                        Log.d(TAG, "email signal received (updatedAt=$ts)")
                    } else {
                        _state.value = _state.value.copy(
                            listening = true,
                            currentEmail = "",
                            updatedAt = ts,
                            lastMessage = "email cleared",
                        )
                    }
                }

                override fun onCancelled(error: DatabaseError) {
                    Log.w(TAG, "email listener cancelled: ${error.message}")
                    synchronized(this@EmailSignalManager) {
                        if (emailListener === this) {
                            emailRef = null
                            emailListener = null
                        }
                        _state.value = _state.value.copy(
                            listening = false,
                            lastMessage = "email error: ${error.message}",
                        )
                        val delayMs = RETRY_DELAYS_MS[retryAttempt.coerceAtMost(RETRY_DELAYS_MS.lastIndex)]
                        retryAttempt++
                        val runnable = Runnable {
                            attach(database, appContext)
                        }
                        retryRunnable = runnable
                        mainHandler.postDelayed(runnable, delayMs)
                    }
                }
            }

            ref.addValueEventListener(listener)
            emailRef = ref
            emailListener = listener
            _state.value = _state.value.copy(listening = true)
            Log.d(TAG, "Attached Firebase listener for $NODE_EMAIL")
        }
    }

    fun handleEmailFromJson(context: Context, rawJson: String?) {
        if (rawJson.isNullOrBlank() || rawJson.trim() == "null") return
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val trimmed = rawJson.trim()
        val parsedEmail: String
        val ts: Long
        if (trimmed.startsWith("{")) {
            val obj = runCatching { org.json.JSONObject(trimmed) }.getOrNull() ?: return
            parsedEmail = listOf("email", "mail", "value")
                .firstNotNullOfOrNull { key ->
                    if (obj.has(key) && !obj.isNull(key)) obj.optString(key).trim().takeIf { it.isNotEmpty() } else null
                }
                .orEmpty()
            ts = listOf("ts", "timestamp", "updatedAt")
                .firstNotNullOfOrNull { key ->
                    if (obj.has(key) && !obj.isNull(key)) obj.optLong(key, 0L).takeIf { it > 0L } else null
                } ?: System.currentTimeMillis()
        } else {
            parsedEmail = trimmed.trim('"').trim()
            ts = System.currentTimeMillis()
        }
        if (parsedEmail == _state.value.currentEmail && parsedEmail.isNotEmpty()) return
        if (parsedEmail.isNotBlank()) {
            prefs.edit()
                .putString(KEY_EMAIL, parsedEmail)
                .putLong(KEY_UPDATED_AT, ts)
                .apply()
            _state.value = EmailSignalState(
                listening = true,
                currentEmail = parsedEmail,
                updatedAt = ts,
                lastMessage = "Synced email from Firebase",
            )
        }
    }

    /**
     * Writes [email] to the Firebase RTDB `email` node.
     */
    fun pushEmail(
        context: Context,
        email: String,
        onComplete: ((Boolean) -> Unit)? = null,
    ) {
        val clean = email.trim()
        val appContext = context.applicationContext
        val database = dbRef ?: runCatching { tech.xvanturing.freeproxy.data.FirebaseRtdb.getInstance() }.getOrNull()

        val now = System.currentTimeMillis()
        val payload: Any = if (clean.isEmpty()) {
            ""
        } else {
            mapOf(
                "email" to clean,
                "ts" to now,
            )
        }

        val onOk = {
            appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_EMAIL, clean)
                .putLong(KEY_UPDATED_AT, now)
                .apply()
            _state.value = _state.value.copy(
                currentEmail = clean,
                updatedAt = now,
                lastMessage = if (clean.isEmpty()) "Cleared email node" else "Pushed email to Firebase",
            )
            mainHandler.post {
                Toast.makeText(
                    appContext,
                    if (clean.isEmpty()) "Cleared email signal" else "Email pushed to Firebase",
                    Toast.LENGTH_SHORT,
                ).show()
            }
            onComplete?.invoke(true)
        }

        val restWrite = {
            Thread {
                val jsonBody = if (clean.isEmpty()) {
                    "\"\""
                } else {
                    tech.xvanturing.freeproxy.data.FirebaseRestClient.mapToJsonString(
                        mapOf("email" to clean, "ts" to now),
                    )
                }
                val ok = tech.xvanturing.freeproxy.data.FirebaseRestClient.putJson(NODE_EMAIL, jsonBody)
                if (ok) {
                    onOk()
                } else {
                    _state.value = _state.value.copy(lastMessage = "email write failed")
                    onComplete?.invoke(false)
                }
            }.start()
        }

        if (database != null) {
            database.getReference(NODE_EMAIL).setValue(payload)
                .addOnSuccessListener { onOk() }
                .addOnFailureListener { err ->
                    Log.w(TAG, "SDK email write failed (${err.message}); falling back to REST")
                    restWrite()
                }
        } else {
            restWrite()
        }
    }

    fun copyCurrentEmail(context: Context): Boolean {
        val current = _state.value.currentEmail
        if (current.isBlank()) return false
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        cm.setPrimaryClip(ClipData.newPlainText("Firebase Email", current))
        Toast.makeText(context, "Email copied", Toast.LENGTH_SHORT).show()
        return true
    }

    private fun extractEmail(snapshot: DataSnapshot): String {
        val raw = snapshot.value
        if (raw is String) {
            return raw.trim()
        }
        for (key in listOf("email", "mail", "value")) {
            val v = snapshot.child(key).value?.toString()?.trim()
            if (!v.isNullOrEmpty()) return v
        }
        return ""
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
}
