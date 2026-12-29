package tech.xvanturing.freeproxy.hotreader

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/** Parsed plain-text view extracted from a raw RFC-822 / MIME email ("View message source"). */
data class MimePlainTextResult(
    val subject: String = "",
    val from: String = "",
    val plainText: String = "",
    val htmlText: String = "",
)

/**
 * Converts raw email message sources (RFC-822 / MIME `View message source`), Quoted-Printable /
 * Base64 / RFC-2047 payloads, and RTL Arabic HTML into clean plain text so OTP codes embedded in
 * Arabic emails can be extracted reliably.
 */
object MimeMessageSourceConverter {

    private val RFC2047_WORD_REGEX = Regex("""=\?([^?]+)\?([bBqQ])\?([^?]*)\?=""")
    private val RFC2047_GAP_REGEX = Regex("""\?=\s+=\?""")
    private val MIME_HEADER_SIGNATURE_REGEX = Regex(
        """(?im)^(?:MIME-Version|Content-Type|Content-Transfer-Encoding|Return-Path|Received)\s*:""",
    )
    private val QUOTED_PRINTABLE_INDICATOR_REGEX = Regex(
        """(?:=[0-9A-Fa-f]{2}){2,}|=3[Dd]|=\r?\n""",
    )

    private val HTML_STRIP_BLOCK_REGEX = Regex(
        """<(head|style|script)[^>]*>.*?</\1>|<!--.*?-->""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val HTML_BLOCK_BREAK_REGEX = Regex(
        """</?(?:br|p|div|tr|li|h[1-6]|section|article|table|tbody|thead|blockquote|hr)[^>]*>""",
        RegexOption.IGNORE_CASE,
    )
    private val HTML_CELL_TAG_REGEX = Regex(
        """</?(?:td|th)[^>]*>""",
        RegexOption.IGNORE_CASE,
    )
    // Inline tags (<span>, <b>, <font>, <bdi>, etc.) are stripped WITHOUT inserting a space so
    // OTP digits split across inline tags (e.g. <span>3</span><span>7</span>...) stay joined!
    private val HTML_INLINE_TAG_REGEX = Regex(
        """</?(?:span|b|strong|i|em|u|font|a|bdi|bdo|small|big|mark|sub|sup|label|wbr)[^>]*>""",
        RegexOption.IGNORE_CASE,
    )
    private val HTML_OTHER_TAG_REGEX = Regex("""<[^>]+>""")
    private val HTML_NUMERIC_DEC_ENTITY = Regex("""&#(\d+);""")
    private val HTML_NUMERIC_HEX_ENTITY = Regex("""&#[xX]([0-9a-fA-F]+);""")

    private val CHARSET_PARAM_REGEX = Regex("""charset\s*=\s*"?([^";\s]+)"?""", RegexOption.IGNORE_CASE)
    private val BOUNDARY_PARAM_REGEX = Regex("""boundary\s*=\s*(?:"([^"]+)"|([^;\s]+))""", RegexOption.IGNORE_CASE)

    // Confirmation URL query parameters used by Facebook / Meta / Instagram / Google emails
    private val URL_CONFIRM_OTP_REGEX = Regex(
        """(?:confirmemail\.php|recover/code|confirmation|verify|checkpoint|login/identify)[^\s"'<>]{0,260}?[?&;](?:c|n|code|otp|pin|token)=(\d{4,8})(?=[&#"'<\s]|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val GENERIC_URL_OTP_PARAM_REGEX = Regex(
        """https?://[^\s"'<>]{0,260}?[?&](?:c|n|code|otp|confirmation_code)=(\d{5,8})(?=[&#"'<\s]|$)""",
        RegexOption.IGNORE_CASE,
    )

    private val BASE64_DECODE_TABLE = IntArray(128) { -1 }.apply {
        for (i in 'A'..'Z') this[i.code] = i - 'A'
        for (i in 'a'..'z') this[i.code] = i - 'a' + 26
        for (i in '0'..'9') this[i.code] = i - '0' + 52
        this['+'.code] = 62
        this['/'.code] = 63
        this['-'.code] = 62
        this['_'.code] = 63
    }

    /** Returns true if [text] contains any Arabic script characters. */
    fun isArabicText(text: String): Boolean {
        for (ch in text) {
            if (
                ch in '\u0600'..'\u06FF' ||
                ch in '\u0750'..'\u077F' ||
                ch in '\u08A0'..'\u08FF' ||
                ch in '\uFB50'..'\uFDFF' ||
                ch in '\uFE70'..'\uFEFF'
            ) {
                return true
            }
        }
        return false
    }

    /** Returns true when [raw] looks like an RFC-822 / MIME "View message source" document. */
    fun looksLikeRawMimeSource(raw: String): Boolean {
        if (raw.length < 24) return false
        val headerSample = raw.take(1_500)
        val matches = MIME_HEADER_SIGNATURE_REGEX.findAll(headerSample).take(2).count()
        return matches >= 2 ||
            (headerSample.contains("Content-Type:", ignoreCase = true) &&
                headerSample.contains("Content-Transfer-Encoding:", ignoreCase = true))
    }

    /**
     * Parses a raw RFC-822 / MIME email ("View message source") and extracts decoded `Subject`,
     * `From`, all `text/plain` parts, and any `text/html` parts converted to clean plain text.
     */
    fun extractPlainTextFromMimeSource(rawMimeSource: String): MimePlainTextResult {
        if (rawMimeSource.isBlank()) return MimePlainTextResult()

        val (headers, body) = splitHeadersAndBody(rawMimeSource)
        val subject = decodeRfc2047(headers["subject"].orEmpty()).trim()
        val from = decodeRfc2047(headers["from"].orEmpty()).trim()

        val plainParts = mutableListOf<String>()
        val htmlParts = mutableListOf<String>()

        collectMimeParts(
            headers = headers,
            body = body,
            plainParts = plainParts,
            htmlParts = htmlParts,
            depth = 0,
        )

        val joinedPlain = plainParts
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")
        val joinedHtml = htmlParts
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")

        return MimePlainTextResult(
            subject = subject,
            from = from,
            plainText = joinedPlain,
            htmlText = joinedHtml,
        )
    }

    private fun collectMimeParts(
        headers: Map<String, String>,
        body: String,
        plainParts: MutableList<String>,
        htmlParts: MutableList<String>,
        depth: Int,
    ) {
        if (depth > 8 || body.isBlank()) return

        val contentType = headers["content-type"].orEmpty()
        val transferEncoding = headers["content-transfer-encoding"].orEmpty().trim().lowercase()
        val charsetName = CHARSET_PARAM_REGEX.find(contentType)?.groupValues?.getOrNull(1)?.trim() ?: "UTF-8"

        val boundaryMatch = BOUNDARY_PARAM_REGEX.find(contentType)
        val boundary = boundaryMatch?.groupValues?.getOrNull(1)?.takeIf { it.isNotEmpty() }
            ?: boundaryMatch?.groupValues?.getOrNull(2)?.takeIf { it.isNotEmpty() }

        if (contentType.contains("multipart/", ignoreCase = true) && !boundary.isNullOrBlank()) {
            val delimiter = "--$boundary"
            val segments = body.split(delimiter)
            for (i in 1 until segments.size) {
                val segment = segments[i]
                if (segment.startsWith("--")) break
                val trimmedStart = segment.removePrefix("\r\n").removePrefix("\n")
                if (trimmedStart.isBlank()) continue
                val (partHeaders, partBody) = splitHeadersAndBody(trimmedStart)
                collectMimeParts(
                    headers = partHeaders,
                    body = partBody,
                    plainParts = plainParts,
                    htmlParts = htmlParts,
                    depth = depth + 1,
                )
            }
            return
        }

        val decoded = decodeTransferBody(body, transferEncoding, charsetName)
        when {
            contentType.contains("text/html", ignoreCase = true) -> {
                htmlParts += decoded
            }

            contentType.isBlank() || contentType.contains("text/plain", ignoreCase = true) -> {
                plainParts += decoded
            }

            contentType.contains("message/rfc822", ignoreCase = true) -> {
                val nested = extractPlainTextFromMimeSource(decoded)
                if (nested.plainText.isNotBlank()) plainParts += nested.plainText
                if (nested.htmlText.isNotBlank()) htmlParts += nested.htmlText
            }
        }
    }

    private fun decodeTransferBody(body: String, transferEncoding: String, charsetName: String): String {
        val charset = resolveCharset(charsetName)
        return when {
            transferEncoding.contains("base64") -> decodeBase64ToString(body, charset)
            transferEncoding.contains("quoted-printable") -> decodeQuotedPrintable(body, charset)
            QUOTED_PRINTABLE_INDICATOR_REGEX.containsMatchIn(body) -> decodeQuotedPrintable(body, charset)
            else -> body
        }
    }

    private fun splitHeadersAndBody(raw: String): Pair<Map<String, String>, String> {
        val normalized = raw.replace("\r\n", "\n")
        val sepIndex = normalized.indexOf("\n\n")
        if (sepIndex < 0) {
            return emptyMap<String, String>() to normalized
        }
        val headerSection = normalized.substring(0, sepIndex)
        val bodySection = normalized.substring(sepIndex + 2)

        val headers = linkedMapOf<String, String>()
        var lastKey: String? = null
        headerSection.lineSequence().forEach { line ->
            if ((line.startsWith(" ") || line.startsWith("\t")) && lastKey != null) {
                headers[lastKey!!] = (headers[lastKey!!].orEmpty() + " " + line.trim()).trim()
            } else {
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    headers[key] = value
                    lastKey = key
                }
            }
        }
        return headers to bodySection
    }

    /** Decodes RFC-2047 MIME encoded-words such as `=?UTF-8?B?...?=` and `=?UTF-8?Q?...?=`. */
    fun decodeRfc2047(input: String): String {
        if (!input.contains("=?")) return input
        // Collapse whitespace between adjacent encoded-words per RFC 2047 §6.2
        val compacted = RFC2047_GAP_REGEX.replace(input, "?==?")
        return RFC2047_WORD_REGEX.replace(compacted) { match ->
            val charset = resolveCharset(match.groupValues[1])
            val encoding = match.groupValues[2].uppercase()
            val payload = match.groupValues[3]
            when (encoding) {
                "B" -> decodeBase64ToString(payload, charset)
                "Q" -> decodeQuotedPrintable(payload.replace('_', ' '), charset)
                else -> match.value
            }
        }
    }

    /** Decodes Quoted-Printable (`=D8=B1=D9=85=D8=B2`, `=3D`, soft line breaks `=\n`) using [charset]. */
    fun decodeQuotedPrintable(input: String, charset: Charset = StandardCharsets.UTF_8): String {
        if (!input.contains('=')) return input
        val out = ByteArrayOutputStream(input.length)
        var i = 0
        val len = input.length
        while (i < len) {
            val ch = input[i]
            if (ch == '=') {
                if (i + 1 < len && input[i + 1] == '\n') {
                    i += 2
                    continue
                }
                if (i + 2 < len && input[i + 1] == '\r' && input[i + 2] == '\n') {
                    i += 3
                    continue
                }
                if (i + 2 < len) {
                    val hi = hexDigit(input[i + 1])
                    val lo = hexDigit(input[i + 2])
                    if (hi >= 0 && lo >= 0) {
                        out.write((hi shl 4) or lo)
                        i += 3
                        continue
                    }
                }
            }
            if (ch.code < 0x80) {
                out.write(ch.code)
            } else {
                val encoded = ch.toString().toByteArray(charset)
                out.write(encoded)
            }
            i++
        }
        return runCatching { String(out.toByteArray(), charset) }.getOrDefault(input)
    }

    /** Decodes Base64 text using a pure-Kotlin decoder compatible with Android API 24+ and JVM tests. */
    fun decodeBase64ToString(input: String, charset: Charset = StandardCharsets.UTF_8): String {
        val bytes = decodeBase64Bytes(input)
        return runCatching { String(bytes, charset) }.getOrDefault(input)
    }

    internal fun decodeBase64Bytes(input: String): ByteArray {
        val out = ByteArrayOutputStream((input.length * 3) / 4 + 4)
        var buffer = 0
        var bitsCollected = 0
        for (ch in input) {
            if (ch == '=') break
            val code = ch.code
            if (code >= 128) continue
            val value = BASE64_DECODE_TABLE[code]
            if (value < 0) continue
            buffer = (buffer shl 6) or value
            bitsCollected += 6
            if (bitsCollected >= 8) {
                bitsCollected -= 8
                out.write((buffer shr bitsCollected) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    /**
     * Converts HTML or Quoted-Printable HTML email content into clean readable plain text while
     * keeping digits split across inline tags (`<span>5</span><span>9</span>...`) joined together.
     */
    fun convertHtmlToPlainText(raw: String): String {
        if (raw.isBlank()) return ""
        var text = decodeRfc2047(raw)
        if (QUOTED_PRINTABLE_INDICATOR_REGEX.containsMatchIn(text)) {
            text = decodeQuotedPrintable(text, StandardCharsets.UTF_8)
        }
        // Decode entities once before tag stripping if the HTML itself was entity-escaped (&lt;div&gt;)
        if (!text.contains('<') && text.contains("&lt;", ignoreCase = true)) {
            text = decodeHtmlEntities(text)
        }
        if (text.contains('<')) {
            text = HTML_STRIP_BLOCK_REGEX.replace(text, " ")
            text = HTML_INLINE_TAG_REGEX.replace(text, "")
            text = HTML_BLOCK_BREAK_REGEX.replace(text, "\n")
            text = HTML_CELL_TAG_REGEX.replace(text, " ")
            text = HTML_OTHER_TAG_REGEX.replace(text, " ")
        }
        // Decode entities (twice in case of double-encoded entities like &amp;rlm;)
        if (text.contains('&')) {
            text = decodeHtmlEntities(text)
            if (text.contains('&')) {
                text = decodeHtmlEntities(text)
            }
        }
        return text
    }

    /** Extracts a 4–8 digit confirmation code embedded in Facebook/Instagram/Google confirmation URLs. */
    fun extractUrlOtpCode(raw: String): String {
        if (raw.isBlank()) return ""
        var decoded = raw
        if (QUOTED_PRINTABLE_INDICATOR_REGEX.containsMatchIn(decoded)) {
            decoded = decodeQuotedPrintable(decoded, StandardCharsets.UTF_8)
        }
        if (decoded.contains("&amp;", ignoreCase = true)) {
            decoded = decoded.replace("&amp;", "&", ignoreCase = true)
        }
        URL_CONFIRM_OTP_REGEX.find(decoded)?.groupValues?.getOrNull(1)?.let { return it }
        GENERIC_URL_OTP_PARAM_REGEX.find(decoded)?.groupValues?.getOrNull(1)?.let { return it }
        return ""
    }

    /** Normalizes Arabic diacritics (tashkeel), tatweel, and Alef variants for reliable keyword matching. */
    fun normalizeArabicForMatching(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                // Strip Arabic diacritics / tashkeel & tatweel
                in '\u064B'..'\u065F', '\u0670', '\u0640' -> Unit
                // Normalize Alef variants (أ / إ / آ / ٱ -> ا)
                '\u0622', '\u0623', '\u0625', '\u0671' -> sb.append('\u0627')
                // Normalize Alef Maksura (ى -> ي)
                '\u0649' -> sb.append('\u064A')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun decodeHtmlEntities(input: String): String {
        var text = input
            .replace("&nbsp;", " ", ignoreCase = true)
            .replace("&amp;", "&", ignoreCase = true)
            .replace("&lt;", "<", ignoreCase = true)
            .replace("&gt;", ">", ignoreCase = true)
            .replace("&quot;", "\"", ignoreCase = true)
            .replace("&#39;", "'", ignoreCase = true)
            .replace("&apos;", "'", ignoreCase = true)
            .replace("&rlm;", "", ignoreCase = true)
            .replace("&lrm;", "", ignoreCase = true)
            .replace("&zwnj;", "", ignoreCase = true)
            .replace("&zwj;", "", ignoreCase = true)
        text = HTML_NUMERIC_DEC_ENTITY.replace(text) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else " "
        }
        text = HTML_NUMERIC_HEX_ENTITY.replace(text) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && cp in 32..0x10FFFF) String(Character.toChars(cp)) else " "
        }
        return text
    }

    private fun resolveCharset(name: String): Charset {
        val cleaned = name.trim().trim('"', '\'')
        return runCatching { Charset.forName(cleaned) }
            .getOrDefault(StandardCharsets.UTF_8)
    }

    private fun hexDigit(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'a'..'f' -> ch - 'a' + 10
        in 'A'..'F' -> ch - 'A' + 10
        else -> -1
    }
}
