package tech.xvanturing.freeproxy.mtool

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit

@Serializable
data class NoteEntry(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val content: String = "",
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class UidCheckInput(
    val uid: String,
    val originalLine: String,
)

data class UidCheckResultItem(
    val uid: String,
    val originalLine: String,
    val status: String,
    val isLive: Boolean,
) {
    fun displayText(showFullLine: Boolean): String {
        val base = if (showFullLine && originalLine.isNotBlank()) originalLine else uid
        return if (isLive) base else "$base ($status)"
    }
}

object CUserExtractor {

    private val C_USER_REGEX = Regex("""c_user=(\d+)""")

    /**
     * Extracts numeric `c_user` UIDs line by line from pasted Facebook cookie text.
     */
    fun extractUidsFromCookies(cookieText: String): List<String> {
        if (cookieText.isBlank()) return emptyList()
        val uidList = mutableListOf<String>()
        for (line in cookieText.lineSequence()) {
            val match = C_USER_REGEX.find(line)
            if (match != null) {
                uidList.add(match.groupValues[1])
            }
        }
        return uidList
    }

    /**
     * Extracts a single UID from either a raw UID line or a full cookie line containing `c_user=`.
     */
    fun extractUidFromInput(input: String): String {
        val trimmed = input.trim()
        val match = C_USER_REGEX.find(trimmed)
        if (match != null) {
            return match.groupValues[1]
        }
        if (trimmed.contains("c_user=")) {
            val parts = trimmed.split(";")
            for (part in parts) {
                if (part.trim().startsWith("c_user=")) {
                    return part.trim().substringAfter("c_user=").trim()
                }
            }
        }
        // Also support pipe-separated lines where the first token is a numeric UID (e.g. uid|pass|cookie)
        val firstPipe = trimmed.substringBefore('|').trim()
        if (firstPipe.isNotEmpty() && firstPipe.all { it.isDigit() }) {
            return firstPipe
        }
        return trimmed
    }

    fun parseUidInputs(rawInput: String): List<UidCheckInput> {
        return rawInput.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val uid = extractUidFromInput(line)
                if (uid.isNotEmpty() && uid.all { it.isDigit() }) {
                    UidCheckInput(uid = uid, originalLine = line)
                } else {
                    null
                }
            }
            .toList()
    }
}

/**
 * Batch Facebook Live UID checker calling `POST https://live.yamin.bd/api/check-batch`.
 * Processes chunks of 50 UIDs with a 2-second rate-limit pause between batches.
 */
object LiveUidCheckerClient {

    private const val API_URL = "https://live.yamin.bd/api/check-batch"
    private const val BATCH_SIZE = 50
    private const val RATE_LIMIT_DELAY_MS = 2_000L

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    suspend fun checkBatches(
        inputs: List<UidCheckInput>,
        onBatchCompleted: (batchResults: List<UidCheckResultItem>, processedCount: Int, totalCount: Int) -> Unit,
    ) = withContext(Dispatchers.IO) {
        if (inputs.isEmpty()) return@withContext
        val chunks = inputs.chunked(BATCH_SIZE)
        var processedCount = 0

        chunks.forEachIndexed { index, chunk ->
            val batchResults = checkSingleChunk(chunk)
            processedCount += chunk.size
            onBatchCompleted(batchResults, processedCount, inputs.size)

            if (chunks.size > 1 && index < chunks.lastIndex) {
                delay(RATE_LIMIT_DELAY_MS)
            }
        }
    }

    private fun checkSingleChunk(chunk: List<UidCheckInput>): List<UidCheckResultItem> {
        val originalByUid = chunk.associateBy({ it.uid }, { it.originalLine })
        val payload = buildJsonObject {
            put(
                "uids",
                buildJsonArray {
                    chunk.forEach { add(JsonPrimitive(it.uid)) }
                },
            )
        }.toString()

        val request = Request.Builder()
            .url(API_URL)
            .post(payload.toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
            .build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    chunk.map {
                        UidCheckResultItem(
                            uid = it.uid,
                            originalLine = it.originalLine,
                            status = "API Error ${response.code}",
                            isLive = false,
                        )
                    }
                } else {
                    val bodyText = response.body?.string().orEmpty()
                    parseBatchResponse(bodyText, chunk, originalByUid)
                }
            }
        } catch (_: Exception) {
            chunk.map {
                UidCheckResultItem(
                    uid = it.uid,
                    originalLine = it.originalLine,
                    status = "Network Err",
                    isLive = false,
                )
            }
        }
    }

    internal fun parseBatchResponse(
        bodyText: String,
        chunk: List<UidCheckInput>,
        originalByUid: Map<String, String> = chunk.associateBy({ it.uid }, { it.originalLine }),
    ): List<UidCheckResultItem> {
        if (bodyText.isBlank()) {
            return chunk.map {
                UidCheckResultItem(it.uid, it.originalLine, "Empty Response", false)
            }
        }
        return try {
            val root = jsonParser.parseToJsonElement(bodyText).jsonObject
            val resultsArray = root["results"] as? JsonArray
            if (resultsArray == null) {
                return chunk.map {
                    UidCheckResultItem(it.uid, it.originalLine, "Invalid Response", false)
                }
            }
            val parsed = mutableListOf<UidCheckResultItem>()
            for (element in resultsArray) {
                val obj = element as? JsonObject ?: continue
                val uid = (obj["uid"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val status = (obj["status"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    .ifEmpty { "unknown" }
                if (uid.isNotEmpty()) {
                    parsed.add(
                        UidCheckResultItem(
                            uid = uid,
                            originalLine = originalByUid[uid] ?: uid,
                            status = status,
                            isLive = status.equals("live", ignoreCase = true),
                        ),
                    )
                }
            }
            parsed
        } catch (_: Exception) {
            chunk.map {
                UidCheckResultItem(it.uid, it.originalLine, "Parse Err", false)
            }
        }
    }
}

object PasswordGeneratorEngine {

    private const val UPPERCASE = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val LOWERCASE = "abcdefghijklmnopqrstuvwxyz"
    private const val NUMBERS = "0123456789"
    private const val SYMBOLS = "!@#\$%^&*"

    private val secureRandom = SecureRandom()

    fun generate(
        length: Int,
        includeUppercase: Boolean,
        includeLowercase: Boolean,
        includeNumbers: Boolean,
        includeSymbols: Boolean,
        quantity: Int,
    ): List<String> {
        val safeLength = length.coerceIn(4, 128)
        val safeQuantity = quantity.coerceIn(1, 50)

        val pools = mutableListOf<String>()
        if (includeUppercase) pools.add(UPPERCASE)
        if (includeLowercase) pools.add(LOWERCASE)
        if (includeNumbers) pools.add(NUMBERS)
        if (includeSymbols) pools.add(SYMBOLS)
        if (pools.isEmpty()) pools.add(LOWERCASE)

        val combined = pools.joinToString(separator = "")

        return List(safeQuantity) {
            val chars = CharArray(safeLength)
            var idx = 0
            // Guarantee at least one character from each enabled character class when length allows
            if (safeLength >= pools.size) {
                for (pool in pools) {
                    chars[idx++] = pool[secureRandom.nextInt(pool.length)]
                }
            }
            while (idx < safeLength) {
                chars[idx++] = combined[secureRandom.nextInt(combined.length)]
            }
            // Fisher-Yates shuffle using SecureRandom
            for (i in chars.lastIndex downTo 1) {
                val j = secureRandom.nextInt(i + 1)
                val tmp = chars[i]
                chars[i] = chars[j]
                chars[j] = tmp
            }
            String(chars)
        }
    }
}
