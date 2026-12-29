package tech.xvanturing.freeproxy.browser

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

data class WebsiteLanguage(
    val code: String,
    val name: String,
    val nativeName: String,
    val acceptLanguage: String,
    val jsLanguages: List<String>,
)

/**
 * Controls ONLY the website language sent via HTTP `Accept-Language` headers and JS
 * `navigator.language` / `navigator.languages`, leaving the Android app UI language untouched.
 */
object WebsiteLanguageManager {

    private const val PREF_NAME = "sra_website_language_prefs"
    private const val KEY_SELECTED_CODE = "selected_website_language_code"

    const val CODE_SYSTEM = "system"

    val LANGUAGES: List<WebsiteLanguage> = listOf(
        WebsiteLanguage(CODE_SYSTEM, "System Default", "Device default (no override)", "", emptyList()),
        WebsiteLanguage("en-US", "English (US)", "English (United States)", "en-US,en;q=0.9", listOf("en-US", "en")),
        WebsiteLanguage("en-GB", "English (UK)", "English (United Kingdom)", "en-GB,en;q=0.9", listOf("en-GB", "en")),
        WebsiteLanguage("bn-BD", "Bengali", "বাংলা (Bengali)", "bn-BD,bn;q=0.9,en-US;q=0.8,en;q=0.7", listOf("bn-BD", "bn", "en-US", "en")),
        WebsiteLanguage("bn-IN", "Bengali (India)", "বাংলা (ভারত)", "bn-IN,bn;q=0.9,en-US;q=0.8,en;q=0.7", listOf("bn-IN", "bn", "en-US", "en")),
        WebsiteLanguage("hi-IN", "Hindi", "हिन्दी (Hindi)", "hi-IN,hi;q=0.9,en-US;q=0.8,en;q=0.7", listOf("hi-IN", "hi", "en-US", "en")),
        WebsiteLanguage("ar-SA", "Arabic", "العربية (Arabic)", "ar-SA,ar;q=0.9,en-US;q=0.8,en;q=0.7", listOf("ar-SA", "ar", "en-US", "en")),
        WebsiteLanguage("ur-PK", "Urdu", "اردو (Urdu)", "ur-PK,ur;q=0.9,en-US;q=0.8,en;q=0.7", listOf("ur-PK", "ur", "en-US", "en")),
        WebsiteLanguage("zh-CN", "Chinese (Simplified)", "简体中文", "zh-CN,zh;q=0.9,en-US;q=0.8,en;q=0.7", listOf("zh-CN", "zh", "en-US", "en")),
        WebsiteLanguage("zh-TW", "Chinese (Traditional)", "繁體中文", "zh-TW,zh;q=0.9,en-US;q=0.8,en;q=0.7", listOf("zh-TW", "zh", "en-US", "en")),
        WebsiteLanguage("es-ES", "Spanish", "Español", "es-ES,es;q=0.9,en-US;q=0.8,en;q=0.7", listOf("es-ES", "es", "en-US", "en")),
        WebsiteLanguage("es-MX", "Spanish (Latin America)", "Español (Latinoamérica)", "es-MX,es-419;q=0.9,es;q=0.8,en;q=0.7", listOf("es-MX", "es-419", "es", "en")),
        WebsiteLanguage("fr-FR", "French", "Français", "fr-FR,fr;q=0.9,en-US;q=0.8,en;q=0.7", listOf("fr-FR", "fr", "en-US", "en")),
        WebsiteLanguage("pt-BR", "Portuguese (Brazil)", "Português (Brasil)", "pt-BR,pt;q=0.9,en-US;q=0.8,en;q=0.7", listOf("pt-BR", "pt", "en-US", "en")),
        WebsiteLanguage("pt-PT", "Portuguese (Portugal)", "Português (Portugal)", "pt-PT,pt;q=0.9,en-US;q=0.8,en;q=0.7", listOf("pt-PT", "pt", "en-US", "en")),
        WebsiteLanguage("ru-RU", "Russian", "Русский", "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7", listOf("ru-RU", "ru", "en-US", "en")),
        WebsiteLanguage("de-DE", "German", "Deutsch", "de-DE,de;q=0.9,en-US;q=0.8,en;q=0.7", listOf("de-DE", "de", "en-US", "en")),
        WebsiteLanguage("ja-JP", "Japanese", "日本語", "ja-JP,ja;q=0.9,en-US;q=0.8,en;q=0.7", listOf("ja-JP", "ja", "en-US", "en")),
        WebsiteLanguage("ko-KR", "Korean", "한국어", "ko-KR,ko;q=0.9,en-US;q=0.8,en;q=0.7", listOf("ko-KR", "ko", "en-US", "en")),
        WebsiteLanguage("id-ID", "Indonesian", "Bahasa Indonesia", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7", listOf("id-ID", "id", "en-US", "en")),
        WebsiteLanguage("ms-MY", "Malay", "Bahasa Melayu", "ms-MY,ms;q=0.9,en-US;q=0.8,en;q=0.7", listOf("ms-MY", "ms", "en-US", "en")),
        WebsiteLanguage("th-TH", "Thai", "ไทย (Thai)", "th-TH,th;q=0.9,en-US;q=0.8,en;q=0.7", listOf("th-TH", "th", "en-US", "en")),
        WebsiteLanguage("vi-VN", "Vietnamese", "Tiếng Việt", "vi-VN,vi;q=0.9,en-US;q=0.8,en;q=0.7", listOf("vi-VN", "vi", "en-US", "en")),
        WebsiteLanguage("tr-TR", "Turkish", "Türkçe", "tr-TR,tr;q=0.9,en-US;q=0.8,en;q=0.7", listOf("tr-TR", "tr", "en-US", "en")),
        WebsiteLanguage("fa-IR", "Persian", "فارسی (Persian)", "fa-IR,fa;q=0.9,en-US;q=0.8,en;q=0.7", listOf("fa-IR", "fa", "en-US", "en")),
        WebsiteLanguage("it-IT", "Italian", "Italiano", "it-IT,it;q=0.9,en-US;q=0.8,en;q=0.7", listOf("it-IT", "it", "en-US", "en")),
        WebsiteLanguage("nl-NL", "Dutch", "Nederlands", "nl-NL,nl;q=0.9,en-US;q=0.8,en;q=0.7", listOf("nl-NL", "nl", "en-US", "en")),
        WebsiteLanguage("pl-PL", "Polish", "Polski", "pl-PL,pl;q=0.9,en-US;q=0.8,en;q=0.7", listOf("pl-PL", "pl", "en-US", "en")),
        WebsiteLanguage("uk-UA", "Ukrainian", "Українська", "uk-UA,uk;q=0.9,en-US;q=0.8,en;q=0.7", listOf("uk-UA", "uk", "en-US", "en")),
        WebsiteLanguage("fil-PH", "Filipino / Tagalog", "Filipino", "fil-PH,tl;q=0.9,en-US;q=0.8,en;q=0.7", listOf("fil-PH", "tl", "en-US", "en")),
        WebsiteLanguage("sw-KE", "Swahili", "Kiswahili", "sw-KE,sw;q=0.9,en-US;q=0.8,en;q=0.7", listOf("sw-KE", "sw", "en-US", "en")),
        WebsiteLanguage("ta-IN", "Tamil", "தமிழ் (Tamil)", "ta-IN,ta;q=0.9,en-US;q=0.8,en;q=0.7", listOf("ta-IN", "ta", "en-US", "en")),
        WebsiteLanguage("te-IN", "Telugu", "తెలుగు (Telugu)", "te-IN,te;q=0.9,en-US;q=0.8,en;q=0.7", listOf("te-IN", "te", "en-US", "en")),
        WebsiteLanguage("mr-IN", "Marathi", "मराठी (Marathi)", "mr-IN,mr;q=0.9,en-US;q=0.8,en;q=0.7", listOf("mr-IN", "mr", "en-US", "en")),
        WebsiteLanguage("pa-IN", "Punjabi", "ਪੰਜਾਬੀ (Punjabi)", "pa-IN,pa;q=0.9,en-US;q=0.8,en;q=0.7", listOf("pa-IN", "pa", "en-US", "en")),
        WebsiteLanguage("gu-IN", "Gujarati", "ગુજરાતી (Gujarati)", "gu-IN,gu;q=0.9,en-US;q=0.8,en;q=0.7", listOf("gu-IN", "gu", "en-US", "en")),
        WebsiteLanguage("ne-NP", "Nepali", "नेपाली (Nepali)", "ne-NP,ne;q=0.9,en-US;q=0.8,en;q=0.7", listOf("ne-NP", "ne", "en-US", "en")),
        WebsiteLanguage("si-LK", "Sinhala", "සිංහල (Sinhala)", "si-LK,si;q=0.9,en-US;q=0.8,en;q=0.7", listOf("si-LK", "si", "en-US", "en")),
        WebsiteLanguage("my-MM", "Burmese", "မြန်မာ (Burmese)", "my-MM,my;q=0.9,en-US;q=0.8,en;q=0.7", listOf("my-MM", "my", "en-US", "en")),
        WebsiteLanguage("km-KH", "Khmer", "ភាសាខ្មែរ (Khmer)", "km-KH,km;q=0.9,en-US;q=0.8,en;q=0.7", listOf("km-KH", "km", "en-US", "en")),
        WebsiteLanguage("el-GR", "Greek", "Ελληνικά", "el-GR,el;q=0.9,en-US;q=0.8,en;q=0.7", listOf("el-GR", "el", "en-US", "en")),
        WebsiteLanguage("he-IL", "Hebrew", "עברית (Hebrew)", "he-IL,he;q=0.9,en-US;q=0.8,en;q=0.7", listOf("he-IL", "he", "en-US", "en")),
        WebsiteLanguage("ro-RO", "Romanian", "Română", "ro-RO,ro;q=0.9,en-US;q=0.8,en;q=0.7", listOf("ro-RO", "ro", "en-US", "en")),
        WebsiteLanguage("cs-CZ", "Czech", "Čeština", "cs-CZ,cs;q=0.9,en-US;q=0.8,en;q=0.7", listOf("cs-CZ", "cs", "en-US", "en")),
        WebsiteLanguage("sv-SE", "Swedish", "Svenska", "sv-SE,sv;q=0.9,en-US;q=0.8,en;q=0.7", listOf("sv-SE", "sv", "en-US", "en")),
        WebsiteLanguage("hu-HU", "Hungarian", "Magyar", "hu-HU,hu;q=0.9,en-US;q=0.8,en;q=0.7", listOf("hu-HU", "hu", "en-US", "en")),
        WebsiteLanguage("fi-FI", "Finnish", "Suomi", "fi-FI,fi;q=0.9,en-US;q=0.8,en;q=0.7", listOf("fi-FI", "fi", "en-US", "en")),
        WebsiteLanguage("da-DK", "Danish", "Dansk", "da-DK,da;q=0.9,en-US;q=0.8,en;q=0.7", listOf("da-DK", "da", "en-US", "en")),
        WebsiteLanguage("nb-NO", "Norwegian", "Norsk", "nb-NO,nb;q=0.9,no;q=0.8,en;q=0.7", listOf("nb-NO", "nb", "no", "en")),
        WebsiteLanguage("am-ET", "Amharic", "አማርኛ (Amharic)", "am-ET,am;q=0.9,en-US;q=0.8,en;q=0.7", listOf("am-ET", "am", "en-US", "en")),
        WebsiteLanguage("ha-NG", "Hausa", "Hausa", "ha-NG,ha;q=0.9,en-US;q=0.8,en;q=0.7", listOf("ha-NG", "ha", "en-US", "en")),
    )

    private val _selectedCode = MutableStateFlow(CODE_SYSTEM)
    val selectedCode: StateFlow<String> = _selectedCode.asStateFlow()

    @JvmStatic
    fun init(context: Context) {
        val code = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SELECTED_CODE, CODE_SYSTEM)
            ?: CODE_SYSTEM
        _selectedCode.value = code
    }

    @JvmStatic
    fun getSelectedLanguage(context: Context): WebsiteLanguage {
        val code = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SELECTED_CODE, CODE_SYSTEM)
            ?: CODE_SYSTEM
        _selectedCode.value = code
        return LANGUAGES.firstOrNull { it.code == code } ?: LANGUAGES.first()
    }

    @JvmStatic
    fun setSelectedLanguage(context: Context, code: String) {
        val resolved = if (LANGUAGES.any { it.code == code }) code else CODE_SYSTEM
        // Use commit() so the immediate WebView reload reads the newly selected language with no race.
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SELECTED_CODE, resolved)
            .commit()
        _selectedCode.value = resolved
        refreshAllTrackedWebViews()
        BrowserRuntimeBridge.reloadActiveWebViewWithFreshHeaders()
    }

    /**
     * Returns the HTTP Accept-Language header value, or empty string if System Default is selected.
     */
    @JvmStatic
    fun getAcceptLanguageHeader(context: Context): String {
        val lang = getSelectedLanguage(context)
        return lang.acceptLanguage
    }

    private val languageHandlers = java.util.WeakHashMap<android.webkit.WebView, androidx.webkit.ScriptHandler>()
    private val trackedWebViews = java.util.WeakHashMap<android.webkit.WebView, Boolean>()

    @JvmStatic
    fun refreshAllTrackedWebViews() {
        val views = synchronized(languageHandlers) { trackedWebViews.keys.toList() }
        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        mainHandler.post {
            views.forEach { wv ->
                runCatching { syncDocumentStartScript(wv) }
            }
        }
    }

    @JvmStatic
    fun reapplySelectedLanguage(context: Context, webView: android.webkit.WebView? = null) {
        val lang = getSelectedLanguage(context)
        _selectedCode.value = lang.code
        if (webView != null) {
            runCatching { syncDocumentStartScript(webView) }
        }
        refreshAllTrackedWebViews()
    }

    @JvmStatic
    fun syncDocumentStartScript(webView: android.webkit.WebView) {
        synchronized(languageHandlers) {
            trackedWebViews[webView] = true
        }
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
            return
        }
        val script = buildNavigatorOverrideScript(webView.context)
        synchronized(languageHandlers) {
            languageHandlers.remove(webView)?.let { runCatching { it.remove() } }
            if (script != null) {
                runCatching {
                    val handler = androidx.webkit.WebViewCompat.addDocumentStartJavaScript(
                        webView,
                        script,
                        setOf("*"),
                    )
                    languageHandlers[webView] = handler
                }
            }
        }
    }

    /**
     * Builds JS snippet overriding `navigator.language`, `navigator.languages`, and `Intl` default locale
     * so JavaScript-driven websites respect the selected website language without changing the app UI.
     */
    @JvmStatic
    fun buildNavigatorOverrideScript(context: Context): String? {
        val lang = getSelectedLanguage(context)
        if (lang.code == CODE_SYSTEM || lang.jsLanguages.isEmpty()) return null
        val langsJson = JSONArray(lang.jsLanguages).toString()
        val primary = lang.jsLanguages.first().replace("'", "\\'")
        return """
            (function() {
              try {
                var langs = Object.freeze($langsJson);
                var primary = '$primary';
                Object.defineProperty(navigator, 'language', { get: function() { return primary; }, configurable: true });
                Object.defineProperty(navigator, 'languages', { get: function() { return langs; }, configurable: true });
                if (window.Intl && Intl.DateTimeFormat) {
                  var origResolved = Intl.DateTimeFormat.prototype.resolvedOptions;
                  Intl.DateTimeFormat.prototype.resolvedOptions = function() {
                    var res = origResolved.call(this);
                    res.locale = primary;
                    return res;
                  };
                }
              } catch (e) {}
            })();
        """.trimIndent()
    }
}
