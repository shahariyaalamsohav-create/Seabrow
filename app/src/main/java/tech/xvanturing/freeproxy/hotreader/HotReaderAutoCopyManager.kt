package tech.xvanturing.freeproxy.hotreader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.core.content.getSystemService
import com.google.firebase.FirebaseApp
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.xvanturing.freeproxy.AppContainer
import tech.xvanturing.freeproxy.R

enum class AutoCopySource {
    NONE,
    LATEST_MAIL,
    FIREBASE_SIGNAL,
}

data class HotReaderAutoCopyStatus(
    val lastAutoCopiedCode: String = "",
    val lastAutoCopiedEmail: String = "",
    val lastCopySource: AutoCopySource = AutoCopySource.NONE,
    val activeFirebaseSignalEmail: String = "",
    val isFirebaseListening: Boolean = false,
)

/**
 * Strict Firebase-Signal-only Hot-Reader clipboard auto-copy manager:
 * - Listens to the Firebase Realtime Database `otp_signal` node.
 * - ONLY copies the OTP code for the exact email signaled externally by Firebase (either
 *   directly from the signal or by resolving/fetching that specific saved Hot-Reader account).
 * - Never auto-copies any other mail account and ignores echoes of local [OtpFirebaseSync] uploads.
 */
object HotReaderAutoCopyManager {

    private const val TAG = "HotReaderAutoCopy"
    private const val NODE_OTP_SIGNAL = "otp_signal"
    private const val DUPLICATE_COPY_WINDOW_MS = 10_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    private val _status = MutableStateFlow(HotReaderAutoCopyStatus())
    val status: StateFlow<HotReaderAutoCopyStatus> = _status.asStateFlow()

    @Volatile
    private var started = false

    @Volatile
    private var currentPrefs = HotReaderPreferences()

    @Volatile
    private var activeSignaledEmail: String = ""

    @Volatile
    private var initialFirebaseSnapshotConsumed = false

    @Volatile
    private var lastHandledFirebaseSignature: String? = null

    private val copyLock = Any()
    private var lastCopiedKey: Pair<String, String>? = null
    private var lastCopiedAtMs: Long = 0L

    private var otpSignalRef: DatabaseReference? = null
    private var otpSignalListener: ValueEventListener? = null

    fun ensureStarted(context: Context) {
        val appContext = context.applicationContext
        if (!started) {
            synchronized(this) {
                if (!started) {
                    started = true
                    observePreferences()
                    observeNewOtpEvents(appContext)
                }
            }
        }
        ensureFirebaseListenerAttached(appContext)
    }

    private fun observePreferences() {
        scope.launch {
            AppContainer.hotReaderRepository.preferences.collect { prefs ->
                currentPrefs = prefs
            }
        }
    }

    private fun observeNewOtpEvents(appContext: Context) {
        scope.launch {
            AppContainer.hotReaderRepository.newOtpEvents.collect { event ->
                val normalizedEmail = OtpFirebaseSync.normalizeEmail(event.email)
                val cleanCode = OtpFirebaseSync.normalizeCode(event.code)
                if (cleanCode.isEmpty()) return@collect

                // STRICT: Only copy OTP if it belongs to the exact email signaled by Firebase.
                // Never auto-copy any other mail.
                if (
                    shouldAutoCopyEvent(
                        firebaseSignalCopyEnabled = currentPrefs.autoCopyFirebaseSignal,
                        activeSignaledEmail = activeSignaledEmail,
                        eventEmail = normalizedEmail,
                    )
                ) {
                    copyOtpToClipboard(
                        context = appContext,
                        email = normalizedEmail,
                        code = cleanCode,
                        source = AutoCopySource.FIREBASE_SIGNAL,
                    )
                }
            }
        }
    }

    private fun ensureFirebaseListenerAttached(appContext: Context) {
        synchronized(this) {
            if (otpSignalListener != null) return
            runCatching {
                if (FirebaseApp.getApps(appContext).isEmpty()) {
                    FirebaseApp.initializeApp(appContext)
                }
                if (FirebaseApp.getApps(appContext).isEmpty()) {
                    Log.w(TAG, "FirebaseApp not configured; skipping otp_signal listener.")
                    return@runCatching
                }

                val ref = tech.xvanturing.freeproxy.data.FirebaseRtdb.getInstance().getReference(NODE_OTP_SIGNAL)
                val listener = object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        handleIncomingSignal(appContext, parseSnapshot(snapshot))
                    }

                    override fun onCancelled(error: DatabaseError) {
                        Log.w(TAG, "Firebase otp_signal listener cancelled: ${error.message}")
                        synchronized(this@HotReaderAutoCopyManager) {
                            if (otpSignalListener === this) {
                                otpSignalRef = null
                                otpSignalListener = null
                            }
                        }
                        _status.value = _status.value.copy(isFirebaseListening = false)
                        mainHandler.postDelayed({ ensureFirebaseListenerAttached(appContext) }, 5_000L)
                    }
                }

                ref.addValueEventListener(listener)
                otpSignalRef = ref
                otpSignalListener = listener
                _status.value = _status.value.copy(isFirebaseListening = true)
            }.onFailure { error ->
                Log.w(TAG, "Failed to attach otp_signal listener: ${error.message}")
            }
        }
    }

    fun handleOtpSignalFromJson(appContext: Context, rawJson: String?) {
        if (rawJson.isNullOrBlank() || rawJson.trim() == "null") return
        handleIncomingSignal(appContext, OtpFirebaseSync.parseOtpSignalJson(rawJson))
    }

    private fun handleIncomingSignal(appContext: Context, signal: FirebaseOtpSignal?) {
        if (!initialFirebaseSnapshotConsumed) {
            initialFirebaseSnapshotConsumed = true
            if (signal != null && !OtpFirebaseSync.isSelfEchoSignal(signal)) {
                lastHandledFirebaseSignature = signal.signature
                if (signal.email.isNotEmpty()) {
                    activeSignaledEmail = signal.email
                    _status.value = _status.value.copy(
                        activeFirebaseSignalEmail = signal.email,
                    )
                }
            }
            return
        }

        if (signal == null) return
        // Never react to our own local Hot-Reader upload echoing back from Firebase
        if (OtpFirebaseSync.isSelfEchoSignal(signal)) return

        if (signal.email.isNotEmpty()) {
            activeSignaledEmail = signal.email
            _status.value = _status.value.copy(
                activeFirebaseSignalEmail = signal.email,
            )
        }

        if (!currentPrefs.autoCopyFirebaseSignal) return
        if (signal.signature == lastHandledFirebaseSignature) return
        lastHandledFirebaseSignature = signal.signature

        scope.launch {
            handleLiveFirebaseSignal(appContext, signal)
        }
    }

    private suspend fun handleLiveFirebaseSignal(
        appContext: Context,
        signal: FirebaseOtpSignal,
    ) {
        // Case 1: Firebase signal carries the OTP code directly -> copy immediately
        if (signal.code.isNotEmpty()) {
            copyOtpToClipboard(
                context = appContext,
                email = signal.email,
                code = signal.code,
                source = AutoCopySource.FIREBASE_SIGNAL,
            )
            return
        }

        // Case 2: Firebase signal specifies only the target email -> look up saved Hot-Reader account
        if (signal.email.isEmpty()) return
        val accounts = AppContainer.hotReaderRepository.snapshotAccounts()
        val matched = findAccountForEmail(accounts, signal.email) ?: return

        // If we already have a latest code for this email, copy it right away
        if (matched.lastCode.isNotBlank()) {
            copyOtpToClipboard(
                context = appContext,
                email = signal.email,
                code = matched.lastCode.trim(),
                source = AutoCopySource.FIREBASE_SIGNAL,
            )
        }

        // Also fetch fresh mail immediately so any brand-new code arrives and auto-copies right away
        val freshResult = runCatching {
            withContext(Dispatchers.IO) { HotReaderApiClient.fetchCode(matched) }
        }.getOrNull() ?: return

        AppContainer.hotReaderRepository.updateAccountResults(mapOf(matched.id to freshResult))
        if (freshResult.status && freshResult.code.isNotBlank()) {
            copyOtpToClipboard(
                context = appContext,
                email = signal.email,
                code = freshResult.code.trim(),
                source = AutoCopySource.FIREBASE_SIGNAL,
            )
        }
    }

    private fun parseSnapshot(snapshot: DataSnapshot): FirebaseOtpSignal? {
        if (!snapshot.exists()) return null
        val rawValue = snapshot.value
        if (rawValue is String) {
            val trimmed = rawValue.trim()
            if (trimmed.contains("@")) {
                return FirebaseOtpSignal(
                    email = OtpFirebaseSync.normalizeEmail(trimmed),
                    code = "",
                )
            }
            return OtpFirebaseSync.parseOtpSignalJson(trimmed)
        }

        val emailRaw = snapshot.child("email").value ?: snapshot.child("mail").value
        val codeRaw = snapshot.child("code").value ?: snapshot.child("otp").value
        val tsRaw = snapshot.child("timestamp").value
            ?: snapshot.child("updatedAt").value
            ?: snapshot.child("ts").value
        val sourceRaw = snapshot.child("source").value

        return OtpFirebaseSync.parseOtpSignalFields(
            emailRaw = emailRaw,
            codeRaw = codeRaw,
            timestampRaw = tsRaw,
            sourceRaw = sourceRaw,
        )
    }

    private fun copyOtpToClipboard(
        context: Context,
        email: String,
        code: String,
        source: AutoCopySource,
    ) {
        val cleanCode = OtpFirebaseSync.normalizeCode(code)
        if (cleanCode.isEmpty()) return
        val normalizedEmail = OtpFirebaseSync.normalizeEmail(email)
        val nowMs = System.currentTimeMillis()
        val key = normalizedEmail to cleanCode

        synchronized(copyLock) {
            if (!shouldCopyOtp(lastCopiedKey, lastCopiedAtMs, key, nowMs, DUPLICATE_COPY_WINDOW_MS)) {
                return
            }
            lastCopiedKey = key
            lastCopiedAtMs = nowMs
        }

        _status.value = _status.value.copy(
            lastAutoCopiedCode = cleanCode,
            lastAutoCopiedEmail = normalizedEmail,
            lastCopySource = source,
        )

        mainHandler.post {
            runCatching {
                val clipboard = context.getSystemService<ClipboardManager>()
                clipboard?.setPrimaryClip(ClipData.newPlainText("Hot-Reader OTP", cleanCode))
                val toastText = when (source) {
                    AutoCopySource.FIREBASE_SIGNAL ->
                        context.getString(R.string.hot_reader_auto_copied_firebase_toast, cleanCode)

                    AutoCopySource.LATEST_MAIL,
                    AutoCopySource.NONE,
                    -> context.getString(R.string.hot_reader_auto_copied_latest_toast, cleanCode)
                }
                Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
            }.onFailure { error ->
                Log.w(TAG, "Unable to auto-copy OTP to clipboard: ${error.message}")
            }
        }
    }

    internal fun findAccountForEmail(accounts: List<MailAccount>, targetEmail: String): MailAccount? {
        val normalizedTarget = OtpFirebaseSync.normalizeEmail(targetEmail)
        if (normalizedTarget.isEmpty()) return null
        return accounts.firstOrNull { account ->
            OtpFirebaseSync.normalizeEmail(account.email) == normalizedTarget
        }
    }

    internal fun shouldAutoCopyEvent(
        firebaseSignalCopyEnabled: Boolean,
        activeSignaledEmail: String,
        eventEmail: String,
    ): Boolean {
        if (!firebaseSignalCopyEnabled) return false
        val target = OtpFirebaseSync.normalizeEmail(activeSignaledEmail)
        val incoming = OtpFirebaseSync.normalizeEmail(eventEmail)
        return target.isNotEmpty() && target == incoming
    }

    internal fun shouldCopyOtp(
        previousKey: Pair<String, String>?,
        previousAtMs: Long,
        incomingKey: Pair<String, String>,
        nowMs: Long,
        windowMs: Long = DUPLICATE_COPY_WINDOW_MS,
    ): Boolean {
        if (incomingKey.second.isBlank()) return false
        if (previousKey == null) return true
        if (previousKey != incomingKey) return true
        return (nowMs - previousAtMs) >= windowMs
    }
}
