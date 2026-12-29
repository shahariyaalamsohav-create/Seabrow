package tech.xvanturing.freeproxy.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

@Serializable
data class ProxyProfileExportBundle(
    val version: Int = CURRENT_VERSION,
    val profiles: List<ProxyProfile> = emptyList(),
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

data class ProxyProfileImportResult(
    val addedCount: Int,
    val skippedDuplicates: Int,
)

/**
 * Serializes and parses [ProxyProfile] lists for file export/import and clipboard transfer.
 *
 * Supported import formats:
 * 1. SRA JSON bundle (`{"version": 1, "profiles": [...]}`)
 * 2. Plain JSON array (`[{...}, ...]`) or single JSON object (`{...}`)
 * 3. Proxy URI lines (`socks5://user:pass@host:port#Name`, `http://host:port`)
 * 4. Standard proxy lines (`host:port`, `host:port:user:pass`, `user:pass@host:port`,
 *    or pipe-delimited `socks5|host|port|user|pass|name`)
 */
object ProxyProfileTransfer {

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

    /** Exports profiles as a versioned pretty-printed JSON backup preserving every setting. */
    fun exportToJson(profiles: List<ProxyProfile>): String =
        prettyJson.encodeToString(
            ProxyProfileExportBundle(
                version = ProxyProfileExportBundle.CURRENT_VERSION,
                profiles = profiles,
            ),
        )

    /** Exports profiles as one URI line per profile (`socks5://user:pass@host:port#Name`). */
    fun exportToUriLines(profiles: List<ProxyProfile>): String =
        profiles.joinToString("\n") { profile ->
            val scheme = when (profile.type) {
                ProxyType.SOCKS5 -> "socks5"
                ProxyType.HTTP -> "http"
            }
            val auth = if (profile.username.isNotEmpty()) {
                val u = urlEncode(profile.username)
                val p = urlEncode(profile.password)
                "$u:$p@"
            } else {
                ""
            }
            val hostPart = if (profile.host.contains(":") && !profile.host.startsWith("[")) {
                "[${profile.host}]"
            } else {
                profile.host
            }
            val cleanName = profile.name.trim()
            val fragment = if (cleanName.isNotEmpty() && cleanName != "${profile.host}:${profile.port}") {
                "#${urlEncode(cleanName)}"
            } else {
                ""
            }
            "$scheme://$auth$hostPart:${profile.port}$fragment"
        }

    /**
     * Parses raw JSON or multi-line proxy text into valid [ProxyProfile] instances with fresh IDs.
     */
    fun parseImport(
        rawText: String,
        defaultType: ProxyType = ProxyType.SOCKS5,
        idGenerator: () -> String = { UUID.randomUUID().toString() },
    ): List<ProxyProfile> {
        val cleaned = rawText.removePrefix("\uFEFF").trim()
        if (cleaned.isEmpty()) return emptyList()

        // 1) Try JSON formats first when input starts with '{' or '['
        if (cleaned.startsWith("{") || cleaned.startsWith("[")) {
            val fromJson = parseJsonImport(cleaned, idGenerator)
            if (fromJson.isNotEmpty()) {
                return deduplicateImported(fromJson)
            }
        }

        // 2) Fallback: line-by-line URI / host:port(:user:pass) / pipe parser
        val parsedLines = cleaned.lineSequence()
            .map { it.removePrefix("\uFEFF").trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
            .mapNotNull { line -> parseProxyLine(line, defaultType, idGenerator) }
            .toList()

        return deduplicateImported(parsedLines)
    }

    /**
     * Merges [incoming] profiles into [existing], skipping exact duplicates by
     * `(type, host.lowercase(), port, username, password)`.
     */
    fun mergeProfiles(
        existing: List<ProxyProfile>,
        incoming: List<ProxyProfile>,
        idGenerator: () -> String = { UUID.randomUUID().toString() },
    ): Pair<List<ProxyProfile>, ProxyProfileImportResult> {
        if (incoming.isEmpty()) {
            return existing to ProxyProfileImportResult(addedCount = 0, skippedDuplicates = 0)
        }
        val existingKeys = existing.mapTo(mutableSetOf()) { it.dedupKey() }
        val existingIds = existing.mapTo(mutableSetOf()) { it.id }
        val merged = existing.toMutableList()
        var added = 0
        var skipped = 0

        for (candidate in incoming) {
            val normalized = candidate.sanitized(idGenerator) ?: continue
            val key = normalized.dedupKey()
            if (key in existingKeys) {
                skipped++
                continue
            }
            var uniqueId = normalized.id
            if (uniqueId.isBlank() || uniqueId in existingIds) {
                uniqueId = idGenerator()
            }
            existingKeys += key
            existingIds += uniqueId
            merged += normalized.copy(id = uniqueId)
            added++
        }

        return merged to ProxyProfileImportResult(addedCount = added, skippedDuplicates = skipped)
    }

    private fun parseJsonImport(
        cleaned: String,
        idGenerator: () -> String,
    ): List<ProxyProfile> {
        // 1a) Versioned bundle {"version": 1, "profiles": [...]}
        runCatching {
            lenientJson.decodeFromString<ProxyProfileExportBundle>(cleaned)
        }.getOrNull()?.profiles?.takeIf { it.isNotEmpty() }?.let { list ->
            return list.mapNotNull { it.sanitized(idGenerator) }
        }

        // 1b) Direct array of ProxyProfile
        runCatching {
            lenientJson.decodeFromString<List<ProxyProfile>>(cleaned)
        }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { list ->
            return list.mapNotNull { it.sanitized(idGenerator) }
        }

        // 1c) Single ProxyProfile JSON object
        runCatching {
            lenientJson.decodeFromString<ProxyProfile>(cleaned)
        }.getOrNull()?.let { single ->
            return listOfNotNull(single.sanitized(idGenerator))
        }

        return emptyList()
    }

    private fun parseProxyLine(
        line: String,
        defaultType: ProxyType,
        idGenerator: () -> String,
    ): ProxyProfile? {
        // Pipe-delimited format: socks5|host|port|user|pass|name or host|port|user|pass
        if (line.contains("|") && !line.contains("://")) {
            val parts = line.split("|").map { it.trim() }
            if (parts.size >= 2) {
                val firstLower = parts[0].lowercase()
                val explicitType = when (firstLower) {
                    "socks5", "socks" -> ProxyType.SOCKS5
                    "http", "https" -> ProxyType.HTTP
                    else -> null
                }
                val offset = if (explicitType != null) 1 else 0
                if (parts.size >= offset + 2) {
                    val host = parts[offset]
                    val port = parts[offset + 1].toIntOrNull()
                    if (host.isNotBlank() && port != null && port in 1..65535) {
                        val user = parts.getOrNull(offset + 2).orEmpty()
                        val pass = parts.getOrNull(offset + 3).orEmpty()
                        val name = parts.getOrNull(offset + 4).orEmpty().ifBlank { "$host:$port" }
                        return ProxyProfile(
                            id = idGenerator(),
                            name = name,
                            type = explicitType ?: defaultType,
                            host = host,
                            port = port,
                            username = user,
                            password = pass,
                        )
                    }
                }
            }
        }

        // Extract optional #Name fragment
        val hashIdx = line.indexOf('#')
        val mainPart = if (hashIdx >= 0) line.substring(0, hashIdx).trim() else line
        val fragmentName = if (hashIdx >= 0) {
            urlDecode(line.substring(hashIdx + 1).trim())
        } else {
            ""
        }

        // Detect scheme (socks5://, socks://, http://, https://)
        var type = defaultType
        var remainder = mainPart
        val schemeIdx = mainPart.indexOf("://")
        if (schemeIdx > 0) {
            val scheme = mainPart.substring(0, schemeIdx).trim().lowercase()
            type = when (scheme) {
                "socks5", "socks5h", "socks" -> ProxyType.SOCKS5
                "http", "https" -> ProxyType.HTTP
                else -> return null
            }
            remainder = mainPart.substring(schemeIdx + 3).trim().trimEnd('/')
        }

        if (remainder.isEmpty()) return null

        // Case A: user:pass@host:port (or user@host:port)
        val atIdx = remainder.lastIndexOf('@')
        if (atIdx >= 0) {
            val authPart = remainder.substring(0, atIdx)
            val hostPortPart = remainder.substring(atIdx + 1).substringBefore('/')
            val (host, port) = splitHostPort(hostPortPart) ?: return null
            val colonIdx = authPart.indexOf(':')
            val (user, pass) = if (colonIdx >= 0) {
                urlDecode(authPart.substring(0, colonIdx)) to urlDecode(authPart.substring(colonIdx + 1))
            } else {
                urlDecode(authPart) to ""
            }
            return ProxyProfile(
                id = idGenerator(),
                name = fragmentName.ifBlank { "$host:$port" },
                type = type,
                host = host,
                port = port,
                username = user,
                password = pass,
            )
        }

        // Case B: host:port or host:port:user:pass (or bracketed IPv6 [::1]:1080)
        if (remainder.startsWith("[")) {
            val (host, port) = splitHostPort(remainder.substringBefore('/')) ?: return null
            return ProxyProfile(
                id = idGenerator(),
                name = fragmentName.ifBlank { "$host:$port" },
                type = type,
                host = host,
                port = port,
            )
        }

        val colonParts = remainder.substringBefore('/').split(":")
        return when {
            colonParts.size == 2 -> {
                val host = colonParts[0].trim()
                val port = colonParts[1].trim().toIntOrNull() ?: return null
                if (host.isEmpty() || port !in 1..65535) return null
                ProxyProfile(
                    id = idGenerator(),
                    name = fragmentName.ifBlank { "$host:$port" },
                    type = type,
                    host = host,
                    port = port,
                )
            }

            colonParts.size >= 4 -> {
                val host = colonParts[0].trim()
                val port = colonParts[1].trim().toIntOrNull() ?: return null
                if (host.isEmpty() || port !in 1..65535) return null
                val user = colonParts[2].trim()
                val pass = colonParts.subList(3, colonParts.size).joinToString(":").trim()
                ProxyProfile(
                    id = idGenerator(),
                    name = fragmentName.ifBlank { "$host:$port" },
                    type = type,
                    host = host,
                    port = port,
                    username = user,
                    password = pass,
                )
            }

            else -> null
        }
    }

    private fun splitHostPort(raw: String): Pair<String, Int>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("[")) {
            val closeIdx = trimmed.indexOf(']')
            if (closeIdx <= 1) return null
            val host = trimmed.substring(1, closeIdx).trim()
            val after = trimmed.substring(closeIdx + 1)
            if (!after.startsWith(":")) return null
            val port = after.substring(1).trim().toIntOrNull() ?: return null
            if (host.isEmpty() || port !in 1..65535) return null
            return host to port
        }
        val colonIdx = trimmed.lastIndexOf(':')
        if (colonIdx <= 0) return null
        val host = trimmed.substring(0, colonIdx).trim()
        val port = trimmed.substring(colonIdx + 1).trim().toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        return host to port
    }

    private fun ProxyProfile.sanitized(idGenerator: () -> String): ProxyProfile? {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty() || port !in 1..65535) return null
        val cleanName = name.trim().ifEmpty { "$cleanHost:$port" }
        return copy(
            id = id.trim().ifEmpty { idGenerator() },
            name = cleanName,
            host = cleanHost,
            username = username.trim(),
            password = password,
        )
    }

    private fun ProxyProfile.dedupKey(): String =
        "${type.name}|${host.trim().lowercase()}|$port|${username.trim()}|$password"

    private fun deduplicateImported(list: List<ProxyProfile>): List<ProxyProfile> {
        val seen = mutableSetOf<String>()
        return list.filter { seen.add(it.dedupKey()) }
    }

    private fun urlEncode(value: String): String =
        runCatching { URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20") }
            .getOrDefault(value)

    private fun urlDecode(value: String): String =
        runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }
            .getOrDefault(value)
}
