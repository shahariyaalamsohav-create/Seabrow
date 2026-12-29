package tech.xvanturing.freeproxy.hotreader

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Pushes extracted Hot-Reader OTP codes to Firebase Realtime Database (`otp_signal.json`)
 * via OkHttp PUT, suppressing duplicate sends for the same email + OTP code.
 */
object OtpFirebaseSync {

    private const val TAG = "OtpFirebaseSync"
    private const val DEFAULT_FIREBASE_DB_URL = "https://srafb-5eeae-default-rtdb.firebaseio.com"
    private fun resolveOtpSignalUrl(): String {
        val dbUrl = runCatching {
            com.google.firebase.FirebaseApp.getInstance().options.databaseUrl
        }.getOrNull()?.trim()?.trimEnd('/')
        val baseUrl = if (!dbUrl.isNullOrEmpty()) dbUrl else DEFAULT_FIREBASE_DB_URL
        return "$baseUrl/otp_signal.json"
    }
    internal const val LOCAL_SYNC_SOURCE = "hot_reader_local"
    private const val SELF_PUSH_WINDOW_MS = 60_000L

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val lock = Any()
    private var lastSentKey: Pair<String, String>? = null
    private var inFlightKey: Pair<String, String>? = null
    private val selfPushedAtMs = linkedMapOf<Pair<String, String>, Long>()

    /**
     * Sends [otpCode] for [currentEmail] to Firebase only if it differs from the last sent
     * `(email, code)` pair and is not already in flight.
     */
    fun sendIfNew(currentEmail: String, otpCode: String) {
        val justEmail = normalizeEmail(currentEmail)
        val cleanCode = otpCode.trim()
        if (justEmail.isEmpty() || cleanCode.isEmpty()) return

        val key = justEmail to cleanCode
        synchronized(lock) {
            if (key == lastSentKey || key == inFlightKey) {
                return
            }
            inFlightKey = key
            recordSelfPushLocked(key)
        }

        sendOtpToFirebase(justEmail, cleanCode)
    }

    /**
     * Executes an OkHttp PUT to `<firebase_db_url>/otp_signal.json`
     * with `{ "email": "<email>", "code": "<otpCode>", "source": "hot_reader_local" }`.
     */
    fun sendOtpToFirebase(currentEmail: String, otpCode: String) {
        val justEmail = normalizeEmail(currentEmail)
        val cleanCode = otpCode.trim()
        if (justEmail.isEmpty() || cleanCode.isEmpty()) return

        val key = justEmail to cleanCode
        synchronized(lock) {
            recordSelfPushLocked(key)
        }
        val jsonPayload = buildJsonObject {
            put("email", justEmail)
            put("code", cleanCode)
            put("source", LOCAL_SYNC_SOURCE)
        }.toString()

        val body = jsonPayload.toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(resolveOtpSignalUrl())
            .put(body)
            .build()

        syncScope.launch {
            var succeeded = false
            try {
                httpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        succeeded = true
                        Log.d(TAG, "OTP ($cleanCode) for $justEmail successfully sent to Firebase")
                    } else {
                        Log.w(TAG, "Firebase Error: HTTP ${response.code} for $justEmail")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Network Error sending OTP to Firebase: ${e.message}")
            } finally {
                synchronized(lock) {
                    if (succeeded) {
                        lastSentKey = key
                    }
                    if (inFlightKey == key) {
                        inFlightKey = null
                    }
                }
            }
        }
    }

    private fun recordSelfPushLocked(key: Pair<String, String>) {
        val now = System.currentTimeMillis()
        selfPushedAtMs[key] = now
        val iter = selfPushedAtMs.entries.iterator()
        while (iter.hasNext()) {
            if (now - iter.next().value > SELF_PUSH_WINDOW_MS) {
                iter.remove()
            }
        }
    }

    /**
     * Returns true when [signal] is simply an echo of an OTP uploaded by this app itself
     * (so it must NOT trigger Firebase Signal Auto-Copy).
     */
    internal fun isSelfEchoSignal(signal: FirebaseOtpSignal): Boolean {
        if (signal.source.equals(LOCAL_SYNC_SOURCE, ignoreCase = true)) {
            return true
        }
        if (signal.code.isNotEmpty() && signal.timestamp == 0L) {
            val key = normalizeEmail(signal.email) to normalizeCode(signal.code)
            val now = System.currentTimeMillis()
            synchronized(lock) {
                val pushedAt = selfPushedAtMs[key] ?: return false
                return (now - pushedAt) <= SELF_PUSH_WINDOW_MS
            }
        }
        return false
    }

    internal fun normalizeEmail(rawEmail: String): String =
        rawEmail.split("|").firstOrNull().orEmpty().trim().lowercase()

    internal fun normalizeCode(rawCode: String?): String {
        val cleaned = rawCode?.trim().orEmpty()
        if (cleaned.isEmpty()) return ""
        if (cleaned.equals("false", ignoreCase = true) || cleaned.equals("null", ignoreCase = true)) {
            return ""
        }
        return cleaned
    }

    /**
     * Parses a raw JSON payload from `otp_signal.json` into a [FirebaseOtpSignal].
     * Supports `{ "email": "...", "code": "..." }`, `{ "mail": "...", "otp": "..." }`,
     * `{ "email": "..." }` (email-only trigger), and plain JSON string `"user@outlook.com"`.
     */
    internal fun parseOtpSignalJson(rawJson: String): FirebaseOtpSignal? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return null
        val element = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(trimmed)
        }.getOrNull() ?: return null

        return when (element) {
            is kotlinx.serialization.json.JsonPrimitive -> {
                if (!element.isString) return null
                val raw = element.content.trim()
                if (raw.contains("@")) {
                    FirebaseOtpSignal(email = normalizeEmail(raw), code = "")
                } else {
                    null
                }
            }

            is kotlinx.serialization.json.JsonObject -> {
                val emailRaw = element["email"]?.asStringOrNull()
                    ?: element["mail"]?.asStringOrNull()
                val codeRaw = element["code"]?.asStringOrNull()
                    ?: element["otp"]?.asStringOrNull()
                val tsRaw = element["timestamp"]?.asLongOrNull()
                    ?: element["updatedAt"]?.asLongOrNull()
                    ?: element["ts"]?.asLongOrNull()
                    ?: 0L
                val sourceRaw = element["source"]?.asStringOrNull()
                parseOtpSignalFields(
                    emailRaw = emailRaw,
                    codeRaw = codeRaw,
                    timestampRaw = tsRaw,
                    sourceRaw = sourceRaw,
                )
            }

            else -> null
        }
    }

    internal fun parseOtpSignalFields(
        emailRaw: Any?,
        codeRaw: Any?,
        timestampRaw: Any? = null,
        sourceRaw: Any? = null,
    ): FirebaseOtpSignal? {
        val email = normalizeEmail(emailRaw?.toString().orEmpty())
        val code = normalizeCode(codeRaw?.toString())
        val timestamp = when (timestampRaw) {
            is Number -> timestampRaw.toLong()
            is String -> timestampRaw.trim().toLongOrNull() ?: 0L
            else -> 0L
        }
        val source = sourceRaw?.toString()?.trim().orEmpty()
        if (email.isEmpty() && code.isEmpty()) return null
        return FirebaseOtpSignal(
            email = email,
            code = code,
            timestamp = timestamp,
            source = source,
        )
    }

    private fun kotlinx.serialization.json.JsonElement.asStringOrNull(): String? {
        val primitive = this as? kotlinx.serialization.json.JsonPrimitive ?: return null
        if (primitive is kotlinx.serialization.json.JsonNull) return null
        return primitive.content
    }

    private fun kotlinx.serialization.json.JsonElement.asLongOrNull(): Long? {
        val primitive = this as? kotlinx.serialization.json.JsonPrimitive ?: return null
        if (primitive is kotlinx.serialization.json.JsonNull) return null
        return primitive.content.trim().toLongOrNull()
    }
}

data class FirebaseOtpSignal(
    val email: String,
    val code: String,
    val timestamp: Long = 0L,
    val source: String = "",
) {
    val signature: String
        get() = "$email|$code|$timestamp"
}

