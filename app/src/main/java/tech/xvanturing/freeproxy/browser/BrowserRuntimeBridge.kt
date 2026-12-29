package tech.xvanturing.freeproxy.browser

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

data class ParsedCookie(
    val name: String,
    val value: String,
    val domain: String,
)

data class CookieSnapshot(
    val urls: List<String>,
    val primaryUrl: String,
    val rawCookieHeader: String,
    val cookies: List<ParsedCookie>,
    val cUser: String,
    val xs: String,
)

data class BrowserSignalStatus(
    val listening: Boolean = false,
    val activeUrl: String = "",
    val lastCookieReqTs: Long = 0L,
    val lastCookieSentAt: Long = 0L,
    val lastCookieCount: Int = 0,
    val lastClearReqTs: Long = 0L,
    val lastClearDoneAt: Long = 0L,
    val lastMessage: String = "",
)

/**
 * Shared runtime bridge connecting the embedded Java Browser (NinjaWebView / BrowserActivity),
 * the Compose Browser hub tab, and Firebase Realtime Database listeners in ProxySignalManager.
 */
object BrowserRuntimeBridge {

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var activeWebViewRef: WeakReference<WebView>? = null

    private val _signalStatus = MutableStateFlow(BrowserSignalStatus())
    val signalStatus: StateFlow<BrowserSignalStatus> = _signalStatus.asStateFlow()

    @JvmStatic
    fun registerActiveWebView(webView: WebView?) {
        activeWebViewRef = webView?.let { WeakReference(it) }
        val url = webView?.url.orEmpty()
        if (url.isNotBlank() && url != "about:blank") {
            _signalStatus.value = _signalStatus.value.copy(activeUrl = url)
        }
    }

    @JvmStatic
    fun unregisterActiveWebView(webView: WebView?) {
        val current = activeWebViewRef?.get()
        if (current === webView) {
            activeWebViewRef = null
        }
    }

    @JvmStatic
    fun updateActiveUrl(url: String?) {
        if (!url.isNullOrBlank() && url != "about:blank") {
            _signalStatus.value = _signalStatus.value.copy(activeUrl = url)
        }
    }

    fun getActiveWebView(): WebView? = activeWebViewRef?.get()

    @JvmStatic
    @JvmOverloads
    fun getActiveUrl(fallbackContext: Context? = null): String {
        val fromStatus = _signalStatus.value.activeUrl
        if (fromStatus.isNotBlank() && fromStatus != "about:blank") {
            return fromStatus
        }
        val fromPrefs = fallbackContext?.let {
            runCatching {
                androidx.preference.PreferenceManager.getDefaultSharedPreferences(it)
                    .getString("mCurrentUrl", "")
                    .orEmpty()
            }.getOrDefault("")
        }.orEmpty()
        return if (fromPrefs.isNotBlank() && fromPrefs != "about:blank") fromPrefs else "https://m.facebook.com"
    }

    fun updateSignalStatus(transform: (BrowserSignalStatus) -> BrowserSignalStatus) {
        _signalStatus.value = transform(_signalStatus.value)
    }

    /**
     * Reads all cookies (including HttpOnly) from Android's CookieManager across the given URLs
     * and merges duplicates by cookie name, preserving order.
     */
    @JvmStatic
    fun readCookiesForUrls(urls: List<String>): CookieSnapshot {
        val cleanedUrls = urls
            .map { normalizeUrl(it) }
            .filter { it.isNotBlank() }
            .distinct()
            .ifEmpty { listOf("https://m.facebook.com", "https://www.facebook.com", "https://facebook.com") }

        val cookieManager = runCatching { CookieManager.getInstance() }.getOrNull()
        val mergedMap = linkedMapOf<String, ParsedCookie>()

        if (cookieManager != null) {
            runCatching { cookieManager.flush() }
            for (url in cleanedUrls) {
                val host = extractHost(url)
                val raw = runCatching { cookieManager.getCookie(url) }.getOrNull().orEmpty()
                if (raw.isBlank()) continue
                raw.split(";").forEach { part ->
                    val trimmed = part.trim()
                    val eqIdx = trimmed.indexOf('=')
                    if (eqIdx > 0) {
                        val name = trimmed.substring(0, eqIdx).trim()
                        val value = trimmed.substring(eqIdx + 1).trim()
                        if (name.isNotEmpty() && !mergedMap.containsKey(name)) {
                            mergedMap[name] = ParsedCookie(name = name, value = value, domain = host)
                        }
                    }
                }
            }
        }

        val list = mergedMap.values.toList()
        val rawHeader = list.joinToString("; ") { "${it.name}=${it.value}" }
        val cUser = mergedMap["c_user"]?.value.orEmpty()
        val xs = mergedMap["xs"]?.value.orEmpty()

        return CookieSnapshot(
            urls = cleanedUrls,
            primaryUrl = cleanedUrls.first(),
            rawCookieHeader = rawHeader,
            cookies = list,
            cUser = cUser,
            xs = xs,
        )
    }

    /**
     * Expires cookies for a specific domain/URL by setting Max-Age=0 for each cookie name found.
     */
    @JvmStatic
    fun deleteCookiesForUrl(url: String, onComplete: ((Boolean) -> Unit)? = null) {
        val normalized = normalizeUrl(url)
        val host = extractHost(normalized)
        mainHandler.post {
            val cm = runCatching { CookieManager.getInstance() }.getOrNull()
            if (cm == null) {
                onComplete?.invoke(false)
                return@post
            }
            val raw = runCatching { cm.getCookie(normalized) }.getOrNull().orEmpty()
            val names = raw.split(";")
                .mapNotNull { part ->
                    val idx = part.indexOf('=')
                    if (idx > 0) part.substring(0, idx).trim() else null
                }
                .filter { it.isNotEmpty() }
                .distinct()

            val targetDomains = buildSet {
                add(host)
                val baseHost = host.removePrefix("m.").removePrefix("www.")
                if (baseHost.isNotBlank()) {
                    add(baseHost)
                    add(".$baseHost")
                }
            }

            names.forEach { name ->
                cm.setCookie(normalized, "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/")
                targetDomains.forEach { domain ->
                    cm.setCookie(
                        normalized,
                        "$name=; Domain=$domain; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/",
                    )
                }
            }
            cm.flush()
            onComplete?.invoke(true)
        }
    }

    /**
     * Clears ALL cookies, WebStorage (localStorage/IndexedDB), and active WebView cache/history/form data.
     */
    @JvmStatic
    fun executeClearAllData(onComplete: ((Boolean) -> Unit)? = null) {
        mainHandler.post {
            var completed = false
            fun finish(ok: Boolean) {
                if (completed) return
                completed = true
                onComplete?.invoke(ok)
            }

            // Safety timeout in case WebView CookieManager callback never fires
            mainHandler.postDelayed({ finish(true) }, 2500L)

            runCatching {
                WebStorage.getInstance().deleteAllData()
            }
            runCatching {
                activeWebViewRef?.get()?.let { wv ->
                    wv.clearCache(true)
                    wv.clearFormData()
                    wv.clearHistory()
                }
            }
            runCatching {
                val cm = CookieManager.getInstance()
                cm.removeSessionCookies(null)
                cm.removeAllCookies {
                    runCatching { cm.flush() }
                    finish(true)
                }
            }.onFailure {
                finish(false)
            }
        }
    }

    @JvmStatic
    fun runJsOnActiveWebView(jsCode: String, onResult: ((String?) -> Unit)? = null): Boolean {
        val wv = activeWebViewRef?.get() ?: return false
        mainHandler.post {
            runCatching {
                wv.evaluateJavascript(jsCode) { result -> onResult?.invoke(result) }
            }
        }
        return true
    }

    @JvmStatic
    fun reloadActiveWebView(): Boolean {
        val wv = activeWebViewRef?.get() ?: return false
        mainHandler.post {
            runCatching {
                val url = wv.url
                if (wv is de.baumann.browser.view.NinjaWebView) {
                    wv.initPreferences(url)
                    wv.reload()
                } else {
                    wv.reload()
                }
            }
        }
        return true
    }

    @JvmStatic
    fun reloadActiveWebViewWithFreshHeaders(): Boolean {
        val wv = activeWebViewRef?.get() ?: return false
        mainHandler.post {
            runCatching {
                if (wv is de.baumann.browser.view.NinjaWebView) {
                    wv.reloadWithFreshHeaders()
                } else {
                    wv.reload()
                }
            }
        }
        return true
    }

    fun normalizeUrl(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    fun extractHost(url: String): String =
        runCatching { android.net.Uri.parse(url).host.orEmpty() }.getOrDefault(url)
}
