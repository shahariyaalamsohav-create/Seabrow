package tech.xvanturing.freeproxy.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.regex.Pattern

/**
 * Full Userscript engine supporting Tampermonkey/Greasemonkey metadata blocks (`// ==UserScript==`),
 * `@match`, `@include`, `@exclude`, `@run-at` (`document-start` / `document-end` / `document-idle`),
 * and core GM_* APIs backed by SharedPreferences and Android Clipboard.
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
    private val _scripts = MutableStateFlow<List<Userscript>>(emptyList())
    val scripts: StateFlow<List<Userscript>> = _scripts.asStateFlow()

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
        val matches = mutableListOf<String>()
        val excludes = mutableListOf<String>()
        var runAt = "document-end"

        if (startIdx >= 0 && endIdx > startIdx) {
            val block = rawCode.substring(startIdx + startMarker.length, endIdx)
            val linePattern = Pattern.compile("^\\s*//\\s*@(\\S+)\\s+(.*?)\\s*$")
            block.lineSequence().forEach { line ->
                val m = linePattern.matcher(line)
                if (m.matches()) {
                    val key = m.group(1)?.lowercase().orEmpty()
                    val value = m.group(2)?.trim().orEmpty()
                    when (key) {
                        "name" -> if (name == null) name = value
                        "description" -> if (description.isEmpty()) description = value
                        "version" -> version = value
                        "match", "include" -> if (value.isNotEmpty()) matches.add(value)
                        "exclude" -> if (value.isNotEmpty()) excludes.add(value)
                        "run-at" -> runAt = when (value.lowercase()) {
                            "document-start" -> "document-start"
                            "document-idle" -> "document-idle"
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

    internal fun matchSinglePattern(rawPattern: String, url: String): Boolean {
        val pattern = rawPattern.trim()
        if (pattern.isEmpty() || pattern == "*" || pattern == "<all_urls>") return true
        // Regex pattern format: /.../
        if (pattern.length >= 2 && pattern.startsWith("/") && pattern.endsWith("/")) {
            return runCatching {
                Regex(pattern.substring(1, pattern.length - 1)).containsMatchIn(url)
            }.getOrDefault(false)
        }
        // Standard wildcard pattern (*://*.facebook.com/*)
        val regexSb = StringBuilder("^")
        for (ch in pattern) {
            when (ch) {
                '*' -> regexSb.append(".*")
                '.', '?', '+', '(', ')', '[', ']', '{', '}', '^', '$', '|', '\\' -> {
                    regexSb.append('\\').append(ch)
                }
                else -> regexSb.append(ch)
            }
        }
        regexSb.append('$')
        return runCatching {
            Regex(regexSb.toString(), RegexOption.IGNORE_CASE).matches(url)
        }.getOrDefault(false)
    }

    @JvmStatic
    fun injectMatchingScripts(webView: WebView, url: String?, stage: String) {
        if (url.isNullOrBlank() || url == "about:blank") return
        val context = webView.context
        ensureLoaded(context)
        val toRun = _scripts.value.filter { script ->
            val stageMatch = when (stage) {
                "document-start" -> script.runAt == "document-start"
                "document-end" -> script.runAt == "document-end" || script.runAt == "document-idle"
                else -> true
            }
            stageMatch && matchesUrl(script, url)
        }
        if (toRun.isEmpty()) return

        for (script in toRun) {
            val wrapped = buildWrappedScript(script)
            webView.post {
                runCatching {
                    webView.evaluateJavascript(wrapped, null)
                }.onFailure { e ->
                    Log.w(TAG, "Failed to inject '${script.name}': ${e.message}")
                }
            }
        }
    }

    @JvmStatic
    fun buildWrappedScript(script: Userscript): String {
        val safeId = JSONObject.quote(script.id)
        val safeName = JSONObject.quote(script.name)
        val safeVersion = JSONObject.quote(script.version)
        val safeMatches = JSONArray(script.matches).toString()

        return """
            (function() {
              try {
                var __sraScriptId = $safeId;
                var __sraGuardKey = '__sra_us_ran_' + __sraScriptId;
                var GM_info = {
                  script: { name: $safeName, version: $safeVersion, matches: $safeMatches },
                  scriptHandler: 'SRA Browser Userscripts',
                  version: '1.0'
                };
                var unsafeWindow = window;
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
                    if (window.AUBrowserGM) {
                      window.AUBrowserGM.setValue(__sraScriptId, String(k), JSON.stringify(v));
                    }
                  } catch (_) {}
                };
                var GM_deleteValue = function(k) {
                  try {
                    if (window.AUBrowserGM) {
                      window.AUBrowserGM.deleteValue(__sraScriptId, String(k));
                    }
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
                var GM_setClipboard = function(text) {
                  try {
                    if (window.AUBrowserGM) {
                      window.AUBrowserGM.setClipboard(String(text));
                    }
                  } catch (_) {}
                };
                var GM_log = function() {
                  try { console.log.apply(console, ['[Userscript:' + $safeName + ']'].concat([].slice.call(arguments))); } catch (_) {}
                };
                var GM = {
                  info: GM_info,
                  getValue: function(k, d) { return Promise.resolve(GM_getValue(k, d)); },
                  setValue: function(k, v) { GM_setValue(k, v); return Promise.resolve(); },
                  deleteValue: function(k) { GM_deleteValue(k); return Promise.resolve(); },
                  listValues: function() { return Promise.resolve(GM_listValues()); },
                  setClipboard: function(t) { GM_setClipboard(t); }
                };
                if (!window[__sraGuardKey]) {
                  window[__sraGuardKey] = true;
                  ${script.code}
                }
              } catch (__sraErr) {
                console.error('[Userscript Error: ' + $safeName + ']', __sraErr);
              }
            })();
        """.trimIndent()
    }

    /**
     * JS bridge exposed as `window.AUBrowserGM` for persistent userscript storage & clipboard access.
     */
    class JsBridge(private val context: Context) {
        private val appContext = context.applicationContext
        private val mainHandler = Handler(Looper.getMainLooper())

        private fun prefsFor(scriptId: String) =
            appContext.getSharedPreferences(GM_PREFS_PREFIX + scriptId.hashCode(), Context.MODE_PRIVATE)

        @JavascriptInterface
        fun getValue(scriptId: String, key: String): String {
            return prefsFor(scriptId).getString(key, "__SRA_MISSING__") ?: "__SRA_MISSING__"
        }

        @JavascriptInterface
        fun setValue(scriptId: String, key: String, jsonValue: String) {
            prefsFor(scriptId).edit().putString(key, jsonValue).apply()
        }

        @JavascriptInterface
        fun deleteValue(scriptId: String, key: String) {
            prefsFor(scriptId).edit().remove(key).apply()
        }

        @JavascriptInterface
        fun listValues(scriptId: String): String {
            val keys = prefsFor(scriptId).all.keys.toList()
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
    }
}
