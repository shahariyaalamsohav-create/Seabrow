package tech.xvanturing.freeproxy.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import tech.xvanturing.freeproxy.data.model.AutoClickerPreset
import tech.xvanturing.freeproxy.data.model.AutoClickerPresetImportResult
import tech.xvanturing.freeproxy.data.model.AutoClickerPresetTransfer
import tech.xvanturing.freeproxy.data.model.AutoClickerProfile
import tech.xvanturing.freeproxy.data.model.AutoClickerProfileMatcher
import tech.xvanturing.freeproxy.data.model.SavedClickTarget
import java.util.UUID

private val Context.autoClickerProfileStore: DataStore<Preferences> by preferencesDataStore(
    name = "auto_clicker_profiles",
)

/**
 * Persists Auto Clicker profiles (`Profile 1`, `Profile 2`, …) and the currently active profile ID
 * in DataStore Preferences so each profile keeps its own click target coordinates and delays.
 */
class AutoClickerProfileRepository(context: Context) {

    private val store = context.applicationContext.autoClickerProfileStore

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val profiles: Flow<List<AutoClickerProfile>> = store.data.map { prefs ->
        decodeProfilesOrDefault(prefs[KEY_PROFILES])
    }

    val activeProfileId: Flow<String> = store.data.map { prefs ->
        val list = decodeProfilesOrDefault(prefs[KEY_PROFILES])
        val storedId = prefs[KEY_ACTIVE_PROFILE_ID]
        if (storedId != null && list.any { it.id == storedId }) {
            storedId
        } else {
            list.first().id
        }
    }

    val activeProfile: Flow<AutoClickerProfile> = combine(profiles, activeProfileId) { list, activeId ->
        list.firstOrNull { it.id == activeId } ?: list.first()
    }

    val presets: Flow<List<AutoClickerPreset>> = store.data.map { prefs ->
        decodePresets(prefs[KEY_PRESETS])
    }

    suspend fun snapshotProfiles(): List<AutoClickerProfile> = profiles.first()

    suspend fun snapshotActiveProfile(): AutoClickerProfile = activeProfile.first()

    suspend fun snapshotPresets(): List<AutoClickerPreset> = presets.first()

    suspend fun setActiveProfile(profileId: String) {
        store.edit { prefs ->
            val list = decodeProfilesOrDefault(prefs[KEY_PROFILES])
            if (list.any { it.id == profileId }) {
                prefs[KEY_PROFILES] = json.encodeToString(list)
                prefs[KEY_ACTIVE_PROFILE_ID] = profileId
            }
        }
    }

    /**
     * One-time upgrade helper so existing installs that previously only had P1 & P2
     * automatically gain Profile 3 (`auto_clicker_p3`) without overwriting saved targets.
     */
    suspend fun ensureDefaultProfile3IfNeeded() {
        ensureDefaultProfilesUpTo7IfNeeded()
    }

    /**
     * One-time upgrade helper so existing installs automatically gain Profiles 3 through 7
     * (`auto_clicker_p3`..`auto_clicker_p7`) without overwriting saved targets or custom names.
     */
    suspend fun ensureDefaultProfilesUpTo7IfNeeded() {
        store.edit { prefs ->
            if (prefs[KEY_SEEDED_P7] == true) return@edit
            val list = decodeProfilesOrDefault(prefs[KEY_PROFILES]).toMutableList()
            var changed = false
            for (number in 1..7) {
                if (list.none { it.number == number }) {
                    list += AutoClickerProfile(
                        id = "profile$number",
                        number = number,
                        name = "Profile $number",
                    )
                    changed = true
                }
            }
            if (changed) {
                list.sortBy { it.number }
                prefs[KEY_PROFILES] = json.encodeToString(list)
            }
            prefs[KEY_SEEDED_P3] = true
            prefs[KEY_SEEDED_P7] = true
        }
    }

    suspend fun createProfile(customName: String? = null): AutoClickerProfile {
        var created: AutoClickerProfile? = null
        store.edit { prefs ->
            val list = decodeProfilesOrDefault(prefs[KEY_PROFILES]).toMutableList()
            val usedNumbers = list.map { it.number }.toSet()
            var nextNum = 1
            while (nextNum in usedNumbers) {
                nextNum++
            }
            val profile = AutoClickerProfile(
                id = "profile$nextNum",
                number = nextNum,
                name = customName?.trim()?.takeIf { it.isNotEmpty() } ?: "Profile $nextNum",
                targets = emptyList(),
            )
            list += profile
            prefs[KEY_PROFILES] = json.encodeToString(list)
            prefs[KEY_ACTIVE_PROFILE_ID] = profile.id
            created = profile
        }
        return created!!
    }

    suspend fun deleteProfile(profileId: String) {
        store.edit { prefs ->
            val list = decodeProfilesOrDefault(prefs[KEY_PROFILES])
            if (list.size <= 1) return@edit
            val remaining = list.filterNot { it.id == profileId }
            if (remaining.isEmpty()) return@edit
            prefs[KEY_PROFILES] = json.encodeToString(remaining)
            val currentActive = prefs[KEY_ACTIVE_PROFILE_ID]
            if (currentActive == profileId || remaining.none { it.id == currentActive }) {
                prefs[KEY_ACTIVE_PROFILE_ID] = remaining.first().id
            }
        }
    }

    suspend fun saveTargetsForProfile(profileId: String, targets: List<SavedClickTarget>) {
        store.edit { prefs ->
            val list = decodeProfilesOrDefault(prefs[KEY_PROFILES]).toMutableList()
            val idx = list.indexOfFirst { it.id == profileId }
            if (idx >= 0) {
                if (list[idx].targets != targets) {
                    list[idx] = list[idx].copy(targets = targets)
                    prefs[KEY_PROFILES] = json.encodeToString(list)
                }
            }
        }
    }

    suspend fun findProfile(query: String): AutoClickerProfile? {
        val list = snapshotProfiles()
        return AutoClickerProfileMatcher.match(list, query)
    }

    suspend fun findAndActivateProfile(query: String): AutoClickerProfile? {
        val list = snapshotProfiles()
        val matched = AutoClickerProfileMatcher.match(list, query) ?: return null
        setActiveProfile(matched.id)
        return matched
    }

    suspend fun savePreset(
        name: String,
        profilesSnapshot: List<AutoClickerProfile>,
        activeProfileIdSnapshot: String,
        leadBeforeConnectSeconds: Int,
        durationSeconds: Int,
        nextLoopShiftSeconds: Int,
        autoLoopEnabled: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
    ): AutoClickerPreset {
        val cleanName = name.trim().ifEmpty { "Preset" }
        val normalizedProfiles = if (profilesSnapshot.isNotEmpty()) profilesSnapshot else defaultProfiles()
        val resolvedActiveId = activeProfileIdSnapshot.takeIf { id ->
            normalizedProfiles.any { it.id == id }
        } ?: normalizedProfiles.first().id

        val preset = AutoClickerPreset(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            createdAtMillis = nowMillis,
            profiles = normalizedProfiles,
            activeProfileId = resolvedActiveId,
            leadBeforeConnectSeconds = leadBeforeConnectSeconds,
            durationSeconds = durationSeconds,
            nextLoopShiftSeconds = nextLoopShiftSeconds,
            autoLoopEnabled = autoLoopEnabled,
        )
        store.edit { prefs ->
            val list = decodePresets(prefs[KEY_PRESETS]).toMutableList()
            list.add(0, preset)
            prefs[KEY_PRESETS] = json.encodeToString(list)
        }
        return preset
    }

    suspend fun overwritePreset(
        presetId: String,
        profilesSnapshot: List<AutoClickerProfile>,
        activeProfileIdSnapshot: String,
        leadBeforeConnectSeconds: Int,
        durationSeconds: Int,
        nextLoopShiftSeconds: Int,
        autoLoopEnabled: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
    ): AutoClickerPreset? {
        val normalizedProfiles = if (profilesSnapshot.isNotEmpty()) profilesSnapshot else defaultProfiles()
        val resolvedActiveId = activeProfileIdSnapshot.takeIf { id ->
            normalizedProfiles.any { it.id == id }
        } ?: normalizedProfiles.first().id
        var updated: AutoClickerPreset? = null
        store.edit { prefs ->
            val list = decodePresets(prefs[KEY_PRESETS]).toMutableList()
            val idx = list.indexOfFirst { it.id == presetId }
            if (idx >= 0) {
                val next = list[idx].copy(
                    createdAtMillis = nowMillis,
                    profiles = normalizedProfiles,
                    activeProfileId = resolvedActiveId,
                    leadBeforeConnectSeconds = leadBeforeConnectSeconds,
                    durationSeconds = durationSeconds,
                    nextLoopShiftSeconds = nextLoopShiftSeconds,
                    autoLoopEnabled = autoLoopEnabled,
                )
                list[idx] = next
                prefs[KEY_PRESETS] = json.encodeToString(list)
                updated = next
            }
        }
        return updated
    }

    suspend fun renamePreset(presetId: String, newName: String): Boolean {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return false
        var renamed = false
        store.edit { prefs ->
            val list = decodePresets(prefs[KEY_PRESETS]).toMutableList()
            val idx = list.indexOfFirst { it.id == presetId }
            if (idx >= 0) {
                list[idx] = list[idx].copy(name = cleanName)
                prefs[KEY_PRESETS] = json.encodeToString(list)
                renamed = true
            }
        }
        return renamed
    }

    suspend fun deletePreset(presetId: String) {
        store.edit { prefs ->
            val list = decodePresets(prefs[KEY_PRESETS])
            val remaining = list.filterNot { it.id == presetId }
            if (remaining.size != list.size) {
                prefs[KEY_PRESETS] = json.encodeToString(remaining)
            }
        }
    }

    suspend fun importPresets(incoming: List<AutoClickerPreset>): AutoClickerPresetImportResult {
        var result = AutoClickerPresetImportResult(addedCount = 0, skippedDuplicates = 0)
        store.edit { prefs ->
            val existing = decodePresets(prefs[KEY_PRESETS])
            val (merged, importResult) = AutoClickerPresetTransfer.mergePresets(existing, incoming)
            result = importResult
            if (importResult.addedCount > 0) {
                prefs[KEY_PRESETS] = json.encodeToString(merged)
            }
        }
        return result
    }

    /** Atomically replaces all saved profiles and active profile ID (used when applying a preset). */
    suspend fun replaceAllProfiles(
        newProfiles: List<AutoClickerProfile>,
        newActiveProfileId: String,
    ) {
        val safeProfiles = if (newProfiles.isNotEmpty()) newProfiles else defaultProfiles()
        val safeActiveId = newActiveProfileId.takeIf { id ->
            safeProfiles.any { it.id == id }
        } ?: safeProfiles.first().id
        store.edit { prefs ->
            prefs[KEY_PROFILES] = json.encodeToString(safeProfiles)
            prefs[KEY_ACTIVE_PROFILE_ID] = safeActiveId
            prefs[KEY_SEEDED_P3] = true
        }
    }

    private fun decodeProfilesOrDefault(raw: String?): List<AutoClickerProfile> {
        if (!raw.isNullOrBlank()) {
            val decoded = runCatching {
                json.decodeFromString<List<AutoClickerProfile>>(raw)
            }.getOrNull()
            if (!decoded.isNullOrEmpty()) {
                return decoded
            }
        }
        return defaultProfiles()
    }

    private fun decodePresets(raw: String?): List<AutoClickerPreset> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString<List<AutoClickerPreset>>(raw)
        }.getOrDefault(emptyList())
    }

    private companion object {
        val KEY_PROFILES = stringPreferencesKey("profiles_json")
        val KEY_ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")
        val KEY_SEEDED_P3 = booleanPreferencesKey("seeded_profile_3")
        val KEY_SEEDED_P7 = booleanPreferencesKey("seeded_profiles_up_to_7")
        val KEY_PRESETS = stringPreferencesKey("clicker_presets_json")

        fun defaultProfiles(): List<AutoClickerProfile> = (1..7).map { number ->
            AutoClickerProfile(id = "profile$number", number = number, name = "Profile $number")
        }
    }
}
