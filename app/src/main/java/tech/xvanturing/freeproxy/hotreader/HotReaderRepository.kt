package tech.xvanturing.freeproxy.hotreader

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val Context.hotReaderStore: DataStore<Preferences> by preferencesDataStore(name = "hot_reader")

@Serializable
data class HotReaderPreferences(
    val apiProvider: MailApiProvider = MailApiProvider.AUTO,
    val apiMode: MailApiMode = MailApiMode.AUTO,
    val filterType: MailFilterType = MailFilterType.FACEBOOK,
    val autoCopyLatestCode: Boolean = false,
    val autoCopyFirebaseSignal: Boolean = false,
)

data class OtpArrivalEvent(
    val email: String,
    val code: String,
    val timestampMs: Long,
)

class HotReaderRepository(context: Context) {

    private val store = context.applicationContext.hotReaderStore

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _newOtpEvents = MutableSharedFlow<OtpArrivalEvent>(extraBufferCapacity = 32)
    val newOtpEvents: SharedFlow<OtpArrivalEvent> = _newOtpEvents.asSharedFlow()

    val accounts: Flow<List<MailAccount>> = store.data.map { prefs ->
        prefs[KEY_ACCOUNTS].decodeOr(emptyList())
    }

    val preferences: Flow<HotReaderPreferences> = store.data.map { prefs ->
        prefs[KEY_PREFS].decodeOr(HotReaderPreferences())
    }

    suspend fun snapshotAccounts(): List<MailAccount> = accounts.first()

    suspend fun setPreferences(
        apiProvider: MailApiProvider,
        apiMode: MailApiMode,
        filterType: MailFilterType,
    ) {
        store.edit { prefs ->
            val existing = prefs[KEY_PREFS].decodeOr(HotReaderPreferences())
            prefs[KEY_PREFS] = json.encodeToString(
                existing.copy(
                    apiProvider = apiProvider,
                    apiMode = apiMode,
                    filterType = filterType,
                ),
            )
            val current = prefs[KEY_ACCOUNTS].decodeOr(emptyList<MailAccount>())
            if (current.isNotEmpty()) {
                val updated = current.map { account ->
                    if (
                        account.apiProvider != apiProvider ||
                        account.apiMode != apiMode ||
                        account.filterType != filterType
                    ) {
                        account.copy(
                            apiProvider = apiProvider,
                            apiMode = apiMode,
                            filterType = filterType,
                            lastError = "",
                        )
                    } else {
                        account
                    }
                }
                prefs[KEY_ACCOUNTS] = json.encodeToString(updated)
            }
        }
    }

    suspend fun setAutoCopyLatestCode(enabled: Boolean) {
        store.edit { prefs ->
            val existing = prefs[KEY_PREFS].decodeOr(HotReaderPreferences())
            if (existing.autoCopyLatestCode != enabled) {
                prefs[KEY_PREFS] = json.encodeToString(
                    existing.copy(autoCopyLatestCode = enabled),
                )
            }
        }
    }

    suspend fun setAutoCopyFirebaseSignal(enabled: Boolean) {
        store.edit { prefs ->
            val existing = prefs[KEY_PREFS].decodeOr(HotReaderPreferences())
            if (existing.autoCopyFirebaseSignal != enabled) {
                prefs[KEY_PREFS] = json.encodeToString(
                    existing.copy(autoCopyFirebaseSignal = enabled),
                )
            }
        }
    }

    /**
     * Saves one or many accounts. Duplicate emails (case-insensitive) are replaced in place
     * with the new token/mode/filter while placing newly added accounts at the top of the list.
     */
    suspend fun addAccounts(incoming: List<MailAccount>) {
        if (incoming.isEmpty()) return
        store.edit { prefs ->
            val current = prefs[KEY_ACCOUNTS].decodeOr(emptyList<MailAccount>()).toMutableList()
            val byEmail = LinkedHashMap<String, MailAccount>()

            // Newest incoming first so the top of the list shows the most recently pasted accounts.
            incoming.reversed().forEach { account ->
                val key = account.email.lowercase()
                if (!byEmail.containsKey(key)) {
                    byEmail[key] = account
                }
            }
            current.forEach { existing ->
                val key = existing.email.lowercase()
                if (!byEmail.containsKey(key)) {
                    byEmail[key] = existing
                }
            }

            prefs[KEY_ACCOUNTS] = json.encodeToString(byEmail.values.toList())
        }
    }

    suspend fun deleteAccount(id: String) {
        store.edit { prefs ->
            val updated = prefs[KEY_ACCOUNTS].decodeOr(emptyList<MailAccount>())
                .filterNot { it.id == id }
            prefs[KEY_ACCOUNTS] = json.encodeToString(updated)
        }
    }

    suspend fun deleteAll() {
        store.edit { prefs ->
            prefs[KEY_ACCOUNTS] = json.encodeToString(emptyList<MailAccount>())
        }
    }

    suspend fun updateAccountResults(updates: Map<String, MailFetchResult>) {
        if (updates.isEmpty()) return
        val nowMs = System.currentTimeMillis()
        val toSyncToFirebase = mutableListOf<Pair<String, String>>()
        val newlyArrivedOtps = mutableListOf<OtpArrivalEvent>()
        store.edit { prefs ->
            toSyncToFirebase.clear()
            newlyArrivedOtps.clear()
            val current = prefs[KEY_ACCOUNTS].decodeOr(emptyList<MailAccount>())
            var changed = false
            val next = current.map { account ->
                val result = updates[account.id] ?: return@map account
                if (result.status && result.code.isNotBlank()) {
                    toSyncToFirebase.add(account.email to result.code)
                    val isNewCode = result.code != account.lastCode ||
                        result.date != account.lastDate ||
                        result.content != account.lastContent
                    if (isNewCode) {
                        newlyArrivedOtps.add(
                            OtpArrivalEvent(
                                email = account.email,
                                code = result.code.trim(),
                                timestampMs = nowMs,
                            ),
                        )
                    }
                    val updatedAt = if (isNewCode || account.lastUpdatedAtMs == 0L) {
                        nowMs
                    } else {
                        account.lastUpdatedAtMs
                    }
                    if (isNewCode || account.lastError.isNotEmpty() || account.lastUpdatedAtMs == 0L) {
                        changed = true
                        account.copy(
                            lastCode = result.code,
                            lastContent = result.content.ifBlank { account.lastContent },
                            lastDate = result.date.ifBlank { account.lastDate },
                            lastError = "",
                            lastUpdatedAtMs = updatedAt,
                        )
                    } else {
                        account
                    }
                } else {
                    // Preserve any already-received code on transient failures or empty mailbox ticks.
                    val newContent = if (account.lastCode.isBlank() && result.content.isNotBlank()) {
                        result.content
                    } else {
                        account.lastContent
                    }
                    val newDate = if (account.lastCode.isBlank() && result.date.isNotBlank()) {
                        result.date
                    } else {
                        account.lastDate
                    }
                    val newError = if (account.lastCode.isBlank()) {
                        result.errorMessage
                    } else {
                        ""
                    }
                    if (newContent != account.lastContent ||
                        newDate != account.lastDate ||
                        newError != account.lastError
                    ) {
                        changed = true
                        account.copy(
                            lastContent = newContent,
                            lastDate = newDate,
                            lastError = newError,
                        )
                    } else {
                        account
                    }
                }
            }
            if (changed) {
                prefs[KEY_ACCOUNTS] = json.encodeToString(next)
            }
        }
        newlyArrivedOtps.forEach { event ->
            _newOtpEvents.tryEmit(event)
        }
        toSyncToFirebase.forEach { (email, code) ->
            OtpFirebaseSync.sendIfNew(email, code)
        }
    }

    private inline fun <reified T> String?.decodeOr(fallback: T): T {
        if (this.isNullOrEmpty()) return fallback
        return runCatching { json.decodeFromString<T>(this) }.getOrDefault(fallback)
    }

    private companion object {
        val KEY_ACCOUNTS = stringPreferencesKey("hot_reader_accounts")
        val KEY_PREFS = stringPreferencesKey("hot_reader_prefs")
    }
}
