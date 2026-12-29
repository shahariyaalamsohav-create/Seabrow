package tech.xvanturing.freeproxy.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.WeakHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/**
 * Userscript engine supporting Tampermonkey/Greasemonkey metadata blocks (`// ==UserScript==`),
 * `@match`, `@include`, `@exclude`, `@exclude-match`, `@run-at` (`document-start` / `document-end` / `document-idle`),
 * `@namespace`, `@author`, `@grant`, `@noframes`, and core GM_* / GM.* APIs.
 */
object UserscriptManager {

    private const val TAG = "UserscriptManager"
    private const val STORAGE_FILE = "userscripts.json"
    private const val GM_PREFS_PREFIX = "sra_gm_store_"

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
        encodeDefaults = true
    }

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val xhrExecutor = Executors.newCachedThreadPool()
    private val documentStartHandlers = WeakHashMap<WebView, MutableList<ScriptHandler>>()
    private val gmStoreCache = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentHashMap<String, String>>()

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val _scripts = MutableStateFlow<List<Userscript>>(emptyList())
    val scripts: StateFlow<List<Userscript>> = _scripts.asStateFlow()

    data class UserscriptLogEntry(
        val timeMs: Long,
        val level: String, // "INFO", "XHR", "OK", "ERR"
        val source: String,
        val message: String,
    )

    private const val MAX_LOG_ENTRIES = 60
    private val logLock = Any()
    private val _logs = MutableStateFlow<List<UserscriptLogEntry>>(emptyList())
    val logs: StateFlow<List<UserscriptLogEntry>> = _logs.asStateFlow()

    @JvmStatic
    fun appendLog(level: String, source: String, message: String) {
        val cleanMsg = message.take(320)
        synchronized(logLock) {
            val updated = buildList {
                add(UserscriptLogEntry(System.currentTimeMillis(), level, source.take(40), cleanMsg))
                addAll(_logs.value)
            }.take(MAX_LOG_ENTRIES)
            _logs.value = updated
        }
    }

    fun clearLogs() {
        synchronized(logLock) {
            _logs.value = emptyList()
        }
    }

    @Volatile
    private var loaded = false

    @JvmStatic
    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val file = File(context.applicationContext.filesDir, STORAGE_FILE)
            val list = if (file.exists()) {
                runCatching {
                    json.decodeFromString<List<Userscript>>(file.readText(Charsets.UTF_8))
                }.getOrElse { e ->
                    Log.e(TAG, "Failed to load userscripts: ${e.message}")
                    emptyList()
                }
            } else {
                emptyList()
            }
            _scripts.value = list
            loaded = true
        }
    }

    private fun persist(context: Context, list: List<Userscript>) {
        val file = File(context.applicationContext.filesDir, STORAGE_FILE)
        runCatching {
            file.writeText(json.encodeToString(list), Charsets.UTF_8)
        }.onFailure { e ->
            Log.e(TAG, "Failed to save userscripts: ${e.message}")
        }
        _scripts.value = list
        refreshActiveDocumentStartScripts(context)
    }

    private fun refreshActiveDocumentStartScripts(context: Context) {
        mainHandler.post {
            val active = BrowserRuntimeBridge.getActiveWebView()
            if (active != null) {
                syncDocumentStartScripts(active)
            }
            synchronized(documentStartHandlers) {
                documentStartHandlers.keys.toList().forEach { wv ->
                    if (wv !== active) {
                        runCatching { syncDocumentStartScriptsInternal(context, wv) }
                    }
                }
            }
        }
    }

    fun addOrUpdate(context: Context, script: Userscript): Userscript {
        ensureLoaded(context)
        val now = System.currentTimeMillis()
        val updated = script.copy(updatedAt = now)
        synchronized(lock) {
            val current = _scripts.value.toMutableList()
            val idx = current.indexOfFirst { it.id == updated.id }
            if (idx >= 0) {
                current[idx] = updated
            } else {
                current.add(0, updated)
            }
            persist(context, current)
        }
        return updated
    }

    fun createFromRawCode(context: Context, rawCode: String, fallbackName: String = "Untitled Script"): Userscript {
        val meta = parseMetadata(rawCode)
        val script = Userscript(
            id = UUID.randomUUID().toString(),
            name = meta.name?.takeIf { it.isNotBlank() } ?: fallbackName,
            description = meta.description,
            version = meta.version,
            matches = meta.matches.ifEmpty { listOf("*") },
            excludes = meta.excludes,
            runAt = meta.runAt,
            code = rawCode,
            enabled = true,
            updatedAt = System.currentTimeMillis(),
            namespace = meta.namespace,
            author = meta.author,
            grants = meta.grants,
            noFrames = meta.noFrames,
            rawMeta = meta.rawMeta,
        )
        return addOrUpdate(context, script)
    }

    fun setEnabled(context: Context, id: String, enabled: Boolean) {
        ensureLoaded(context)
        synchronized(lock) {
            val current = _scripts.value.map {
                if (it.id == id) it.copy(enabled = enabled, updatedAt = System.currentTimeMillis()) else it
            }
            persist(context, current)
        }
    }

    fun delete(context: Context, id: String) {
        ensureLoaded(context)
        synchronized(lock) {
            val current = _scripts.value.filterNot { it.id == id }
            persist(context, current)
        }
    }

    fun parseMetadata(rawCode: String): ParsedUserscriptMeta {
        val startMarker = "// ==UserScript=="
        val endMarker = "// ==/UserScript=="
        val startIdx = rawCode.indexOf(startMarker)
        val endIdx = rawCode.indexOf(endMarker)
        var name: String? = null
        var description = ""
        var version = "1.0"
        var namespace = ""
        var author = ""
        var noFrames = false
        val matches = mutableListOf<String>()
        val excludes = mutableListOf<String>()
        val grants = mutableListOf<String>()
        var runAt = "document-end"
        var rawMeta = ""

        if (startIdx >= 0 && endIdx > startIdx) {
            rawMeta = rawCode.substring(startIdx, endIdx + endMarker.length)
            val block = rawCode.substring(startIdx + startMarker.length, endIdx)
            val linePattern = Pattern.compile("^\\s*//\\s*@(\\S+)(?:\\s+(.*?))?\\s*$")
            block.lineSequence().forEach { line ->
                val m = linePattern.matcher(line)
                if (m.matches()) {
                    val key = m.group(1)?.lowercase().orEmpty()
                    val value = m.group(2)?.trim().orEmpty()
                    when (key) {
                        "name" -> if (name == null && value.isNotEmpty()) name = value
                        "description" -> if (description.isEmpty() && value.isNotEmpty()) description = value
                        "version" -> if (value.isNotEmpty()) version = value
                        "namespace" -> if (namespace.isEmpty() && value.isNotEmpty()) namespace = value
                        "author" -> if (author.isEmpty() && value.isNotEmpty()) author = value
                        "match", "include" -> if (value.isNotEmpty()) matches.add(value)
                        "exclude", "exclude-match" -> if (value.isNotEmpty()) excludes.add(value)
                        "grant" -> if (value.isNotEmpty()) grants.add(value)
                        "noframes" -> noFrames = true
                        "run-at" -> runAt = when (value.lowercase()) {
                            "document-start" -> "document-start"
                            "document-idle" -> "document-idle"
                            "document-body" -> "document-start"
                            else -> "document-end"
                        }
                    }
                }
            }
        }
        return ParsedUserscriptMeta(
            name = name,
            description = description,
            version = version,
            matches = matches.distinct(),
            excludes = excludes.distinct(),
            runAt = runAt,
            namespace = namespace,
            author = author,
            grants = grants.distinct(),
            noFrames = noFrames,
            rawMeta = rawMeta,
        )
    }

    fun matchesUrl(script: Userscript, url: String?): Boolean {
        if (!script.enabled || url.isNullOrBlank()) return false
        if (url == "about:blank") return false
        val patterns = script.matches.ifEmpty { listOf("*") }
        val isExcluded = script.excludes.any { matchSinglePattern(it, url) }
        if (isExcluded) return false
        return patterns.any { matchSinglePattern(it, url) }
    }

    // Converts a Tampermonkey/Chrome match or include pattern into a regex pattern string
    // usable by both Kotlin and JavaScript. Handles apex domains and subdomains cleanly.
    internal fun patternToRegexString(rawPattern: String): PatternSpec {
        val pattern = rawPattern.trim()
        if (pattern.isEmpty() || pattern == "*" || pattern == "<all_urls>") {
            return PatternSpec(".*", isRegex = false)
        }
        // Regex literal format: /.../
        if (pattern.length >= 2 && pattern.startsWith("/") && pattern.endsWith("/")) {
            return PatternSpec(pattern.substring(1, pattern.length - 1), isRegex = true)
        }

        // Standard Chrome/Tampermonkey @match format: <scheme>://<host><path>
        val matchFormat = Regex("^(\\*|https?|file|ftp)://([^/]+)(/.*)?$", RegexOption.IGNORE_CASE)
            .matchEntire(pattern)
        if (matchFormat != null) {
            val scheme = matchFormat.groupValues[1].lowercase()
            val host = matchFormat.groupValues[2]
            val path = matchFormat.groupValues[3]

            val schemeRegex = if (scheme == "*") "https?" else Regex.escape(scheme)
            val hostRegex = when {
                host == "*" -> "[^/]+"
                host.startsWith("*.") -> {
                    val apex = host.substring(2)
                    "(?:[^/]+\\.)?" + escapeWildcard(apex)
                }
                else -> escapeWildcard(host)
            }
            val pathRegex = when {
                path.isEmpty() || path == "/" -> "(?:/.*)?"
                else -> escapeWildcard(path)
            }
            return PatternSpec("^$schemeRegex://$hostRegex$pathRegex$", isRegex = false)
        }

        // General @include wildcard format
        return PatternSpec("^" + escapeWildcard(pattern) + "$", isRegex = false)
    }

    private fun escapeWildcard(input: String): String {
        val sb = StringBuilder()
        for (ch in input) {
            when (ch) {
                '*' -> sb.append(".*")
                '.', '?', '+', '(', ')', '[', ']', '{', '}', '^', '$', '|', '\\' -> {
                    sb.append('\\').append(ch)
                }
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    internal data class PatternSpec(val source: String, val isRegex: Boolean)

    internal fun matchSinglePattern(rawPattern: String, url: String): Boolean {
        val spec = patternToRegexString(rawPattern)
        return runCatching {
            val regex = if (spec.isRegex) {
                Regex(spec.source)
            } else {
                Regex(spec.source, RegexOption.IGNORE_CASE)
            }
            if (spec.isRegex) regex.containsMatchIn(url) else regex.matches(url)
        }.getOrDefault(false)
    }

    /**
     * Registers all enabled `document-start` userscripts on the given WebView via
     * `WebViewCompat.addDocumentStartJavaScript` so they execute before page scripts.
     */
    @JvmStatic
    fun syncDocumentStartScripts(webView: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        ensureLoaded(webView.context)
        syncDocumentStartScriptsInternal(webView.context, webView)
    }

    private fun syncDocumentStartScriptsInternal(context: Context, webView: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        ensureLoaded(context)
        synchronized(documentStartHandlers) {
            documentStartHandlers.remove(webView)?.forEach { handler ->
                runCatching { handler.remove() }
            }
            val startScripts = _scripts.value.filter { it.enabled && it.runAt == "document-start" }
            if (startScripts.isEmpty()) return

            val handlers = mutableListOf<ScriptHandler>()
            for (script in startScripts) {
                val js = buildWrappedScript(script, forceRun = false, includeUrlCheck = true)
                runCatching {
                    val handler = WebViewCompat.addDocumentStartJavaScript(webView, js, setOf("*"))
                    handlers.add(handler)
                }.onFailure { e ->
                    Log.w(TAG, "Failed to register document-start script '${script.name}': ${e.message}")
                }
            }
            if (handlers.isNotEmpty()) {
                documentStartHandlers[webView] = handlers
            }
        }
    }

    @JvmStatic
    fun clearWebViewHandlers(webView: WebView) {
        synchronized(documentStartHandlers) {
            documentStartHandlers.remove(webView)?.forEach { handler ->
                runCatching { handler.remove() }
            }
        }
    }

    @JvmStatic
    fun injectMatchingScripts(webView: WebView, url: String?, stage: String) {
        if (url.isNullOrBlank() || url == "about:blank") return
        val context = webView.context
        ensureLoaded(context)

        val supportsDocStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        val toRun = _scripts.value.filter { script ->
            val stageMatch = when (stage) {
                "document-start" -> !supportsDocStart && script.runAt == "document-start"
                "document-end" -> script.runAt == "document-end" || script.runAt == "document-idle"
                else -> true
            }
            stageMatch && matchesUrl(script, url)
        }
        if (toRun.isEmpty()) return

        if (!webView.settings.javaScriptEnabled) {
            Log.w(TAG, "Skipping userscripts on $url because JavaScript is disabled for this profile")
            return
        }

        for (script in toRun) {
            val wrapped = buildWrappedScript(script, forceRun = false, includeUrlCheck = false)
            webView.post {
                runCatching {
                    webView.evaluateJavascript(wrapped) { result ->
                        if (result != null && result.contains("__SRA_ERR__")) {
                            Log.e(TAG, "Userscript '${script.name}' error: $result")
                            appendLog("ERR", script.name, result.trim('"'))
                        }
                    }
                }.onFailure { e ->
                    Log.w(TAG, "Failed to inject '${script.name}': ${e.message}")
                    appendLog("ERR", script.name, "Inject failed: ${e.message}")
                }
            }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun buildWrappedScript(
        script: Userscript,
        forceRun: Boolean = false,
        includeUrlCheck: Boolean = false,
    ): String {
        val safeId = JSONObject.quote(script.id)
        val safeName = JSONObject.quote(script.name)
        val safeVersion = JSONObject.quote(script.version)
        val safeNamespace = JSONObject.quote(script.namespace)
        val safeAuthor = JSONObject.quote(script.author)
        val safeDesc = JSONObject.quote(script.description)
        val safeRunAt = JSONObject.quote(script.runAt)
        val safeRawMeta = JSONObject.quote(script.rawMeta)
        val safeMatches = JSONArray(script.matches).toString()
        val safeExcludes = JSONArray(script.excludes).toString()
        val safeGrants = JSONArray(script.grants).toString()

        val urlCheckJs = if (includeUrlCheck) {
            val matchSpecs = JSONArray()
            script.matches.ifEmpty { listOf("*") }.forEach { pat ->
                val spec = patternToRegexString(pat)
                matchSpecs.put(
                    JSONObject()
                        .put("src", spec.source)
                        .put("isRegex", spec.isRegex),
                )
            }
            val excludeSpecs = JSONArray()
            script.excludes.forEach { pat ->
                val spec = patternToRegexString(pat)
                excludeSpecs.put(
                    JSONObject()
                        .put("src", spec.source)
                        .put("isRegex", spec.isRegex),
                )
            }
            """
            var __sraMatchSpecs = $matchSpecs;
            var __sraExcludeSpecs = $excludeSpecs;
            var __sraTestList = function(list, href) {
              for (var i = 0; i < list.length; i++) {
                try {
                  var re = list[i].isRegex ? new RegExp(list[i].src) : new RegExp(list[i].src, 'i');
                  if (re.test(href)) return true;
                } catch (_) {}
              }
              return false;
            };
            var __sraHref = String(window.location && window.location.href || '');
            if (!__sraHref || __sraHref === 'about:blank') return;
            if (__sraExcludeSpecs.length > 0 && __sraTestList(__sraExcludeSpecs, __sraHref)) return;
            if (!__sraTestList(__sraMatchSpecs, __sraHref)) return;
            """.trimIndent()
        } else {
            ""
        }

        val noFramesJs = if (script.noFrames) {
            "try { if (window.top !== window.self) return; } catch (_) { return; }"
        } else {
            ""
        }

        val guardCheck = if (forceRun) {
            "var __sraShouldRun = true;"
        } else {
            """
            var __sraCurrentHref = String(window.location && window.location.href || '');
            var __sraShouldRun = (window[__sraGuardKey] !== __sraCurrentHref);
            if (__sraShouldRun) window[__sraGuardKey] = __sraCurrentHref;
            """.trimIndent()
        }

        val runnerExpr = when {
            forceRun -> "__sraExec();"
            script.runAt == "document-idle" -> """
                if (document.readyState === 'complete') {
                  __sraExec();
                } else {
                  var __sraIdleDone = false;
                  var __sraRunIdle = function() {
                    if (__sraIdleDone) return;
                    __sraIdleDone = true;
                    __sraExec();
                  };
                  window.addEventListener('load', __sraRunIdle, { once: true });
                  setTimeout(__sraRunIdle, 1500);
                }
            """.trimIndent()
            script.runAt == "document-end" -> """
                if (document.readyState === 'loading') {
                  var __sraEndDone = false;
                  var __sraRunEnd = function() {
                    if (__sraEndDone) return;
                    __sraEndDone = true;
                    __sraExec();
                  };
                  document.addEventListener('DOMContentLoaded', __sraRunEnd, { once: true });
                  setTimeout(__sraRunEnd, 1500);
                } else {
                  __sraExec();
                }
            """.trimIndent()
            else -> "__sraExec();"
        }

        // Trailing newline guarantees a `//` comment at the end of user code never comments out closing braces.
        val userCode = script.code + "\n"

        return """
            (function() {
              try {
                $noFramesJs
                $urlCheckJs
                var __sraScriptId = $safeId;
                var __sraGuardKey = '__sra_us_href_' + __sraScriptId;
                $guardCheck
                if (!__sraShouldRun) return;

                window.__sraGmCbs = window.__sraGmCbs || {};
                window.__sraGmValListeners = window.__sraGmValListeners || {};
                window.__sraGmMenuSeq = window.__sraGmMenuSeq || 1;
                window.__sraGmXhrSeq = window.__sraGmXhrSeq || 1;

                var GM_info = {
                  script: {
                    name: $safeName,
                    namespace: $safeNamespace,
                    author: $safeAuthor,
                    description: $safeDesc,
                    version: $safeVersion,
                    matches: $safeMatches,
                    excludes: $safeExcludes,
                    grant: $safeGrants,
                    'run-at': $safeRunAt,
                    runAt: $safeRunAt
                  },
                  scriptMetaStr: $safeRawMeta,
                  scriptHandler: 'Tampermonkey',
                  version: '5.0'
                };
                var unsafeWindow = window;

                var __sraNotifyListeners = function(key, oldVal, newVal, remote) {
                  var map = window.__sraGmValListeners[__sraScriptId];
                  if (!map) return;
                  Object.keys(map).forEach(function(lid) {
                    var item = map[lid];
                    if (item && item.key === key) {
                      try { item.cb(key, oldVal, newVal, !!remote); } catch (_) {}
                    }
                  });
                };

                var GM_getValue = function(k, def) {
                  try {
                    if (window.AUBrowserGM) {
                      var raw = window.AUBrowserGM.getValue(__sraScriptId, String(k));
                      if (raw === null || raw === undefined || raw === '__SRA_MISSING__') return def;
                      try { return JSON.parse(raw); } catch (_) { return raw; }
                    }
                  } catch (_) {}
                  return def;
                };
                var GM_setValue = function(k, v) {
                  try {
                    var key = String(k);
                    var oldVal = GM_getValue(key, undefined);
                    if (v === undefined) {
                      if (window.AUBrowserGM) {
                        window.AUBrowserGM.deleteValue(__sraScriptId, key);
                      }
                      __sraNotifyListeners(key, oldVal, undefined, false);
                      return;
                    }
                    var serialized = JSON.stringify(v);
                    if (serialized === undefined) {
                      serialized = 'null';
                    }
                    if (window.AUBrowserGM) {
                      window.AUBrowserGM.setValue(__sraScriptId, key, serialized);
                    }
                    __sraNotifyListeners(key, oldVal, v, false);
                  } catch (_) {}
                };
                var GM_deleteValue = function(k) {
                  try {
                    var key = String(k);
                    var oldVal = GM_getValue(key, undefined);
                    if (window.AUBrowserGM) {
                      window.AUBrowserGM.deleteValue(__sraScriptId, key);
                    }
                    __sraNotifyListeners(key, oldVal, undefined, false);
                  } catch (_) {}
                };
                var GM_listValues = function() {
                  try {
                    if (window.AUBrowserGM) {
                      return JSON.parse(window.AUBrowserGM.listValues(__sraScriptId));
                    }
                  } catch (_) {}
                  return [];
                };
                var GM_addValueChangeListener = function(key, cb) {
                  if (typeof cb !== 'function') return 0;
                  var id = window.__sraGmMenuSeq++;
                  if (!window.__sraGmValListeners[__sraScriptId]) {
                    window.__sraGmValListeners[__sraScriptId] = {};
                  }
                  window.__sraGmValListeners[__sraScriptId][id] = { key: String(key), cb: cb };
                  return id;
                };
                var GM_removeValueChangeListener = function(id) {
                  if (window.__sraGmValListeners[__sraScriptId]) {
                    delete window.__sraGmValListeners[__sraScriptId][id];
                  }
                };
                var GM_addStyle = function(css) {
                  try {
                    var style = document.createElement('style');
                    style.setAttribute('data-userscript', __sraScriptId);
                    style.textContent = String(css || '');
                    var append = function() {
                      var parent = document.head || document.documentElement || document.body;
                      if (parent) parent.appendChild(style);
                    };
                    if (document.head || document.documentElement) {
                      append();
                    } else {
                      document.addEventListener('DOMContentLoaded', append, { once: true });
                    }
                    return style;
                  } catch (_) { return null; }
                };
                var GM_setClipboard = function(text) {
                  try {
                    if (window.AUBrowserGM) {
                      window.AUBrowserGM.setClipboard(String(text));
                    } else if (navigator.clipboard && navigator.clipboard.writeText) {
                      navigator.clipboard.writeText(String(text)).catch(function(){});
                    }
                  } catch (_) {}
                };
                var GM_getCookies = function(targetUrl) {
                  try {
                    if (window.AUBrowserGM && window.AUBrowserGM.getCookies) {
                      var rawJson = window.AUBrowserGM.getCookies(String(targetUrl || location.href || ''));
                      return JSON.parse(rawJson || '{}');
                    }
                  } catch (_) {}
                  return { ok: false, cookie: document.cookie || '', count: 0, cookies: [] };
                };
                var GM_copyCookies = function(targetUrl) {
                  try {
                    if (window.AUBrowserGM && window.AUBrowserGM.copyCookies) {
                      var rawJson = window.AUBrowserGM.copyCookies(String(targetUrl || location.href || ''));
                      return JSON.parse(rawJson || '{}');
                    }
                    var fallback = String(document.cookie || '');
                    if (fallback) GM_setClipboard(fallback);
                    return { ok: !!fallback, cookie: fallback, count: fallback ? fallback.split(';').length : 0, cookies: [] };
                  } catch (_) {}
                  return { ok: false, cookie: '', count: 0, cookies: [] };
                };
                var GM_cookie = {
                  list: function(details, callback) {
                    var res = GM_getCookies((details && details.url) ? details.url : location.href);
                    var list = (res && Array.isArray(res.cookies)) ? res.cookies : [];
                    if (details && details.name) {
                      list = list.filter(function(c) { return c.name === details.name; });
                    }
                    if (typeof callback === 'function') {
                      try { callback(list, res && res.ok ? null : 'Failed to read cookies'); } catch (_) {}
                    }
                    return Promise.resolve(list);
                  }
                };
                var GM_notification = function(arg1, title, image, onClick) {
                  try {
                    var msg = (typeof arg1 === 'object' && arg1 !== null) ? (arg1.text || arg1.title || '') : String(arg1 || '');
                    var t = (typeof arg1 === 'object' && arg1 !== null) ? (arg1.title || '') : String(title || '');
                    if (window.AUBrowserGM && window.AUBrowserGM.showNotification) {
                      window.AUBrowserGM.showNotification(t, msg);
                    }
                  } catch (_) {}
                };
                var GM_openInTab = function(url) {
                  try { return window.open(String(url), '_blank'); } catch (_) { return null; }
                };
                var GM_registerMenuCommand = function() { return window.__sraGmMenuSeq++; };
                var GM_unregisterMenuCommand = function() {};
                var GM_getResourceText = function() { return ''; };
                var GM_getResourceURL = function() { return ''; };
                var GM_xmlhttpRequest = function(details) {
                  if (!details || !details.url) return { abort: function() {} };
                  var reqId = 'xhr_' + (window.__sraGmXhrSeq++);
                  var aborted = false;
                  var bodyData = null;
                  var inferredContentType = null;
                  if (details.data !== undefined && details.data !== null) {
                    if (typeof URLSearchParams !== 'undefined' && details.data instanceof URLSearchParams) {
                      bodyData = details.data.toString();
                      inferredContentType = 'application/x-www-form-urlencoded; charset=UTF-8';
                    } else if (typeof FormData !== 'undefined' && details.data instanceof FormData) {
                      var __sraParts = [];
                      details.data.forEach(function(v, k) {
                        __sraParts.push(encodeURIComponent(k) + '=' + encodeURIComponent(String(v)));
                      });
                      bodyData = __sraParts.join('&');
                      inferredContentType = 'application/x-www-form-urlencoded; charset=UTF-8';
                    } else if (typeof details.data === 'object') {
                      bodyData = JSON.stringify(details.data);
                      inferredContentType = 'application/json; charset=utf-8';
                    } else {
                      bodyData = String(details.data);
                    }
                  }
                  var reqHeaders = Object.assign({}, details.headers || {});
                  var hasCt = false;
                  Object.keys(reqHeaders).forEach(function(hk) {
                    if (hk.toLowerCase() === 'content-type') hasCt = true;
                  });
                  if (!hasCt && inferredContentType) {
                    reqHeaders['Content-Type'] = inferredContentType;
                  }
                  window.__sraGmCbs[reqId] = function(eventType, resp) {
                    if (aborted) return;
                    if (!resp) resp = { status: 0, statusText: 'Empty response', responseText: '' };
                    resp.readyState = 4;
                    resp.context = details.context;
                    resp.finalUrl = resp.finalUrl || String(details.url);
                    resp.responseHeaders = resp.responseHeaders || '';
                    if (resp.responseType === 'json' && typeof resp.responseText === 'string') {
                      try { resp.response = JSON.parse(resp.responseText); resp.responseJSON = resp.response; } catch (_) { resp.response = null; resp.responseJSON = null; }
                    } else {
                      resp.response = resp.responseText;
                      if (typeof resp.responseText === 'string' && (resp.responseText.trim().charAt(0) === '{' || resp.responseText.trim().charAt(0) === '[')) {
                        try { resp.responseJSON = JSON.parse(resp.responseText); } catch (_) {}
                      }
                    }
                    if (eventType === 'load' && typeof details.onload === 'function') {
                      try { details.onload(resp); } catch (e) { console.error('[GM_xhr onload error]', e); }
                    } else if (eventType === 'error' && typeof details.onerror === 'function') {
                      try { details.onerror(resp); } catch (e) { console.error('[GM_xhr onerror error]', e); }
                    } else if (eventType === 'timeout' && typeof details.ontimeout === 'function') {
                      try { details.ontimeout(resp); } catch (e) { console.error('[GM_xhr ontimeout error]', e); }
                    }
                    if (typeof details.onreadystatechange === 'function') {
                      try { details.onreadystatechange(resp); } catch (_) {}
                    }
                    if (typeof details.onloadend === 'function') {
                      try { details.onloadend(resp); } catch (_) {}
                    }
                    delete window.__sraGmCbs[reqId];
                  };
                  try {
                    var __sraIsTop = true;
                    try { __sraIsTop = (window.top === window.self); } catch (_) { __sraIsTop = false; }
                    if (__sraIsTop && window.AUBrowserGM && window.AUBrowserGM.xhr) {
                      var payload = JSON.stringify({
                        url: String(details.url),
                        method: String(details.method || 'GET').toUpperCase(),
                        headers: reqHeaders,
                        data: bodyData,
                        timeout: Number(details.timeout || 20000),
                        responseType: String(details.responseType || 'text'),
                        scriptName: $safeName
                      });
                      window.AUBrowserGM.xhr(reqId, payload);
                    } else {
                      var m = String(details.method || 'GET').toUpperCase();
                      fetch(details.url, {
                        method: m,
                        headers: reqHeaders,
                        body: (m !== 'GET' && m !== 'HEAD') ? bodyData : undefined
                      }).then(function(r) {
                        return r.text().then(function(txt) {
                          window.__sraGmCbs[reqId] && window.__sraGmCbs[reqId]('load', {
                            status: r.status,
                            statusText: r.statusText,
                            responseText: txt,
                            responseType: details.responseType || 'text',
                            finalUrl: r.url
                          });
                        });
                      }).catch(function(err) {
                        window.__sraGmCbs[reqId] && window.__sraGmCbs[reqId]('error', {
                          status: 0,
                          statusText: String(err),
                          responseText: ''
                        });
                      });
                    }
                  } catch (e) {
                    if (window.__sraGmCbs[reqId]) {
                      window.__sraGmCbs[reqId]('error', { status: 0, statusText: String(e), responseText: '' });
                    }
                  }
                  return { abort: function() { aborted = true; delete window.__sraGmCbs[reqId]; } };
                };
                var GM_log = function() {
                  try {
                    var __sraParts = [].slice.call(arguments).map(function(a) {
                      try { return typeof a === 'object' ? JSON.stringify(a) : String(a); } catch (_) { return String(a); }
                    });
                    console.log('[Userscript:' + $safeName + '] ' + __sraParts.join(' '));
                    if (window.AUBrowserGM && window.AUBrowserGM.log) {
                      window.AUBrowserGM.log($safeName, 'INFO', __sraParts.join(' '));
                    }
                  } catch (_) {}
                };
                var GM = {
                  info: GM_info,
                  getValue: function(k, d) { return Promise.resolve(GM_getValue(k, d)); },
                  setValue: function(k, v) { GM_setValue(k, v); return Promise.resolve(); },
                  deleteValue: function(k) { GM_deleteValue(k); return Promise.resolve(); },
                  listValues: function() { return Promise.resolve(GM_listValues()); },
                  addStyle: function(c) { return Promise.resolve(GM_addStyle(c)); },
                  setClipboard: function(t) { GM_setClipboard(t); return Promise.resolve(); },
                  getCookies: function(u) { return Promise.resolve(GM_getCookies(u)); },
                  copyCookies: function(u) { return Promise.resolve(GM_copyCookies(u)); },
                  cookie: GM_cookie,
                  notification: function(a, b, c, d) { GM_notification(a, b, c, d); return Promise.resolve(); },
                  openInTab: function(u) { return GM_openInTab(u); },
                  registerMenuCommand: function(n, f) { return GM_registerMenuCommand(n, f); },
                  getResourceText: function(n) { return Promise.resolve(GM_getResourceText(n)); },
                  getResourceUrl: function(n) { return Promise.resolve(GM_getResourceURL(n)); },
                  xmlHttpRequest: function(d) {
                    var handle;
                    var p = new Promise(function(resolve, reject) {
                      var wrappedDetails = Object.assign({}, d, {
                        onload: function(resp) {
                          if (d && typeof d.onload === 'function') d.onload(resp);
                          resolve(resp);
                        },
                        onerror: function(err) {
                          if (d && typeof d.onerror === 'function') d.onerror(err);
                          reject(err);
                        },
                        ontimeout: function(err) {
                          if (d && typeof d.ontimeout === 'function') d.ontimeout(err);
                          reject(err);
                        }
                      });
                      handle = GM_xmlhttpRequest(wrappedDetails);
                    });
                    p.abort = function() { if (handle && handle.abort) handle.abort(); };
                    return p;
                  }
                };

                var __sraExec = function() {
                  try {
                    if (window.AUBrowserGM && window.AUBrowserGM.log) {
                      var __sraIsTopLog = true;
                      try { __sraIsTopLog = (window.top === window.self); } catch (_) { __sraIsTopLog = false; }
                      if (__sraIsTopLog) {
                        window.AUBrowserGM.log($safeName, 'INFO', 'Run (' + $safeRunAt + ') ' + String(location.href || '').slice(0, 120));
                      }
                    }
                    $userCode
                  } catch (__sraInnerErr) {
                    console.error('[Userscript Error: ' + $safeName + ']', __sraInnerErr);
                    if (window.AUBrowserGM && window.AUBrowserGM.log) {
                      window.AUBrowserGM.log($safeName, 'ERR', String(__sraInnerErr));
                    }
                    return '__SRA_ERR__:' + String(__sraInnerErr);
                  }
                };
                $runnerExpr
              } catch (__sraErr) {
                console.error('[Userscript Error: ' + $safeName + ']', __sraErr);
                if (window.AUBrowserGM && window.AUBrowserGM.log) {
                  window.AUBrowserGM.log($safeName, 'ERR', String(__sraErr));
                }
                return '__SRA_ERR__:' + String(__sraErr);
              }
            })();
        """.trimIndent()
    }

    /**
     * JS bridge exposed as `window.AUBrowserGM` for persistent userscript storage,
     * clipboard access, notifications, and cross-origin `GM_xmlhttpRequest`.
     */
    class JsBridge(private val webView: WebView) {
        private val appContext = webView.context.applicationContext
        private val webViewRef = WeakReference(webView)

        private fun cacheFor(scriptId: String): java.util.concurrent.ConcurrentHashMap<String, String> {
            return gmStoreCache.getOrPut(scriptId) {
                val map = java.util.concurrent.ConcurrentHashMap<String, String>()
                prefsFor(scriptId).all.forEach { (k, v) ->
                    if (v is String) map[k] = v
                }
                map
            }
        }

        private fun prefsFor(scriptId: String) =
            appContext.getSharedPreferences(GM_PREFS_PREFIX + scriptId.hashCode(), Context.MODE_PRIVATE)

        @JavascriptInterface
        fun getValue(scriptId: String, key: String): String {
            return cacheFor(scriptId)[key] ?: "__SRA_MISSING__"
        }

        @JavascriptInterface
        fun setValue(scriptId: String, key: String, jsonValue: String) {
            cacheFor(scriptId)[key] = jsonValue
            // Commit synchronously so values survive immediate page navigations or reloads.
            prefsFor(scriptId).edit().putString(key, jsonValue).commit()
        }

        @JavascriptInterface
        fun deleteValue(scriptId: String, key: String) {
            cacheFor(scriptId).remove(key)
            prefsFor(scriptId).edit().remove(key).commit()
        }

        @JavascriptInterface
        fun listValues(scriptId: String): String {
            val keys = cacheFor(scriptId).keys.toList()
            return JSONArray(keys).toString()
        }

        @JavascriptInterface
        fun setClipboard(text: String) {
            mainHandler.post {
                runCatching {
                    val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Userscript", text))
                }
            }
        }

        @JavascriptInterface
        fun getCookies(targetUrl: String?): String {
            val resolvedUrl = targetUrl?.trim()?.takeIf { it.isNotEmpty() }
                ?: BrowserRuntimeBridge.getActiveUrl(appContext)
            val snap = BrowserRuntimeBridge.readCookiesForUrls(listOf(resolvedUrl))
            val arr = JSONArray()
            snap.cookies.forEach { c ->
                arr.put(
                    JSONObject()
                        .put("name", c.name)
                        .put("value", c.value)
                        .put("domain", c.domain),
                )
            }
            return JSONObject()
                .put("ok", true)
                .put("url", snap.primaryUrl)
                .put("cookie", snap.rawCookieHeader)
                .put("c_user", snap.cUser)
                .put("xs", snap.xs)
                .put("count", snap.cookies.size)
                .put("cookies", arr)
                .toString()
        }

        @JavascriptInterface
        fun copyCookies(targetUrl: String?): String {
            val resolvedUrl = targetUrl?.trim()?.takeIf { it.isNotEmpty() }
                ?: BrowserRuntimeBridge.getActiveUrl(appContext)
            val snap = BrowserRuntimeBridge.readCookiesForUrls(listOf(resolvedUrl))
            val raw = snap.rawCookieHeader
            if (raw.isNotBlank()) {
                mainHandler.post {
                    runCatching {
                        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("cookies", raw))
                        Toast.makeText(
                            appContext,
                            "Copied ${snap.cookies.size} cookie(s) from ${BrowserRuntimeBridge.extractHost(resolvedUrl)}",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
                appendLog("OK", "Cookies", "Copied ${snap.cookies.size} cookie(s) (${BrowserRuntimeBridge.extractHost(resolvedUrl)})")
            } else {
                mainHandler.post {
                    runCatching {
                        Toast.makeText(appContext, "No cookies to copy", Toast.LENGTH_SHORT).show()
                    }
                }
                appendLog("INFO", "Cookies", "No cookies found for ${BrowserRuntimeBridge.extractHost(resolvedUrl)}")
            }
            val arr = JSONArray()
            snap.cookies.forEach { c ->
                arr.put(
                    JSONObject()
                        .put("name", c.name)
                        .put("value", c.value)
                        .put("domain", c.domain),
                )
            }
            return JSONObject()
                .put("ok", raw.isNotBlank())
                .put("url", snap.primaryUrl)
                .put("cookie", raw)
                .put("c_user", snap.cUser)
                .put("xs", snap.xs)
                .put("count", snap.cookies.size)
                .put("cookies", arr)
                .toString()
        }

        @JavascriptInterface
        fun showNotification(title: String, message: String) {
            val text = listOf(title, message).filter { it.isNotBlank() }.joinToString(": ")
            if (text.isBlank()) return
            mainHandler.post {
                runCatching {
                    Toast.makeText(appContext, text, Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun log(scriptName: String, level: String, message: String) {
            appendLog(level.uppercase(), scriptName.ifBlank { "Script" }, message)
        }

        @JavascriptInterface
        fun xhr(reqId: String, payloadJson: String) {
            xhrExecutor.execute {
                val respObj = JSONObject()
                var eventType = "error"
                var scriptSource = "GM_xhr"
                try {
                    val payload = JSONObject(payloadJson)
                    scriptSource = payload.optString("scriptName", "GM_xhr").ifBlank { "GM_xhr" }
                    val targetUrl = payload.optString("url", "").trim()
                    if (!targetUrl.startsWith("http://", ignoreCase = true) &&
                        !targetUrl.startsWith("https://", ignoreCase = true)
                    ) {
                        respObj.put("status", 0)
                        respObj.put("statusText", "Unsupported URL scheme")
                        respObj.put("responseText", "")
                        appendLog("ERR", scriptSource, "Blocked URL: $targetUrl")
                    } else {
                        val method = payload.optString("method", "GET").uppercase()
                        val data = if (payload.isNull("data")) null else payload.optString("data")
                        val responseType = payload.optString("responseType", "text")
                        val timeoutMs = payload.optLong("timeout", 20000L).coerceIn(1000L, 60000L)

                        val isFirebaseUrl = targetUrl.contains("firebaseio.com", ignoreCase = true) ||
                            targetUrl.contains("firebasedatabase.app", ignoreCase = true)
                        val trimmedData = data?.trim().orEmpty()
                        var contentType = when {
                            isFirebaseUrl -> "application/json; charset=utf-8"
                            trimmedData.startsWith("{") || trimmedData.startsWith("[") -> "application/json; charset=utf-8"
                            else -> "text/plain; charset=utf-8"
                        }
                        val headersJson = payload.optJSONObject("headers")
                        val requestBuilder = Request.Builder().url(targetUrl)
                        if (headersJson != null) {
                            val keys = headersJson.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                val v = headersJson.optString(k, "")
                                val lower = k.lowercase()
                                if (lower == "content-length" || lower == "host") {
                                    continue
                                }
                                if (lower == "content-type" && v.isNotBlank()) {
                                    contentType = v
                                }
                                if (v.isNotEmpty()) {
                                    requestBuilder.header(k, v)
                                }
                            }
                        }

                        val body = when (method) {
                            "GET", "HEAD" -> null
                            else -> (data ?: "").toRequestBody(contentType.toMediaTypeOrNull())
                        }
                        requestBuilder.method(method, body)

                        val client = if (timeoutMs != 30000L) {
                            okHttpClient.newBuilder()
                                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                                .build()
                        } else {
                            okHttpClient
                        }

                        client.newCall(requestBuilder.build()).execute().use { response ->
                            val respHeaders = StringBuilder()
                            for ((name, value) in response.headers) {
                                respHeaders.append(name).append(": ").append(value).append("\r\n")
                            }
                            val bodyStr = response.body?.string().orEmpty()
                            respObj.put("status", response.code)
                            respObj.put("statusText", response.message)
                            respObj.put("responseText", bodyStr)
                            respObj.put("responseHeaders", respHeaders.toString())
                            respObj.put("responseType", responseType)
                            respObj.put("finalUrl", response.request.url.toString())
                            eventType = "load"
                            val logLevel = if (response.code in 200..299) "OK" else "ERR"
                            val shortUrl = if (targetUrl.length > 75) targetUrl.take(75) + "…" else targetUrl
                            val snippet = if (response.code in 200..299) "" else " (${bodyStr.take(80)})"
                            appendLog(logLevel, scriptSource, "$method $shortUrl -> HTTP ${response.code}$snippet")
                            Log.d(TAG, "GM_xhr $method $targetUrl -> HTTP ${response.code}")
                        }
                    }
                } catch (e: java.net.SocketTimeoutException) {
                    eventType = "timeout"
                    respObj.put("status", 0)
                    respObj.put("statusText", e.message ?: "Timeout")
                    respObj.put("responseText", "")
                    appendLog("ERR", scriptSource, "GM_xhr timeout: ${e.message}")
                    Log.w(TAG, "GM_xhr timeout: ${e.message}")
                } catch (e: Exception) {
                    eventType = "error"
                    respObj.put("status", 0)
                    respObj.put("statusText", e.message ?: "Request failed")
                    respObj.put("responseText", "")
                    appendLog("ERR", scriptSource, "GM_xhr error: ${e.message}")
                    Log.w(TAG, "GM_xhr error: ${e.message}")
                }

                val safeReqId = JSONObject.quote(reqId)
                val safeEvent = JSONObject.quote(eventType)
                val safeRespJson = respObj.toString()
                    .replace("\u2028", "\\u2028")
                    .replace("\u2029", "\\u2029")
                val callbackJs =
                    "(function(){try{var f=window.__sraGmCbs&&window.__sraGmCbs[$safeReqId];if(f)f($safeEvent,$safeRespJson);}catch(_){}})();"
                mainHandler.post {
                    webViewRef.get()?.evaluateJavascript(callbackJs, null)
                }
            }
        }
    }
}
