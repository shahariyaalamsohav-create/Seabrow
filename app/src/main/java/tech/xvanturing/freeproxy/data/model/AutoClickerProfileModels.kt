package tech.xvanturing.freeproxy.data.model

import kotlinx.serialization.Serializable
import tech.xvanturing.freeproxy.vpn.ClickTargetPoint

/** Persisted floating click target belonging to an [AutoClickerProfile]. */
@Serializable
data class SavedClickTarget(
    val id: Int,
    val x: Float,
    val y: Float,
    val delayValue: Long = DEFAULT_DELAY_VALUE,
    val delayUnitName: String = UNIT_MILLISECONDS,
) {
    val delayMs: Long
        get() {
            val multiplier = when (delayUnitName) {
                UNIT_SECONDS -> 1_000L
                UNIT_MINUTES -> 60_000L
                else -> 1L
            }
            return (delayValue * multiplier).coerceAtLeast(MIN_DELAY_MS)
        }

    fun toClickTargetPoint(): ClickTargetPoint = ClickTargetPoint(
        id = id,
        x = x,
        y = y,
        delayMs = delayMs,
    )

    companion object {
        const val DEFAULT_DELAY_VALUE = 300L
        const val MIN_DELAY_MS = 40L
        const val UNIT_MILLISECONDS = "MILLISECONDS"
        const val UNIT_SECONDS = "SECONDS"
        const val UNIT_MINUTES = "MINUTES"
    }
}

/** Named Auto Clicker profile (`Profile 1`, `Profile 2`, …) with its own click targets and delays. */
@Serializable
data class AutoClickerProfile(
    val id: String,
    val number: Int,
    val name: String,
    val targets: List<SavedClickTarget> = emptyList(),
) {
    val shortBadge: String
        get() = "P$number"

    /** Dedicated Firebase Realtime Database node for this profile (`auto_clicker_p1`, `auto_clicker_p2`, …). */
    val firebaseNodeName: String
        get() = "auto_clicker_p$number"
}

/** Named saved snapshot of all Auto Clicker profiles, target coordinates, delays, and timing settings. */
@Serializable
data class AutoClickerPreset(
    val id: String,
    val name: String,
    val createdAtMillis: Long,
    val profiles: List<AutoClickerProfile>,
    val activeProfileId: String,
    val leadBeforeConnectSeconds: Int = 5,
    val durationSeconds: Int = 15,
    val nextLoopShiftSeconds: Int = 0,
    val autoLoopEnabled: Boolean = true,
) {
    val totalTargets: Int
        get() = profiles.sumOf { it.targets.size }
}

sealed interface AutoClickerFirebaseCommand {
    data class StartClick(
        val profileQuery: String? = null,
        val customDelayMs: Long? = null,
    ) : AutoClickerFirebaseCommand

    data class StartAll(
        val customDelayMs: Long? = null,
    ) : AutoClickerFirebaseCommand

    data class StopClick(
        val profileQuery: String? = null,
    ) : AutoClickerFirebaseCommand
}

object AutoClickerProfileMatcher {

    /**
     * Resolves a user/Firebase profile query (e.g. `"profile1"`, `"Profile 2"`, `"profile_2"`,
     * `"p2"`, `"2"`, `"start_profile_2"`, `"stop_profile_2"`) against the saved [profiles] list.
     */
    fun match(profiles: List<AutoClickerProfile>, rawQuery: String?): AutoClickerProfile? {
        if (profiles.isEmpty() || rawQuery.isNullOrBlank()) return null
        val cleaned = rawQuery.trim().lowercase()
        val compact = cleaned.replace(Regex("[\\s_-]+"), "")

        // 1) Exact id or normalized name match
        profiles.firstOrNull { profile ->
            profile.id.lowercase() == cleaned ||
                profile.id.lowercase().replace(Regex("[\\s_-]+"), "") == compact ||
                profile.name.lowercase() == cleaned ||
                profile.name.lowercase().replace(Regex("[\\s_-]+"), "") == compact
        }?.let { return it }

        // 2) Numeric / prefixed profile number match ("1", "p2", "profile2", "start_profile_2", "stop_p2")
        val number = extractProfileNumber(compact) ?: extractStopProfileNumber(compact)
        if (number != null) {
            profiles.firstOrNull { it.number == number }?.let { return it }
        }
        return null
    }

    internal fun extractProfileNumber(compactLower: String): Int? {
        compactLower.toIntOrNull()?.let { return it }
        val match = Regex("^(?:autoclicker)?(?:start)?(?:click)?(?:profile|prof|p)(\\d+)$").find(compactLower)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    internal fun extractStopProfileNumber(compactLower: String): Int? {
        val match = Regex("^stop(?:autoclicker)?(?:click)?(?:profile|prof|p)(\\d+)$").find(compactLower)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()
    }
}

object AutoClickerFirebaseParser {

    /**
     * Parses Firebase Realtime Database `auto_clicker` payloads into an [AutoClickerFirebaseCommand].
     *
     * Supported formats:
     * - `{"action": "start_click"}` (starts currently active profile)
     * - `{"action": "start_click", "profile": "profile2", "delay": 500}`
     * - `{"action": "profile2"}` / `{"action": "profile_2"}` / `{"action": "start_profile_2"}`
     * - `{"profile": "profile1"}` (implicit start for that profile)
     * - `{"action": "start_all"}` / `"p1p2"` / `"all"` (starts all profiles concurrently)
     * - `"profile2"` / `"Profile 2"` / `"start_click"` / `"stop_click"` (plain string value)
     * - `{"action": "stop_click"}` / `{"action": "stop"}` (stops all profiles)
     * - `{"action": "stop_click", "profile": "profile2"}` / `"stop_profile2"` / `"stop_p1"` (stops only that profile)
     */
    fun parse(
        actionRaw: Any?,
        profileRaw: Any?,
        delayRaw: Any?,
        rawValue: Any?,
    ): AutoClickerFirebaseCommand? {
        val actionStr = (actionRaw?.toString() ?: (rawValue as? String))?.trim().orEmpty()
        val actionLower = actionStr.lowercase()
        val actionCompact = actionLower.replace(Regex("[\\s_-]+"), "")

        val profileStr = profileRaw?.toString()?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("null", ignoreCase = true)
        }
        val delayMs = parseDelayMs(delayRaw)

        if (actionCompact == "stopclick" || actionCompact == "stop" || actionCompact == "stopall") {
            return AutoClickerFirebaseCommand.StopClick(profileQuery = profileStr)
        }

        // Action names a specific profile stop (e.g. "stop_profile1", "stop_p2")
        if (actionCompact.isNotEmpty() && AutoClickerProfileMatcher.extractStopProfileNumber(actionCompact) != null) {
            return AutoClickerFirebaseCommand.StopClick(profileQuery = profileStr ?: actionStr)
        }

        if (
            actionCompact == "startall" ||
            actionCompact == "all" ||
            actionCompact == "profile1profile2" ||
            Regex("^p\\d+(?:p\\d+)+$").matches(actionCompact)
        ) {
            return AutoClickerFirebaseCommand.StartAll(customDelayMs = delayMs)
        }

        if (actionCompact == "startclick" || actionCompact == "start") {
            return AutoClickerFirebaseCommand.StartClick(
                profileQuery = profileStr,
                customDelayMs = delayMs,
            )
        }

        // Action itself names a profile (e.g. "profile1", "profile_2", "Profile 2", "p2", "start_profile_2")
        if (actionCompact.isNotEmpty() && AutoClickerProfileMatcher.extractProfileNumber(actionCompact) != null) {
            return AutoClickerFirebaseCommand.StartClick(
                profileQuery = profileStr ?: actionStr,
                customDelayMs = delayMs,
            )
        }

        // Profile field alone without an explicit action starts that profile
        if (profileStr != null && actionCompact.isEmpty()) {
            return AutoClickerFirebaseCommand.StartClick(
                profileQuery = profileStr,
                customDelayMs = delayMs,
            )
        }

        return null
    }

    /**
     * Parses a dedicated per-profile Firebase Realtime Database node (`auto_clicker_p1`,
     * `auto_clicker_p2`, …).
     *
     * Supports:
     * - `{"action": "start_click", "delay": 300}` / `{"action": "start"}` / `{"status": "on"}` / `{"running": true}`
     * - `"start_click"` / `"start"` / `"click"` / `"run"` / `"on"` / `true` / `1`
     * - `{"action": "stop_click"}` / `{"action": "stop"}` / `{"running": false}`
     * - `"stop_click"` / `"stop"` / `"off"` / `"idle"` / `false` / `0`
     */
    fun parseProfileNode(
        profileKey: String,
        actionRaw: Any?,
        delayRaw: Any?,
        rawValue: Any?,
    ): AutoClickerFirebaseCommand? {
        val cleanProfile = profileKey.trim()
        if (cleanProfile.isEmpty()) return null
        val delayMs = parseDelayMs(delayRaw)

        if (actionRaw is Boolean || (actionRaw == null && rawValue is Boolean)) {
            val flag = (actionRaw as? Boolean) ?: (rawValue as Boolean)
            return if (flag) {
                AutoClickerFirebaseCommand.StartClick(profileQuery = cleanProfile, customDelayMs = delayMs)
            } else {
                AutoClickerFirebaseCommand.StopClick(profileQuery = cleanProfile)
            }
        }

        if (actionRaw is Number || (actionRaw == null && rawValue is Number)) {
            val num = ((actionRaw as? Number) ?: (rawValue as Number)).toLong()
            return if (num > 0L) {
                AutoClickerFirebaseCommand.StartClick(profileQuery = cleanProfile, customDelayMs = delayMs)
            } else {
                AutoClickerFirebaseCommand.StopClick(profileQuery = cleanProfile)
            }
        }

        val actionStr = (actionRaw?.toString() ?: (rawValue as? String))?.trim().orEmpty()
        val compact = actionStr.lowercase().replace(Regex("[\\s_-]+"), "")
        return when (compact) {
            "startclick", "start", "click", "run", "running", "on", "active", "enable", "enabled", "true", "1" ->
                AutoClickerFirebaseCommand.StartClick(profileQuery = cleanProfile, customDelayMs = delayMs)

            "stopclick", "stop", "pause", "paused", "off", "disable", "disabled", "false", "0", "idle" ->
                AutoClickerFirebaseCommand.StopClick(profileQuery = cleanProfile)

            else -> {
                if (compact.isNotEmpty() && AutoClickerProfileMatcher.extractProfileNumber(compact) != null) {
                    AutoClickerFirebaseCommand.StartClick(profileQuery = cleanProfile, customDelayMs = delayMs)
                } else if (compact.isNotEmpty() && AutoClickerProfileMatcher.extractStopProfileNumber(compact) != null) {
                    AutoClickerFirebaseCommand.StopClick(profileQuery = cleanProfile)
                } else {
                    null
                }
            }
        }
    }

    private fun parseDelayMs(delayRaw: Any?): Long? = when (delayRaw) {
        is Number -> delayRaw.toLong().takeIf { it > 0L }
        is String -> delayRaw.trim().toLongOrNull()?.takeIf { it > 0L }
        else -> null
    }
}
