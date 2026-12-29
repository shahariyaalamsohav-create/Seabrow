package tech.xvanturing.freeproxy.data

import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Lightweight HTTPS REST helper for Firebase Realtime Database.
 * Used as an automatic fallback when the persistent Firebase WebSocket SDK cannot connect
 * (e.g., on networks or OEM battery savers that block WebSockets) or when a write fails.
 */
object FirebaseRestClient {

    private const val TAG = "FirebaseRest"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    data class FetchResult(
        val notModified: Boolean,
        val eTag: String?,
        val body: String?,
        val errorMessage: String? = null,
    )

    /**
     * Fetches `<base>/<node>.json` with optional `If-None-Match` ETag header.
     * Pass `node = ""` to fetch the root object (`/.json`).
     */
    fun getNode(node: String, lastETag: String?): FetchResult {
        val baseUrl = FirebaseRtdb.databaseUrl()
        val path = if (node.isBlank()) "/.json" else "/${node.trim('/')}.json"
        val builder = Request.Builder()
            .url(baseUrl + path)
            .header("X-Firebase-ETag", "true")
        if (!lastETag.isNullOrBlank()) {
            builder.header("If-None-Match", lastETag)
        }
        return try {
            client.newCall(builder.build()).execute().use { response ->
                when (response.code) {
                    304 -> FetchResult(notModified = true, eTag = lastETag, body = null)
                    in 200..299 -> FetchResult(
                        notModified = false,
                        eTag = response.header("ETag"),
                        body = response.body?.string(),
                    )
                    else -> FetchResult(
                        notModified = false,
                        eTag = null,
                        body = null,
                        errorMessage = "HTTP ${response.code}",
                    )
                }
            }
        } catch (e: Exception) {
            FetchResult(
                notModified = false,
                eTag = null,
                body = null,
                errorMessage = e.message ?: "Network error",
            )
        }
    }

    fun putJson(node: String, jsonBody: String): Boolean {
        val baseUrl = FirebaseRtdb.databaseUrl()
        val url = "$baseUrl/${node.trim('/')}.json"
        return try {
            val request = Request.Builder()
                .url(url)
                .put(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "REST PUT $node failed: HTTP ${response.code}")
                }
                response.isSuccessful
            }
        } catch (e: Exception) {
            Log.w(TAG, "REST PUT $node error: ${e.message}")
            false
        }
    }

    fun mapToJsonString(map: Map<String, Any?>): String = JSONObject(map).toString()
}
