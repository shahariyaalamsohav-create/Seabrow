package tech.xvanturing.freeproxy.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class AutoClickerPresetExportBundle(
    val format: String = FORMAT_ID,
    val version: Int = CURRENT_VERSION,
    val presets: List<AutoClickerPreset> = emptyList(),
) {
    companion object {
        const val FORMAT_ID = "sra_clicker_presets"
        const val CURRENT_VERSION = 1
    }
}

data class AutoClickerPresetImportResult(
    val addedCount: Int,
    val skippedDuplicates: Int,
)

/**
 * Serializes and parses [AutoClickerPreset] lists for device-to-device transfer via JSON file
 * or clipboard copy/paste.
 *
 * Supported import formats:
 * 1. SRA versioned bundle (`{"format": "sra_clicker_presets", "version": 1, "presets": [...]}`)
 * 2. Plain JSON array (`[{...}, ...]`)
 * 3. Single [AutoClickerPreset] JSON object (`{...}`)
 */
object AutoClickerPresetTransfer {

    private val prettyJson = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    /** Exports one or more presets as a pretty-printed versioned JSON bundle. */
    fun exportToJson(presets: List<AutoClickerPreset>): String =
        prettyJson.encodeToString(
            AutoClickerPresetExportBundle(
                format = AutoClickerPresetExportBundle.FORMAT_ID,
                version = AutoClickerPresetExportBundle.CURRENT_VERSION,
                presets = presets,
            ),
        )

    /** Exports a single preset wrapped in the same versioned bundle format for easy sharing. */
    fun exportSingleToJson(preset: AutoClickerPreset): String = exportToJson(listOf(preset))

    /** Parses raw JSON text (bundle, array, or single preset) into sanitized [AutoClickerPreset] items. */
    fun parseImport(
        rawText: String,
        idGenerator: () -> String = { UUID.randomUUID().toString() },
    ): List<AutoClickerPreset> {
        val cleaned = rawText.removePrefix("\uFEFF").trim()
        if (cleaned.isEmpty() || (!cleaned.startsWith("{") && !cleaned.startsWith("["))) {
            return emptyList()
        }

        // 1) Versioned bundle {"format": "sra_clicker_presets", "version": 1, "presets": [...]}
        runCatching {
            lenientJson.decodeFromString<AutoClickerPresetExportBundle>(cleaned)
        }.getOrNull()?.presets?.takeIf { it.isNotEmpty() }?.let { list ->
            return deduplicate(list.mapNotNull { it.sanitized(idGenerator) })
        }

        // 2) Direct JSON array of presets
        runCatching {
            lenientJson.decodeFromString<List<AutoClickerPreset>>(cleaned)
        }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { list ->
            return deduplicate(list.mapNotNull { it.sanitized(idGenerator) })
        }

        // 3) Single preset JSON object
        runCatching {
            lenientJson.decodeFromString<AutoClickerPreset>(cleaned)
        }.getOrNull()?.let { single ->
            return listOfNotNull(single.sanitized(idGenerator))
        }

        return emptyList()
    }

    /**
     * Merges [incoming] presets at the top of [existing], skipping exact duplicates by
     * name, profiles/targets/delays, and timing settings, while ensuring unique IDs.
     */
    fun mergePresets(
        existing: List<AutoClickerPreset>,
        incoming: List<AutoClickerPreset>,
        idGenerator: () -> String = { UUID.randomUUID().toString() },
    ): Pair<List<AutoClickerPreset>, AutoClickerPresetImportResult> {
        if (incoming.isEmpty()) {
            return existing to AutoClickerPresetImportResult(addedCount = 0, skippedDuplicates = 0)
        }
        val existingKeys = existing.mapTo(mutableSetOf()) { it.dedupKey() }
        val existingIds = existing.mapTo(mutableSetOf()) { it.id }
        val newlyAdded = mutableListOf<AutoClickerPreset>()
        var skipped = 0

        for (candidate in incoming) {
            val sanitized = candidate.sanitized(idGenerator) ?: continue
            val key = sanitized.dedupKey()
            if (key in existingKeys) {
                skipped++
                continue
            }
            var uniqueId = sanitized.id
            if (uniqueId.isBlank() || uniqueId in existingIds) {
                uniqueId = idGenerator()
            }
            existingKeys += key
            existingIds += uniqueId
            newlyAdded += sanitized.copy(id = uniqueId)
        }

        return (newlyAdded + existing) to AutoClickerPresetImportResult(
            addedCount = newlyAdded.size,
            skippedDuplicates = skipped,
        )
    }

    private fun AutoClickerPreset.sanitized(idGenerator: () -> String): AutoClickerPreset? {
        if (profiles.isEmpty()) return null
        val cleanName = name.trim().ifEmpty { "Imported Preset" }
        val cleanProfiles = profiles.mapIndexed { idx, profile ->
            val number = profile.number.takeIf { it > 0 } ?: (idx + 1)
            val profileId = profile.id.trim().ifEmpty { "profile$number" }
            val profileName = profile.name.trim().ifEmpty { "Profile $number" }
            val cleanTargets = profile.targets.mapIndexed { targetIdx, target ->
                target.copy(
                    id = target.id.takeIf { it > 0 } ?: (targetIdx + 1),
                    delayValue = target.delayValue.coerceAtLeast(1L),
                    delayUnitName = when (target.delayUnitName) {
                        SavedClickTarget.UNIT_SECONDS,
                        SavedClickTarget.UNIT_MINUTES,
                        -> target.delayUnitName

                        else -> SavedClickTarget.UNIT_MILLISECONDS
                    },
                )
            }
            profile.copy(
                id = profileId,
                number = number,
                name = profileName,
                targets = cleanTargets,
            )
        }
        val resolvedActiveId = activeProfileId.trim().takeIf { id ->
            cleanProfiles.any { it.id == id }
        } ?: cleanProfiles.first().id

        return copy(
            id = id.trim().ifEmpty { idGenerator() },
            name = cleanName.take(40),
            createdAtMillis = createdAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
            profiles = cleanProfiles,
            activeProfileId = resolvedActiveId,
            leadBeforeConnectSeconds = leadBeforeConnectSeconds.coerceIn(0, 86_400),
            durationSeconds = durationSeconds.coerceIn(1, 86_400),
            nextLoopShiftSeconds = nextLoopShiftSeconds.coerceIn(-3_600, 3_600),
        )
    }

    private fun AutoClickerPreset.dedupKey(): String = buildString {
        append(name.trim().lowercase())
        append('|')
        append(leadBeforeConnectSeconds)
        append('|')
        append(durationSeconds)
        append('|')
        append(nextLoopShiftSeconds)
        append('|')
        append(autoLoopEnabled)
        append('|')
        append(activeProfileId.trim().lowercase())
        profiles.forEach { p ->
            append("||")
            append(p.number)
            append(':')
            append(p.name.trim().lowercase())
            p.targets.forEach { t ->
                append('[')
                append(t.id)
                append(',')
                append(t.x.toInt())
                append(',')
                append(t.y.toInt())
                append(',')
                append(t.delayMs)
                append(']')
            }
        }
    }

    private fun deduplicate(list: List<AutoClickerPreset>): List<AutoClickerPreset> {
        val seen = mutableSetOf<String>()
        return list.filter { seen.add(it.dedupKey()) }
    }
}
