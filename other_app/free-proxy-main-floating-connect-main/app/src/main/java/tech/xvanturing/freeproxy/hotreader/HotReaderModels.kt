package tech.xvanturing.freeproxy.hotreader

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class MailApiProvider(val wireName: String, val label: String) {
    AUTO("auto", "Auto"),
    SMAIL1S("smail1s", "Smail1s"),
    DONGVANFB("dongvanfb", "DongVanFB"),
}

@Serializable
enum class MailApiMode(val wireName: String, val label: String) {
    AUTO("auto", "Auto"),
    OAUTH2("oauth2", "OAuth2"),
    GRAPH("graph", "Graph"),
}

@Serializable
enum class MailFilterType(val apiValue: String, val displayName: String) {
    FACEBOOK("facebook", "Facebook"),
    ALL("all", "All"),
    INSTAGRAM("instagram", "Instagram"),
    TWITTER("twitter", "Twitter"),
    APPLE("apple", "Apple"),
    TIKTOK("tiktok", "TikTok"),
    AMAZON("amazon", "Amazon"),
    LAZADA("lazada", "Lazada"),
    KAKAOTALK("kakaotalk", "KakaoTalk"),
    GOOGLE("google", "Google"),
    SHOPEE("shopee", "Shopee"),
    TELEGRAM("telegram", "Telegram"),
    WECHAT("wechat", "WeChat"),
}

@Serializable
data class MailAccount(
    val id: String = UUID.randomUUID().toString(),
    val email: String,
    val password: String = "",
    val refreshToken: String = "",
    val clientId: String = "",
    val clientSecret: String = "",
    val apiProvider: MailApiProvider = MailApiProvider.AUTO,
    val apiMode: MailApiMode = MailApiMode.AUTO,
    val filterType: MailFilterType = MailFilterType.FACEBOOK,
    val lastCode: String = "",
    val lastContent: String = "",
    val lastDate: String = "",
    val lastError: String = "",
    val lastUpdatedAtMs: Long = 0L,
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    /** True when the account has only email + password (e.g. Roundcube on Smail1s). */
    val isPasswordOnly: Boolean
        get() = refreshToken.isBlank() && clientId.isBlank() && password.isNotBlank()
}

/**
 * Parses a single pasted account in Single Mail mode, tolerating accidental line wraps inside
 * long refresh tokens when only one email address is present.
 */
fun parseSingleMailAccount(
    rawText: String,
    apiMode: MailApiMode,
    filterType: MailFilterType,
    apiProvider: MailApiProvider = MailApiProvider.AUTO,
    nowMs: Long = System.currentTimeMillis(),
): MailAccount? {
    val cleaned = sanitizeInvisibleChars(rawText).trim()
    if (cleaned.isEmpty()) return null
    return parseMailAccountLine(cleaned, apiMode, filterType, apiProvider, nowMs)
        ?: parseMailAccountLine(
            cleaned.replace(Regex("[\\r\\n]+"), ""),
            apiMode,
            filterType,
            apiProvider,
            nowMs,
        )
}

/**
 * Parses a single pasted line into a [MailAccount].
 *
 * Supported formats:
 * - `email|password|refresh_token|client_id`
 * - `email|password|client_id|refresh_token`
 * - `email|refresh_token|client_id|client_secret` (Smail1s OAuth/Graph format)
 * - `email|refresh_token|client_id`
 * - `email|client_id|refresh_token`
 * - `email|password` (Smail1s Roundcube format)
 * - 5+ column lines containing an email, Microsoft refresh token, and client ID
 * - Tab-separated (`\t`) and colon-separated (`:`) equivalents
 */
fun parseMailAccountLine(
    rawLine: String,
    apiMode: MailApiMode,
    filterType: MailFilterType,
    apiProvider: MailApiProvider = MailApiProvider.AUTO,
    nowMs: Long = System.currentTimeMillis(),
): MailAccount? {
    val trimmed = sanitizeInvisibleChars(rawLine).trim()
    if (trimmed.isEmpty()) return null

    val delimiter = when {
        trimmed.contains('|') -> '|'
        trimmed.contains('\t') -> '\t'
        trimmed.contains(':') -> ':'
        else -> return null
    }

    val parts = trimmed.split(delimiter)
        .map { sanitizeToken(it) }
        .filterIndexed { index, part -> index < 4 || part.isNotEmpty() }

    if (parts.size < 2) return null

    val emailIndex = parts.indexOfFirst { isEmail(it) }
    if (emailIndex < 0) return null
    val email = parts[emailIndex].replace(Regex("\\s+"), "")

    val remaining = parts.filterIndexed { index, _ -> index != emailIndex }
    if (remaining.isEmpty()) return null

    // 2-column Roundcube format: email|password
    if (remaining.size == 1) {
        val pass = remaining[0]
        if (pass.isBlank()) return null
        return MailAccount(
            id = UUID.randomUUID().toString(),
            email = email,
            password = pass,
            apiProvider = apiProvider,
            apiMode = apiMode,
            filterType = filterType,
            createdAtMs = nowMs,
        )
    }

    // Smartly locate refresh_token and client_id across 3, 4, or 5+ columns.
    val detectedRefreshIndex = remaining.indexOfFirst { looksLikeRefreshToken(it) }
        .takeIf { it >= 0 }
        ?: remaining.indices
            .filter { remaining[it].length >= 40 && !looksLikeClientId(remaining[it]) }
            .maxByOrNull { remaining[it].length }

    val detectedClientIndex = remaining.indices
        .firstOrNull { idx -> idx != detectedRefreshIndex && looksLikeClientId(remaining[idx]) }

    var password = ""
    var tokenPart = ""
    var clientPart = ""
    var clientSecret = ""

    if (detectedRefreshIndex != null && detectedClientIndex != null) {
        tokenPart = remaining[detectedRefreshIndex]
        clientPart = remaining[detectedClientIndex]
        val otherIndices = remaining.indices.filter {
            it != detectedRefreshIndex && it != detectedClientIndex && remaining[it].isNotBlank()
        }
        // Parts before refresh_token/client_id are password; a trailing part after client_id is client_secret.
        val beforeIdx = otherIndices.firstOrNull { it < minOf(detectedRefreshIndex, detectedClientIndex) }
        val afterIdx = otherIndices.firstOrNull { it > maxOf(detectedRefreshIndex, detectedClientIndex) }
        if (beforeIdx != null) {
            password = remaining[beforeIdx]
        }
        if (afterIdx != null) {
            clientSecret = remaining[afterIdx]
        }
    } else if (detectedRefreshIndex != null) {
        tokenPart = remaining[detectedRefreshIndex]
        val neighborClientIdx = when {
            detectedRefreshIndex + 1 < remaining.size && remaining[detectedRefreshIndex + 1].isNotBlank() ->
                detectedRefreshIndex + 1
            detectedRefreshIndex - 1 >= 0 && remaining[detectedRefreshIndex - 1].isNotBlank() ->
                detectedRefreshIndex - 1
            else -> remaining.indices.firstOrNull { it != detectedRefreshIndex && remaining[it].isNotBlank() }
        }
        clientPart = neighborClientIdx?.let { remaining[it] }.orEmpty()
        password = remaining.indices
            .firstOrNull { it != detectedRefreshIndex && it != neighborClientIdx }
            ?.let { remaining[it] }
            .orEmpty()
    } else if (parts.size >= 4 && emailIndex == 0) {
        password = parts[1]
        tokenPart = parts[2]
        clientPart = parts[3]
    } else if (emailIndex == 0) {
        password = ""
        tokenPart = parts[1]
        clientPart = parts[2]
    } else {
        tokenPart = remaining[0]
        clientPart = remaining[1]
    }

    tokenPart = tokenPart.replace(Regex("\\s+"), "")
    clientPart = clientPart.replace(Regex("\\s+"), "")
    clientSecret = clientSecret.replace(Regex("\\s+"), "")

    if (tokenPart.isBlank() || clientPart.isBlank()) return null

    // Final swap safeguard if user pasted client_id before refresh_token.
    if (
        (looksLikeClientId(tokenPart) && !looksLikeClientId(clientPart)) ||
        (looksLikeRefreshToken(clientPart) && !looksLikeRefreshToken(tokenPart))
    ) {
        val swap = tokenPart
        tokenPart = clientPart
        clientPart = swap
    }

    return MailAccount(
        id = UUID.randomUUID().toString(),
        email = email,
        password = password,
        refreshToken = tokenPart,
        clientId = clientPart,
        clientSecret = clientSecret,
        apiProvider = apiProvider,
        apiMode = apiMode,
        filterType = filterType,
        createdAtMs = nowMs,
    )
}

fun parseBulkMailAccounts(
    rawText: String,
    apiMode: MailApiMode,
    filterType: MailFilterType,
    apiProvider: MailApiProvider = MailApiProvider.AUTO,
): List<MailAccount> {
    val baseNow = System.currentTimeMillis()
    return rawText
        .lineSequence()
        .mapIndexedNotNull { index, line ->
            parseMailAccountLine(
                rawLine = line,
                apiMode = apiMode,
                filterType = filterType,
                apiProvider = apiProvider,
                nowMs = baseNow + index,
            )
        }
        .toList()
}

private val CLIENT_ID_REGEX = Regex(
    "^[a-zA-Z0-9]{6,12}-[a-zA-Z0-9]{4}-[a-zA-Z0-9]{4}-[a-zA-Z0-9]{4}-[a-zA-Z0-9]{8,14}$",
)

private fun isEmail(value: String): Boolean {
    val clean = value.replace(Regex("\\s+"), "")
    val at = clean.indexOf('@')
    return at > 0 && at < clean.lastIndex && clean.length >= 5 && clean.indexOf('.', at) > at + 1
}

private fun looksLikeClientId(value: String): Boolean = CLIENT_ID_REGEX.matches(value.trim())

private fun looksLikeRefreshToken(value: String): Boolean {
    val clean = value.replace(Regex("\\s+"), "")
    return clean.length >= 40 && (
        clean.startsWith("M.", ignoreCase = false) ||
            clean.startsWith("0.A", ignoreCase = false) ||
            clean.startsWith("1.A", ignoreCase = false)
        )
}

private fun sanitizeInvisibleChars(text: String): String =
    text.replace("\uFEFF", "")
        .replace("\u200B", "")
        .replace("\u200C", "")
        .replace("\u200D", "")

private fun sanitizeToken(token: String): String =
    sanitizeInvisibleChars(token)
        .trim()
        .trim('"', '\'')

/** Picks the latest mail entry to display in the floating bar. */
fun List<MailAccount>.latestForFloatingBar(): MailAccount? {
    if (isEmpty()) return null
    return filter { it.lastCode.isNotBlank() }
        .maxByOrNull { it.lastUpdatedAtMs }
        ?: maxByOrNull { it.createdAtMs }
}
