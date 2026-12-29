package tech.xvanturing.freeproxy.hotreader

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream

data class MailFetchResult(
    val status: Boolean,
    val code: String = "",
    val content: String = "",
    val date: String = "",
    val errorMessage: String = "",
    val endpointUsed: String = "",
)

/**
 * REST client for reading OTP codes from:
 * 1. Smail1s API:   POST https://smail1s.com/get_messages (mode: graph / oauth / roundcube)
 * 2. DongVanFB API: POST https://tools.dongvanfb.net/api/graph_code, /api/get_code_oauth2, /api/get_messages_oauth2
 * 3. Direct Microsoft Graph API (plain-text `Prefer: outlook.body-content-type="text"` + raw MIME
 *    "View message source" via `GET /v1.0/me/messages/{id}/$value`) so Arabic emails are converted
 *    to clean plain text and their OTP codes are always extracted accurately.
 */
object HotReaderApiClient {

    private const val TAG = "HotReaderApiClient"
    private const val ENDPOINT_SMAIL1S = "https://smail1s.com/get_messages"
    private const val ENDPOINT_DONGVAN_GRAPH = "https://tools.dongvanfb.net/api/graph_code"
    private const val ENDPOINT_DONGVAN_OAUTH2 = "https://tools.dongvanfb.net/api/get_code_oauth2"
    private const val ENDPOINT_DONGVAN_MESSAGES = "https://tools.dongvanfb.net/api/get_messages_oauth2"
    private const val ENDPOINT_MS_TOKEN = "https://login.microsoftonline.com/consumers/oauth2/v2.0/token"
    private const val ENDPOINT_MS_GRAPH_MESSAGES =
        "https://graph.microsoft.com/v1.0/me/messages?\$top=15&\$orderby=receivedDateTime%20desc&\$select=id,subject,from,receivedDateTime,bodyPreview,body"
    private const val ENDPOINT_MS_GRAPH_MESSAGE_BASE = "https://graph.microsoft.com/v1.0/me/messages/"

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 3

    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val INVALID_CODE_TOKENS = setOf(
        "false",
        "true",
        "null",
        "none",
        "undefined",
        "n/a",
        "no code",
        "not found",
        "error",
    )

    private val NON_OTP_COMMON_NUMBERS = setOf(
        "94025", // Meta / Facebook Menlo Park, CA footer ZIP code
        "94028",
        "1601",  // 1601 Willow Road footer street number
    )

    private val URL_REGEX = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

    // Prefixed OTP formats like FB-12345, G-123456, IG-123456
    private val PREFIXED_OTP_REGEX = Regex("""\b(?:FB|G|IG|WA|TG)[-\s]?(\d{4,8})\b""", RegexOption.IGNORE_CASE)
    private val HYPHENATED_OTP_REGEX = Regex("""(?<![\d\-])(\d{3}-\d{3})(?![\d\-])""")

    // Normalized Arabic (Alef variants normalized to ا, diacritics stripped) & English OTP keywords.
    // Allows up to 2 newlines between keyword and code so multi-line Arabic plain-text emails match!
    private const val OTP_KEYWORDS_PATTERN =
        "(?:الرمز|رمزك|رمز|الكود|كودك|كود|التاكيد|للتاكيد|لتاكيد|تاكيد|التحقق|للتحقق|تحقق|" +
            "استرداد|استعادة|استعاده|الامان|امان|الدخول|ادخل|المؤقت|مؤقت|تفعيل|الرقم السري|" +
            "اعادة تعيين|كلمة السر|كلمة المرور|" +
            "code|otp|verification|confirmation|security|passcode|pin|verify|confirm|login|mã)"
    private val KEYWORD_BEFORE_CODE_REGEX = Regex(
        """$OTP_KEYWORDS_PATTERN[^\d]{0,80}?(?<![\d/:\-])(\d{4,8}|\d{3}\s\d{3})(?![\d/:\-])(?!\.\d)""",
        RegexOption.IGNORE_CASE,
    )
    private val CODE_BEFORE_KEYWORD_REGEX = Regex(
        """(?<![\d/:\-])(?<!\d\.)(\d{4,8}|\d{3}\s\d{3})(?![\d/:\-])(?!\.\d)[^\d]{0,80}?$OTP_KEYWORDS_PATTERN""",
        RegexOption.IGNORE_CASE,
    )

    // Standalone 4-8 digit numeric code not part of a date, time, hyphenated id, or decimal number
    private val PLAIN_OTP_REGEX = Regex("""(?<![\d/:\-])(?<!\d\.)(\d{4,8})(?![\d/:\-])(?!\.\d)""")
    private val YEAR_ONLY_REGEX = Regex("""^(19\d{2}|20\d{2})$""")

    suspend fun fetchCode(account: MailAccount): MailFetchResult = withContext(Dispatchers.IO) {
        // Password-only (Roundcube) accounts are handled exclusively by Smail1s
        if (account.isPasswordOnly) {
            return@withContext fetchFromSmail1s(account)
        }

        val initial = when (account.apiProvider) {
            MailApiProvider.SMAIL1S -> fetchFromSmail1s(account)
            MailApiProvider.DONGVANFB -> fetchFromDongVan(account)
            MailApiProvider.AUTO -> {
                // Smail1s returns full raw messages[] (great for Arabic & multilingual mails);
                // fall back to DongVanFB if Smail1s has no code or fails.
                val primary = fetchFromSmail1s(account)
                if (primary.status && primary.code.isNotBlank()) {
                    primary
                } else {
                    val fallback = fetchFromDongVan(account)
                    mergeResults(primary, fallback, primaryLabel = "Smail1s", fallbackLabel = "DongVanFB")
                }
            }
        }

        if (initial.status && initial.code.isNotBlank()) {
            return@withContext initial
        }

        // Arabic / raw-source safeguard: if third-party parsers didn't yield a code, read directly
        // via Microsoft Graph in plain text + "View message source" (/$value) using the OAuth token.
        if (account.refreshToken.isNotBlank() && account.clientId.isNotBlank()) {
            val graphDirect = fetchFromMicrosoftGraphDirect(account)
            if (graphDirect.status && graphDirect.code.isNotBlank()) {
                return@withContext graphDirect
            }
            if (initial.content.isBlank() && graphDirect.content.isNotBlank()) {
                return@withContext graphDirect
            }
        }

        initial
    }

    // -------------------------------------------------------------------------
    // Smail1s API: POST https://smail1s.com/get_messages
    // -------------------------------------------------------------------------

    private fun fetchFromSmail1s(account: MailAccount): MailFetchResult {
        if (account.isPasswordOnly) {
            return postSmail1sRequest(account, mode = "roundcube")
        }
        return when (account.apiMode) {
            MailApiMode.GRAPH -> postSmail1sRequest(account, mode = "graph")
            MailApiMode.OAUTH2 -> postSmail1sRequest(account, mode = "oauth")
            MailApiMode.AUTO -> {
                val primary = postSmail1sRequest(account, mode = "graph")
                if (primary.status && primary.code.isNotBlank()) {
                    primary
                } else {
                    val fallback = postSmail1sRequest(account, mode = "oauth")
                    mergeResults(primary, fallback, primaryLabel = "Graph", fallbackLabel = "OAuth")
                }
            }
        }
    }

    internal fun buildSmail1sPayload(account: MailAccount, mode: String): String {
        val dataLine = if (mode == "roundcube" || account.isPasswordOnly) {
            "${account.email.trim()}|${account.password.trim()}"
        } else {
            buildString {
                append(account.email.trim())
                append('|')
                append(account.refreshToken.trim())
                append('|')
                append(account.clientId.trim())
                if (account.clientSecret.isNotBlank()) {
                    append('|')
                    append(account.clientSecret.trim())
                }
            }
        }
        return buildJsonObject {
            put("mode", mode)
            put("data", dataLine)
        }.toString()
    }

    private fun postSmail1sRequest(account: MailAccount, mode: String): MailFetchResult {
        val payload = buildSmail1sPayload(account, mode)
        val raw = executeJsonPost(
            endpoint = ENDPOINT_SMAIL1S,
            payload = payload,
            origin = "https://smail1s.com",
            emailForLog = account.email,
        )
        if (raw.error != null) {
            return MailFetchResult(
                status = false,
                errorMessage = raw.error,
                endpointUsed = "$ENDPOINT_SMAIL1S ($mode)",
            )
        }
        return parseSmail1sResponse(
            body = raw.body,
            httpCode = raw.httpCode,
            filterType = account.filterType,
            targetEmail = account.email,
            endpoint = "$ENDPOINT_SMAIL1S ($mode)",
        )
    }

    internal fun parseSmail1sResponse(
        body: String,
        httpCode: Int,
        filterType: MailFilterType,
        targetEmail: String = "",
        endpoint: String = ENDPOINT_SMAIL1S,
    ): MailFetchResult {
        val trimmedBody = body.trim()
        return try {
            val root = jsonParser.parseToJsonElement(trimmedBody).jsonObject
            val dataArray = root["data"] as? JsonArray
            if (dataArray == null || dataArray.isEmpty()) {
                val rootErr = root.optSafeString("error")
                    .ifBlank { root.optSafeString("message") }
                    .ifBlank { if (httpCode !in 200..299) "HTTP $httpCode" else "Empty data" }
                return MailFetchResult(
                    status = false,
                    errorMessage = rootErr,
                    endpointUsed = endpoint,
                )
            }

            val entry = dataArray
                .mapNotNull { it as? JsonObject }
                .firstOrNull { item ->
                    targetEmail.isNotBlank() &&
                        item.optSafeString("email").equals(targetEmail.trim(), ignoreCase = true)
                }
                ?: (dataArray.firstOrNull() as? JsonObject)
                ?: return MailFetchResult(
                    status = false,
                    errorMessage = "Invalid data item",
                    endpointUsed = endpoint,
                )

            val entryError = entry.optSafeString("error")
            val messagesArray = entry["messages"] as? JsonArray
            val messages = messagesArray?.mapNotNull { it as? JsonObject }.orEmpty()

            if (messages.isEmpty()) {
                return MailFetchResult(
                    status = entryError.isBlank() && httpCode in 200..299,
                    errorMessage = entryError.ifBlank {
                        if (httpCode !in 200..299) "HTTP $httpCode" else ""
                    },
                    endpointUsed = endpoint,
                )
            }

            // Sort newest-first when dates follow YYYY-MM-DD HH:mm:ss; otherwise preserve API order.
            val orderedMessages = messages.withIndex()
                .sortedWith(
                    compareByDescending<IndexedValue<JsonObject>> {
                        it.value.optSafeString("date")
                    }.thenBy { it.index },
                )
                .map { it.value }

            val matchingMessages = orderedMessages.filter { msg ->
                matchesFilter(msg, filterType)
            }

            val candidatesToScan = if (matchingMessages.isNotEmpty()) {
                matchingMessages
            } else if (filterType == MailFilterType.ALL) {
                orderedMessages
            } else {
                emptyList()
            }

            // First pass: find the newest matching message that yields a valid OTP code.
            for (msg in candidatesToScan) {
                val parsedMsg = extractMessageFields(msg)
                if (parsedMsg.code.isNotBlank()) {
                    return MailFetchResult(
                        status = true,
                        code = parsedMsg.code,
                        content = parsedMsg.displayContent,
                        date = parsedMsg.date,
                        errorMessage = "",
                        endpointUsed = endpoint,
                    )
                }
            }

            // Second pass: no OTP extracted yet, show the latest matching email snippet if available.
            val fallbackMsg = candidatesToScan.firstOrNull()?.let { extractMessageFields(it) }
            if (fallbackMsg != null) {
                return MailFetchResult(
                    status = true,
                    code = "",
                    content = fallbackMsg.displayContent,
                    date = fallbackMsg.date,
                    errorMessage = entryError,
                    endpointUsed = endpoint,
                )
            }

            MailFetchResult(
                status = entryError.isBlank() && httpCode in 200..299,
                code = "",
                content = "",
                date = "",
                errorMessage = entryError,
                endpointUsed = endpoint,
            )
        } catch (_: Exception) {
            MailFetchResult(
                status = false,
                errorMessage = buildInvalidResponseMessage(trimmedBody, httpCode),
                endpointUsed = endpoint,
            )
        }
    }

    internal data class ParsedSmailMessage(
        val code: String,
        val displayContent: String,
        val date: String,
    )

    private fun extractMessageFields(msg: JsonObject): ParsedSmailMessage {
        val rawFrom = extractSenderAddress(msg)
        val rawSubject = msg.optSafeString("subject")
        val rawSource = sequenceOf(
            msg.optSafeString("raw"),
            msg.optSafeString("source"),
            msg.optSafeString("eml"),
            msg.optSafeString("mime"),
        ).firstOrNull { it.isNotBlank() }.orEmpty()

        val plainField = sequenceOf(
            msg.optSafeString("text"),
            msg.optSafeString("plain"),
            msg.optSafeString("textBody"),
            msg.optSafeString("plainBody"),
            msg.optSafeString("text_body"),
            msg.optSafeString("bodyPreview"),
        ).firstOrNull { it.isNotBlank() }.orEmpty()

        val rawBody = sequenceOf(
            msg.optSafeString("message"),
            msg.optSafeString("content"),
            extractBodyObjectContent(msg["body"]),
            msg.optSafeString("html"),
            msg.optSafeString("htmlBody"),
            plainField,
        ).firstOrNull { it.isNotBlank() }.orEmpty()

        val mimeConverted = when {
            rawSource.isNotBlank() -> MimeMessageSourceConverter.extractPlainTextFromMimeSource(rawSource)
            MimeMessageSourceConverter.looksLikeRawMimeSource(rawBody) ->
                MimeMessageSourceConverter.extractPlainTextFromMimeSource(rawBody)
            else -> null
        }

        val from = sanitizeForDisplay(rawFrom.ifBlank { mimeConverted?.from.orEmpty() })
        val subject = sanitizeForDisplay(rawSubject.ifBlank { mimeConverted?.subject.orEmpty() })

        // Prefer plain-text MIME part ("View message source" -> text/plain) before HTML body
        val primaryPlainText = sequenceOf(
            mimeConverted?.plainText.orEmpty(),
            plainField,
        ).firstOrNull { it.isNotBlank() }.orEmpty()

        val htmlSourceText = mimeConverted?.htmlText?.takeIf { it.isNotBlank() } ?: rawBody
        val cleanPlain = sanitizeForDisplay(primaryPlainText)
        val cleanBody = sanitizeForDisplay(htmlSourceText).ifBlank { cleanPlain }
        val date = msg.optSafeString("date")
            .ifBlank { msg.optSafeString("receivedDateTime") }
            .ifBlank { msg.optSafeString("time") }

        val serverCode = normalizeDigits(msg.optSafeString("code"))
            .takeIf { isValidCodeToken(it) }
            .orEmpty()

        // Prefer valid server code; if absent (common on Arabic mails!), extract from plain-text
        // MIME source / subject / converted text first, then HTML / confirmation URL fallback.
        val resolvedCode = when {
            serverCode.isNotBlank() -> serverCode
            else -> extractOtpFromContent(subject)
                .ifBlank { extractOtpFromContent(primaryPlainText) }
                .ifBlank { extractOtpFromContent(htmlSourceText) }
                .ifBlank { extractOtpFromContent("$subject\n$cleanPlain\n$cleanBody") }
                .ifBlank { MimeMessageSourceConverter.extractUrlOtpCode(rawSource.ifBlank { htmlSourceText }) }
        }

        val snippetSource = cleanPlain.ifBlank { cleanBody }
        val displayContent = when {
            subject.isNotBlank() && snippetSource.isNotBlank() &&
                !snippetSource.startsWith(subject, ignoreCase = true) ->
                "$subject · ${snippetSource.take(140)}"
            subject.isNotBlank() -> subject
            snippetSource.isNotBlank() -> snippetSource.take(180)
            from.isNotBlank() -> from
            else -> ""
        }

        return ParsedSmailMessage(
            code = resolvedCode,
            displayContent = displayContent,
            date = date,
        )
    }

    private fun extractSenderAddress(msg: JsonObject): String {
        val direct = msg.optSafeString("from")
        if (direct.isNotBlank()) return direct
        val fromObj = msg["from"] as? JsonObject ?: return ""
        val emailAddr = fromObj["emailAddress"] as? JsonObject ?: fromObj
        val name = emailAddr.optSafeString("name")
        val addr = emailAddr.optSafeString("address")
        return listOf(name, addr).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun extractBodyObjectContent(element: JsonElement?): String = when (element) {
        is JsonPrimitive -> element.contentOrNull?.trim().orEmpty()
        is JsonObject -> element.optSafeString("content")
        else -> ""
    }

    private fun matchesFilter(msg: JsonObject, filterType: MailFilterType): Boolean {
        if (filterType == MailFilterType.ALL) return true
        val from = sanitizeForDisplay(extractSenderAddress(msg)).lowercase()
        val subject = sanitizeForDisplay(msg.optSafeString("subject")).lowercase()
        val bodySample = sanitizeForDisplay(
            msg.optSafeString("text")
                .ifBlank { msg.optSafeString("bodyPreview") }
                .ifBlank { msg.optSafeString("message") }
                .ifBlank { msg.optSafeString("content") }
                .ifBlank { extractBodyObjectContent(msg["body"]) },
        ).take(500).lowercase()
        val haystack = MimeMessageSourceConverter.normalizeArabicForMatching("$from\n$subject\n$bodySample")
        return filterKeywords(filterType).any { keyword ->
            haystack.contains(MimeMessageSourceConverter.normalizeArabicForMatching(keyword))
        }
    }

    private fun filterKeywords(filterType: MailFilterType): List<String> = when (filterType) {
        MailFilterType.ALL -> emptyList()
        MailFilterType.FACEBOOK -> listOf(
            "facebook", "facebookmail", "meta.com", "fb-", "meta",
            "فيسبوك", "فيس بوك", "الفيسبوك", "ميتا",
        )
        MailFilterType.INSTAGRAM -> listOf(
            "instagram", "mail.instagram",
            "إنستغرام", "انستغرام", "انستقرام", "إنستقرام",
        )
        MailFilterType.TWITTER -> listOf("twitter", "x.com", "تويتر", "منصة إكس", "منصة x")
        MailFilterType.APPLE -> listOf("apple", "icloud", "أبل", "آبل", "ابل")
        MailFilterType.TIKTOK -> listOf("tiktok", "تيك توك", "تيكتوك")
        MailFilterType.AMAZON -> listOf("amazon", "أمازون", "امازون")
        MailFilterType.LAZADA -> listOf("lazada", "لازادا")
        MailFilterType.KAKAOTALK -> listOf("kakao", "كاكاو")
        MailFilterType.GOOGLE -> listOf("google", "gmail", "g-", "جوجل", "غوغل", "قوقل")
        MailFilterType.SHOPEE -> listOf("shopee", "شوبي")
        MailFilterType.TELEGRAM -> listOf("telegram", "تيليجرام", "تليجرام", "تلغرام", "تيليغرام")
        MailFilterType.WECHAT -> listOf("wechat", "weixin", "وي شات", "ويشات")
    }

    // -------------------------------------------------------------------------
    // DongVanFB API: POST /api/graph_code, /api/get_code_oauth2, /api/get_messages_oauth2
    // -------------------------------------------------------------------------

    private fun fetchFromDongVan(account: MailAccount): MailFetchResult {
        val codeResult = when (account.apiMode) {
            MailApiMode.GRAPH -> postDongVanRequest(ENDPOINT_DONGVAN_GRAPH, account)
            MailApiMode.OAUTH2 -> postDongVanRequest(ENDPOINT_DONGVAN_OAUTH2, account)
            MailApiMode.AUTO -> {
                val primary = postDongVanRequest(ENDPOINT_DONGVAN_GRAPH, account)
                if (primary.status && primary.code.isNotBlank()) {
                    primary
                } else {
                    val fallback = postDongVanRequest(ENDPOINT_DONGVAN_OAUTH2, account)
                    mergeResults(primary, fallback, primaryLabel = "Graph", fallbackLabel = "OAuth2")
                }
            }
        }
        if (codeResult.status && codeResult.code.isNotBlank()) {
            return codeResult
        }
        // Fallback to raw messages list from DongVanFB so Arabic emails can be converted to plain text
        val messagesResult = postDongVanMessagesRequest(account)
        return mergeResults(codeResult, messagesResult, primaryLabel = "DongVanCode", fallbackLabel = "DongVanMessages")
    }

    private fun postDongVanMessagesRequest(account: MailAccount): MailFetchResult {
        val payload = buildJsonObject {
            put("email", account.email.trim())
            put("refresh_token", account.refreshToken.trim())
            put("client_id", account.clientId.trim())
        }.toString()
        val raw = executeJsonPost(
            endpoint = ENDPOINT_DONGVAN_MESSAGES,
            payload = payload,
            origin = "https://tools.dongvanfb.net",
            emailForLog = account.email,
        )
        if (raw.error != null) {
            return MailFetchResult(
                status = false,
                errorMessage = raw.error,
                endpointUsed = ENDPOINT_DONGVAN_MESSAGES,
            )
        }
        return parseDongVanMessagesResponse(
            body = raw.body,
            httpCode = raw.httpCode,
            filterType = account.filterType,
            endpoint = ENDPOINT_DONGVAN_MESSAGES,
        )
    }

    internal fun parseDongVanMessagesResponse(
        body: String,
        httpCode: Int,
        filterType: MailFilterType,
        endpoint: String = ENDPOINT_DONGVAN_MESSAGES,
    ): MailFetchResult {
        val trimmedBody = body.trim()
        return try {
            val root = jsonParser.parseToJsonElement(trimmedBody).jsonObject
            val messages = ((root["messages"] as? JsonArray)
                ?: (root["mails"] as? JsonArray)
                ?: ((root["data"] as? JsonObject)?.get("messages") as? JsonArray)
                ?: (root["data"] as? JsonArray))
                ?.mapNotNull { it as? JsonObject }
                .orEmpty()

            if (messages.isEmpty()) {
                val err = root.optSafeString("error").ifBlank { root.optSafeString("message") }
                return MailFetchResult(
                    status = root.optStatus("status") && err.isBlank(),
                    errorMessage = err,
                    endpointUsed = endpoint,
                )
            }

            val matching = messages.filter { matchesFilter(it, filterType) }
            val candidates = if (matching.isNotEmpty()) {
                matching
            } else if (filterType == MailFilterType.ALL) {
                messages
            } else {
                emptyList()
            }

            for (msg in candidates) {
                val parsed = extractMessageFields(msg)
                if (parsed.code.isNotBlank()) {
                    return MailFetchResult(
                        status = true,
                        code = parsed.code,
                        content = parsed.displayContent,
                        date = parsed.date,
                        endpointUsed = endpoint,
                    )
                }
            }

            val latest = candidates.firstOrNull()?.let { extractMessageFields(it) }
            MailFetchResult(
                status = true,
                code = "",
                content = latest?.displayContent.orEmpty(),
                date = latest?.date.orEmpty(),
                endpointUsed = endpoint,
            )
        } catch (_: Exception) {
            MailFetchResult(
                status = false,
                errorMessage = buildInvalidResponseMessage(trimmedBody, httpCode),
                endpointUsed = endpoint,
            )
        }
    }

    // -------------------------------------------------------------------------
    // Direct Microsoft Graph Plain-Text & "View message source" (/$value)
    // -------------------------------------------------------------------------

    private fun fetchFromMicrosoftGraphDirect(account: MailAccount): MailFetchResult {
        val accessToken = requestMicrosoftAccessToken(account)
            ?: return MailFetchResult(
                status = false,
                errorMessage = "Graph OAuth token unavailable",
                endpointUsed = ENDPOINT_MS_GRAPH_MESSAGES,
            )

        val listResponse = executeAuthorizedGet(
            url = ENDPOINT_MS_GRAPH_MESSAGES,
            accessToken = accessToken,
            extraHeaders = mapOf("Prefer" to "outlook.body-content-type=\"text\""),
            emailForLog = account.email,
        )
        if (listResponse.error != null || listResponse.httpCode !in 200..299) {
            return MailFetchResult(
                status = false,
                errorMessage = listResponse.error ?: "Graph HTTP ${listResponse.httpCode}",
                endpointUsed = ENDPOINT_MS_GRAPH_MESSAGES,
            )
        }

        return parseMicrosoftGraphMessagesResponse(
            body = listResponse.body,
            httpCode = listResponse.httpCode,
            filterType = account.filterType,
            fetchRawMimeSource = { messageId ->
                fetchGraphMessageMimeSource(
                    messageId = messageId,
                    accessToken = accessToken,
                    emailForLog = account.email,
                )
            },
        )
    }

    internal fun parseMicrosoftGraphMessagesResponse(
        body: String,
        httpCode: Int,
        filterType: MailFilterType,
        fetchRawMimeSource: (messageId: String) -> String? = { null },
        endpoint: String = ENDPOINT_MS_GRAPH_MESSAGES,
    ): MailFetchResult {
        val trimmedBody = body.trim()
        return try {
            val root = jsonParser.parseToJsonElement(trimmedBody).jsonObject
            val messages = (root["value"] as? JsonArray)
                ?.mapNotNull { it as? JsonObject }
                .orEmpty()
            if (messages.isEmpty()) {
                return MailFetchResult(
                    status = httpCode in 200..299,
                    endpointUsed = endpoint,
                )
            }

            val matching = messages.filter { matchesFilter(it, filterType) }
            val candidates = if (matching.isNotEmpty()) {
                matching
            } else if (filterType == MailFilterType.ALL) {
                messages
            } else {
                emptyList()
            }

            var bestFallback: ParsedSmailMessage? = null
            var mimeFetchesRemaining = 3

            for (msg in candidates) {
                val parsed = extractMessageFields(msg)
                val combinedSample = "${msg.optSafeString("subject")}\n${extractBodyObjectContent(msg["body"])}\n${msg.optSafeString("bodyPreview")}"
                val isArabic = MimeMessageSourceConverter.isArabicText(combinedSample)
                val messageId = msg.optSafeString("id")

                // For Arabic emails (or when normal text extraction didn't find a code), fetch the
                // raw RFC-822 "View message source" (/$value) and extract the plain-text MIME part!
                if ((isArabic || parsed.code.isBlank()) && messageId.isNotBlank() && mimeFetchesRemaining > 0) {
                    mimeFetchesRemaining--
                    val rawSource = fetchRawMimeSource(messageId)
                    if (!rawSource.isNullOrBlank()) {
                        val fromMime = extractOtpAndSnippetFromMimeSource(
                            rawMimeSource = rawSource,
                            fallbackSubject = sanitizeForDisplay(msg.optSafeString("subject")),
                            fallbackDate = parsed.date,
                        )
                        if (fromMime.code.isNotBlank()) {
                            return MailFetchResult(
                                status = true,
                                code = fromMime.code,
                                content = fromMime.displayContent.ifBlank { parsed.displayContent },
                                date = fromMime.date.ifBlank { parsed.date },
                                endpointUsed = "$endpoint (\$value)",
                            )
                        }
                        if (bestFallback == null && fromMime.displayContent.isNotBlank()) {
                            bestFallback = fromMime
                        }
                    }
                }

                if (parsed.code.isNotBlank()) {
                    return MailFetchResult(
                        status = true,
                        code = parsed.code,
                        content = parsed.displayContent,
                        date = parsed.date,
                        endpointUsed = endpoint,
                    )
                }
                if (bestFallback == null && parsed.displayContent.isNotBlank()) {
                    bestFallback = parsed
                }
            }

            MailFetchResult(
                status = true,
                code = "",
                content = bestFallback?.displayContent.orEmpty(),
                date = bestFallback?.date.orEmpty(),
                endpointUsed = endpoint,
            )
        } catch (_: Exception) {
            MailFetchResult(
                status = false,
                errorMessage = buildInvalidResponseMessage(trimmedBody, httpCode),
                endpointUsed = endpoint,
            )
        }
    }

    internal fun extractOtpAndSnippetFromMimeSource(
        rawMimeSource: String,
        fallbackSubject: String = "",
        fallbackDate: String = "",
    ): ParsedSmailMessage {
        val converted = MimeMessageSourceConverter.extractPlainTextFromMimeSource(rawMimeSource)
        val subject = sanitizeForDisplay(converted.subject.ifBlank { fallbackSubject })
        val plainBody = converted.plainText
        val htmlBody = converted.htmlText

        // Strictly check decoded Subject and text/plain MIME part first ("View message source" plain text!)
        val code = extractOtpFromContent(plainBody)
            .ifBlank { extractOtpFromContent(subject) }
            .ifBlank { extractOtpFromContent("$subject\n$plainBody") }
            .ifBlank { extractOtpFromContent(htmlBody) }
            .ifBlank { MimeMessageSourceConverter.extractUrlOtpCode(rawMimeSource) }

        val cleanPlain = sanitizeForDisplay(plainBody).ifBlank { sanitizeForDisplay(htmlBody) }
        val snippet = when {
            subject.isNotBlank() && cleanPlain.isNotBlank() &&
                !cleanPlain.startsWith(subject, ignoreCase = true) ->
                "$subject · ${cleanPlain.take(140)}"
            cleanPlain.isNotBlank() -> cleanPlain.take(180)
            else -> subject
        }

        return ParsedSmailMessage(
            code = code,
            displayContent = snippet,
            date = fallbackDate,
        )
    }

    private fun requestMicrosoftAccessToken(account: MailAccount): String? {
        val scopesToTry = listOf(
            null,
            "https://graph.microsoft.com/Mail.Read offline_access",
            "https://graph.microsoft.com/.default",
        )
        for (scope in scopesToTry) {
            val formParts = mutableListOf(
                "client_id=" + urlEncode(account.clientId.trim()),
                "refresh_token=" + urlEncode(account.refreshToken.trim()),
                "grant_type=refresh_token",
            )
            if (account.clientSecret.isNotBlank()) {
                formParts += "client_secret=" + urlEncode(account.clientSecret.trim())
            }
            if (!scope.isNullOrBlank()) {
                formParts += "scope=" + urlEncode(scope)
            }
            val raw = executeFormPost(
                endpoint = ENDPOINT_MS_TOKEN,
                formBody = formParts.joinToString("&"),
                emailForLog = account.email,
            )
            if (raw.error == null && raw.httpCode in 200..299 && raw.body.isNotBlank()) {
                val token = runCatching {
                    jsonParser.parseToJsonElement(raw.body).jsonObject.optSafeString("access_token")
                }.getOrDefault("")
                if (token.isNotBlank()) return token
            }
        }
        return null
    }

    private fun fetchGraphMessageMimeSource(
        messageId: String,
        accessToken: String,
        emailForLog: String,
    ): String? {
        val encodedId = urlEncode(messageId)
        val url = "$ENDPOINT_MS_GRAPH_MESSAGE_BASE$encodedId/\$value"
        val response = executeAuthorizedGet(
            url = url,
            accessToken = accessToken,
            extraHeaders = mapOf("Accept" to "text/plain, message/rfc822, */*"),
            emailForLog = emailForLog,
        )
        return if (response.error == null && response.httpCode in 200..299 && response.body.isNotBlank()) {
            response.body
        } else {
            null
        }
    }

    internal fun buildRequestPayload(account: MailAccount): String =
        buildJsonObject {
            put("email", account.email.trim())
            put("refresh_token", account.refreshToken.trim())
            put("client_id", account.clientId.trim())
            put("type", account.filterType.apiValue)
        }.toString()

    private fun postDongVanRequest(endpoint: String, account: MailAccount): MailFetchResult {
        val payload = buildRequestPayload(account)
        val raw = executeJsonPost(
            endpoint = endpoint,
            payload = payload,
            origin = "https://tools.dongvanfb.net",
            emailForLog = account.email,
        )
        if (raw.error != null) {
            return MailFetchResult(
                status = false,
                errorMessage = raw.error,
                endpointUsed = endpoint,
            )
        }
        return parseApiResponse(raw.body, raw.httpCode, endpoint)
    }

    internal fun parseApiResponse(body: String, httpCode: Int, endpoint: String): MailFetchResult {
        val trimmedBody = body.trim()
        return try {
            val json = jsonParser.parseToJsonElement(trimmedBody).jsonObject
            val rawStatus = json.optStatus("status")

            val dataObj = json["data"] as? JsonObject
            val firstMessage = firstMessageObject(json) ?: dataObj?.let { firstMessageObject(it) }

            val rawCode = sequenceOf(
                json.optSafeString("code"),
                json.optSafeString("otp"),
                dataObj?.optSafeString("code").orEmpty(),
                dataObj?.optSafeString("otp").orEmpty(),
                firstMessage?.optSafeString("code").orEmpty(),
                firstMessage?.optSafeString("otp").orEmpty(),
            ).map { normalizeDigits(it) }
                .firstOrNull { isValidCodeToken(it) }
                .orEmpty()

            val rawContent = sequenceOf(
                json.optSafeString("content"),
                dataObj?.optSafeString("content").orEmpty(),
                firstMessage?.optSafeString("content").orEmpty(),
                firstMessage?.optSafeString("subject").orEmpty(),
                firstMessage?.optSafeString("message").orEmpty(),
                firstMessage?.optSafeString("body").orEmpty(),
            ).firstOrNull { it.isNotBlank() }.orEmpty()

            val displayContent = sanitizeForDisplay(rawContent)

            val date = sequenceOf(
                json.optSafeString("date"),
                json.optSafeString("time"),
                dataObj?.optSafeString("date").orEmpty(),
                firstMessage?.optSafeString("date").orEmpty(),
                firstMessage?.optSafeString("time").orEmpty(),
            ).firstOrNull { it.isNotBlank() }.orEmpty()

            val extractedCode = if (rawCode.isNotBlank()) {
                rawCode
            } else if (rawContent.isNotBlank() && (rawStatus || containsOtpKeyword(rawContent))) {
                extractOtpFromContent(rawContent)
            } else {
                ""
            }

            val effectiveStatus = rawStatus || extractedCode.isNotBlank()

            val error = if (extractedCode.isNotBlank()) {
                ""
            } else {
                sequenceOf(
                    json.optSafeString("error"),
                    json.optSafeString("message"),
                    json.optSafeString("msg"),
                    dataObj?.optSafeString("error").orEmpty(),
                    dataObj?.optSafeString("message").orEmpty(),
                ).firstOrNull { it.isNotBlank() }
                    ?: when {
                        !effectiveStatus && displayContent.isNotBlank() -> displayContent
                        !effectiveStatus && httpCode !in 200..299 -> "HTTP $httpCode"
                        else -> ""
                    }
            }

            MailFetchResult(
                status = effectiveStatus,
                code = extractedCode,
                content = displayContent,
                date = date,
                errorMessage = error,
                endpointUsed = endpoint,
            )
        } catch (_: Exception) {
            MailFetchResult(
                status = false,
                errorMessage = buildInvalidResponseMessage(trimmedBody, httpCode),
                endpointUsed = endpoint,
            )
        }
    }

    // -------------------------------------------------------------------------
    // Shared HTTP & Multilingual / Arabic OTP Extraction
    // -------------------------------------------------------------------------

    private data class RawHttpResponse(
        val httpCode: Int = 0,
        val body: String = "",
        val error: String? = null,
    )

    private fun executeJsonPost(
        endpoint: String,
        payload: String,
        origin: String,
        emailForLog: String,
    ): RawHttpResponse {
        val payloadBytes = payload.toByteArray(StandardCharsets.UTF_8)
        var currentUrl = endpoint
        var redirects = 0

        while (redirects <= MAX_REDIRECTS) {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    doInput = true
                    doOutput = true
                    useCaches = false
                    setFixedLengthStreamingMode(payloadBytes.size)
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "application/json, text/plain, */*")
                    setRequestProperty("User-Agent", BROWSER_USER_AGENT)
                    setRequestProperty("Origin", origin)
                    setRequestProperty("Referer", "$origin/")
                }

                connection.outputStream.use { out ->
                    out.write(payloadBytes)
                    out.flush()
                }

                val responseCode = connection.responseCode
                if (responseCode in listOf(301, 302, 303, 307, 308)) {
                    val location = connection.getHeaderField("Location")
                    if (!location.isNullOrBlank()) {
                        currentUrl = URL(URL(currentUrl), location).toString()
                        redirects++
                        continue
                    }
                }

                val rawStream: InputStream? = if (responseCode in 200..299) {
                    connection.inputStream
                } else {
                    connection.errorStream
                }

                val body = if (rawStream != null) {
                    val decodedStream = if ("gzip".equals(connection.contentEncoding, ignoreCase = true)) {
                        GZIPInputStream(rawStream)
                    } else {
                        rawStream
                    }
                    BufferedReader(InputStreamReader(decodedStream, StandardCharsets.UTF_8)).use { it.readText() }
                } else {
                    ""
                }

                if (body.isBlank()) {
                    Log.w(TAG, "Empty response HTTP $responseCode from $endpoint for $emailForLog")
                    return RawHttpResponse(httpCode = responseCode, error = "HTTP $responseCode (empty response)")
                }

                return RawHttpResponse(httpCode = responseCode, body = body)
            } catch (e: Exception) {
                Log.w(TAG, "Request error on $endpoint for $emailForLog: ${e.javaClass.simpleName}: ${e.message}")
                val reason = e.message?.take(120)?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                return RawHttpResponse(error = reason)
            } finally {
                connection?.disconnect()
            }
        }

        return RawHttpResponse(error = "Too many redirects")
    }

    private fun executeFormPost(
        endpoint: String,
        formBody: String,
        emailForLog: String,
    ): RawHttpResponse {
        val payloadBytes = formBody.toByteArray(StandardCharsets.UTF_8)
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doInput = true
                doOutput = true
                useCaches = false
                setFixedLengthStreamingMode(payloadBytes.size)
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", BROWSER_USER_AGENT)
            }
            connection.outputStream.use { out ->
                out.write(payloadBytes)
                out.flush()
            }
            readHttpResponse(connection, endpoint, emailForLog)
        } catch (e: Exception) {
            Log.w(TAG, "Form POST error on $endpoint for $emailForLog: ${e.message}")
            RawHttpResponse(error = e.message?.take(120) ?: e.javaClass.simpleName)
        } finally {
            connection?.disconnect()
        }
    }

    private fun executeAuthorizedGet(
        url: String,
        accessToken: String,
        extraHeaders: Map<String, String> = emptyMap(),
        emailForLog: String,
    ): RawHttpResponse {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doInput = true
                useCaches = false
                setRequestProperty("Authorization", "Bearer $accessToken")
                setRequestProperty("Accept", "application/json, text/plain, */*")
                setRequestProperty("User-Agent", BROWSER_USER_AGENT)
                extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            readHttpResponse(connection, url, emailForLog)
        } catch (e: Exception) {
            Log.w(TAG, "GET error on $url for $emailForLog: ${e.message}")
            RawHttpResponse(error = e.message?.take(120) ?: e.javaClass.simpleName)
        } finally {
            connection?.disconnect()
        }
    }

    private fun readHttpResponse(
        connection: HttpURLConnection,
        endpoint: String,
        emailForLog: String,
    ): RawHttpResponse {
        val responseCode = connection.responseCode
        val rawStream: InputStream? = if (responseCode in 200..299) {
            connection.inputStream
        } else {
            connection.errorStream
        }
        val body = if (rawStream != null) {
            val decodedStream = if ("gzip".equals(connection.contentEncoding, ignoreCase = true)) {
                GZIPInputStream(rawStream)
            } else {
                rawStream
            }
            BufferedReader(InputStreamReader(decodedStream, StandardCharsets.UTF_8)).use { it.readText() }
        } else {
            ""
        }
        if (body.isBlank()) {
            Log.w(TAG, "Empty response HTTP $responseCode from $endpoint for $emailForLog")
            return RawHttpResponse(httpCode = responseCode, error = "HTTP $responseCode (empty response)")
        }
        return RawHttpResponse(httpCode = responseCode, body = body)
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun mergeResults(
        primary: MailFetchResult,
        fallback: MailFetchResult,
        primaryLabel: String,
        fallbackLabel: String,
    ): MailFetchResult = when {
        fallback.status && fallback.code.isNotBlank() -> fallback
        fallback.status && !primary.status -> fallback
        fallback.content.isNotBlank() && primary.content.isBlank() -> fallback
        primary.errorMessage.isBlank() && fallback.errorMessage.isNotBlank() -> fallback
        primary.errorMessage.isNotBlank() && fallback.errorMessage.isNotBlank() &&
            primary.errorMessage != fallback.errorMessage ->
            primary.copy(errorMessage = "$primaryLabel: ${primary.errorMessage} | $fallbackLabel: ${fallback.errorMessage}")
        else -> primary
    }

    /**
     * Extracts a 4-8 digit OTP code from English, Arabic, Vietnamese, HTML, or raw MIME
     * ("View message source") email content.
     *
     * For raw MIME sources, prefers the decoded `text/plain` part first. Converts HTML to clean
     * plain text while keeping inline-tag-split digits joined, strips RTL/BiDi marks and Arabic
     * diacritics/tatweel, normalizes Arabic-Indic (`٠-٩`) / Persian (`۰-۹`) digits to ASCII `0-9`,
     * and matches multi-line Arabic/English OTP sentences as well as confirmation link codes.
     */
    internal fun extractOtpFromContent(content: String): String {
        if (content.isBlank()) return ""

        // If raw RFC-822 / MIME "View message source" was passed directly, inspect its text/plain part first!
        if (MimeMessageSourceConverter.looksLikeRawMimeSource(content)) {
            val mime = MimeMessageSourceConverter.extractPlainTextFromMimeSource(content)
            extractOtpFromPrepared(mime.plainText).takeIf { it.isNotBlank() }?.let { return it }
            extractOtpFromPrepared(mime.subject).takeIf { it.isNotBlank() }?.let { return it }
            extractOtpFromPrepared(mime.htmlText).takeIf { it.isNotBlank() }?.let { return it }
            MimeMessageSourceConverter.extractUrlOtpCode(content).takeIf { it.isNotBlank() }?.let { return it }
        }

        extractOtpFromPrepared(content).takeIf { it.isNotBlank() }?.let { return it }
        return MimeMessageSourceConverter.extractUrlOtpCode(content)
    }

    private fun extractOtpFromPrepared(content: String): String {
        if (content.isBlank()) return ""
        val cleaned = prepareTextForOtpExtraction(content)
        if (cleaned.isBlank()) return ""

        // 1. Prefixed codes: FB-12345, G-123456, IG-123456
        PREFIXED_OTP_REGEX.find(cleaned)?.groupValues?.getOrNull(1)?.let { return it }

        // 2. Arabic or English keyword-anchored codes (checks both sides and across line breaks!)
        KEYWORD_BEFORE_CODE_REGEX.find(cleaned)?.groupValues?.getOrNull(1)
            ?.replace(" ", "")
            ?.takeIf { isCandidateOtpNumber(it) }
            ?.let { return it }

        CODE_BEFORE_KEYWORD_REGEX.find(cleaned)?.groupValues?.getOrNull(1)
            ?.replace(" ", "")
            ?.takeIf { isCandidateOtpNumber(it) }
            ?.let { return it }

        // 3. Hyphenated 6-digit OTPs: 123-456
        HYPHENATED_OTP_REGEX.find(cleaned)?.groupValues?.getOrNull(1)?.replace("-", "")?.let { return it }

        // 4. Standalone numeric OTPs (prefer 5-8 digits first, then 4 digits; skip years & footer ZIPs)
        val candidates = PLAIN_OTP_REGEX.findAll(cleaned)
            .map { it.groupValues[1] }
            .filter { isCandidateOtpNumber(it) }
            .toList()
        return candidates.firstOrNull { it.length in 5..8 }
            ?: candidates.firstOrNull { it.length == 4 }
            ?: ""
    }

    private fun isCandidateOtpNumber(num: String): Boolean =
        !YEAR_ONLY_REGEX.matches(num) && num !in NON_OTP_COMMON_NUMBERS

    internal fun normalizeDigits(input: String): String {
        if (input.isEmpty()) return ""
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in '\u0660'..'\u0669' -> sb.append(('0'.code + (ch.code - '\u0660'.code)).toChar())
                in '\u06F0'..'\u06F9' -> sb.append(('0'.code + (ch.code - '\u06F0'.code)).toChar())
                in '\uFF10'..'\uFF19' -> sb.append(('0'.code + (ch.code - '\uFF10'.code)).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun prepareTextForOtpExtraction(raw: String): String {
        val plainText = MimeMessageSourceConverter.convertHtmlToPlainText(raw)
        val noBidi = stripBidiAndControlChars(plainText)
        val arabicNorm = MimeMessageSourceConverter.normalizeArabicForMatching(noBidi)
        val asciiDigits = normalizeDigits(arabicNorm)
        return URL_REGEX.replace(asciiDigits, " ")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private fun sanitizeForDisplay(raw: String): String {
        if (raw.isBlank()) return ""
        val plainText = MimeMessageSourceConverter.convertHtmlToPlainText(raw)
        return stripBidiAndControlChars(plainText)
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun stripBidiAndControlChars(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                '\u00A0' -> sb.append(' ')
                '\u200E', '\u200F', '\u061C', '\uFEFF',
                '\u200B', '\u200C', '\u200D',
                in '\u202A'..'\u202E',
                in '\u2066'..'\u2069',
                -> Unit // Strip invisible RTL/LTR BiDi marks
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun containsOtpKeyword(raw: String): Boolean {
        val cleaned = prepareTextForOtpExtraction(raw)
        return Regex(OTP_KEYWORDS_PATTERN, RegexOption.IGNORE_CASE).containsMatchIn(cleaned)
    }

    private fun buildInvalidResponseMessage(trimmedBody: String, httpCode: Int): String {
        val snippet = sanitizeForDisplay(trimmedBody).take(80)
        return if (snippet.isNotBlank()) {
            "HTTP $httpCode: $snippet"
        } else {
            "Invalid response (HTTP $httpCode)"
        }
    }

    private fun firstMessageObject(obj: JsonObject): JsonObject? {
        val arr = (obj["messages"] as? JsonArray)
            ?: (obj["mails"] as? JsonArray)
            ?: return null
        return arr.firstOrNull() as? JsonObject
    }

    private fun isValidCodeToken(token: String): Boolean {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return false
        return trimmed.lowercase() !in INVALID_CODE_TOKENS
    }

    private fun JsonObject.optStatus(key: String): Boolean {
        val primitive = this[key] as? JsonPrimitive ?: return false
        primitive.booleanOrNull?.let { return it }
        primitive.intOrNull?.let { return it != 0 }
        val str = primitive.contentOrNull?.trim().orEmpty()
        return str.equals("true", ignoreCase = true) ||
            str.equals("ok", ignoreCase = true) ||
            str.equals("success", ignoreCase = true)
    }

    private fun JsonObject.optSafeString(key: String): String {
        val element: JsonElement = this[key] ?: return ""
        if (element is JsonNull) return ""
        val primitive = element as? JsonPrimitive ?: return ""
        if (!primitive.isString && primitive.booleanOrNull != null) return ""
        val raw = primitive.contentOrNull?.trim().orEmpty()
        return if (raw.equals("null", ignoreCase = true)) "" else raw
    }
}
