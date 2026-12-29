package tech.xvanturing.freeproxy.browser

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import de.baumann.browser.browser.BrowserContainer
import de.baumann.browser.unit.BrowserUnit
import de.baumann.browser.view.CatToast
import de.baumann.browser.view.NinjaWebView
import java.io.File

/**
 * In-place "Clear data" dialog with granular checkboxes matching the reference UI.
 * Clears selected items directly without restarting or recreating the browser activity,
 * and never wipes SharedPreferences (so restart_changed stays 0, bookmarks/userscripts/
 * language/address bar settings remain intact).
 */
object ClearDataDialog {

    private const val PREF_NAME = "clear_data_dialog_prefs"

    @JvmStatic
    fun show(
        activity: Activity,
        activeWebView: WebView?,
        onCleared: Runnable? = null,
    ) {
        val prefs = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val density = activity.resources.displayMetrics.density
        val padH = (20 * density).toInt()
        val padV = (8 * density).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV / 2)
        }

        val checkTint = resolveColor(activity, androidx.appcompat.R.attr.colorPrimary, 0xFF5C7AEA.toInt())
        val textColor = resolveColor(activity, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)

        fun addRow(key: String, label: String): CheckBox {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (48 * density).toInt()
                isClickable = true
                isFocusable = true
                val outValue = TypedValue()
                activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
                setBackgroundResource(outValue.resourceId)
            }

            val cb = CheckBox(activity).apply {
                isChecked = prefs.getBoolean(key, true)
                buttonTintList = ColorStateList.valueOf(checkTint)
                minimumWidth = (48 * density).toInt()
                minimumHeight = (48 * density).toInt()
                contentDescription = label
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                }
            }

            val tv = TextView(activity).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                setTextColor(textColor)
                setPadding((8 * density).toInt(), 0, 0, 0)
            }

            row.setOnClickListener { cb.isChecked = !cb.isChecked }
            row.addView(cb)
            row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            root.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            return cb
        }

        val cbCache = addRow("clear_cache", "Cache")
        val cbFormData = addRow("clear_form_data", "Form data")
        val cbHistory = addRow("clear_history", "History")
        val cbWebStorage = addRow("clear_web_storage", "Web storage")
        val cbCookies = addRow("clear_cookies", "Cookies (Login status)")
        val cbAppCache = addRow("clear_app_cache", "App cache")

        val scroll = ScrollView(activity).apply {
            addView(root)
        }

        MaterialAlertDialogBuilder(activity)
            .setTitle("Clear data")
            .setView(scroll)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val doCache = cbCache.isChecked
                val doForm = cbFormData.isChecked
                val doHistory = cbHistory.isChecked
                val doStorage = cbWebStorage.isChecked
                val doCookies = cbCookies.isChecked
                val doAppCache = cbAppCache.isChecked

                prefs.edit()
                    .putBoolean("clear_cache", doCache)
                    .putBoolean("clear_form_data", doForm)
                    .putBoolean("clear_history", doHistory)
                    .putBoolean("clear_web_storage", doStorage)
                    .putBoolean("clear_cookies", doCookies)
                    .putBoolean("clear_app_cache", doAppCache)
                    .apply()

                if (!doCache && !doForm && !doHistory && !doStorage && !doCookies && !doAppCache) {
                    return@setPositiveButton
                }

                executeClearInPlace(
                    activity = activity,
                    activeWebView = activeWebView,
                    clearCache = doCache,
                    clearFormData = doForm,
                    clearHistory = doHistory,
                    clearWebStorage = doStorage,
                    clearCookies = doCookies,
                    clearAppCache = doAppCache,
                    onCleared = onCleared,
                )
            }
            .show()
    }

    private fun executeClearInPlace(
        activity: Activity,
        activeWebView: WebView?,
        clearCache: Boolean,
        clearFormData: Boolean,
        clearHistory: Boolean,
        clearWebStorage: Boolean,
        clearCookies: Boolean,
        clearAppCache: Boolean,
        onCleared: Runnable?,
    ) {
        val clearedParts = ArrayList<String>()

        if (clearCache) {
            try {
                if (activeWebView != null) {
                    activeWebView.clearCache(true)
                }
                for (tab in BrowserContainer.list()) {
                    if (tab is NinjaWebView) {
                        tab.clearCache(true)
                    }
                }
            } catch (_: Throwable) {}
            clearedParts.add("Cache")
        }

        if (clearFormData) {
            try {
                val db = WebViewDatabase.getInstance(activity)
                db.clearFormData()
                db.clearHttpAuthUsernamePassword()
                for (tab in BrowserContainer.list()) {
                    if (tab is NinjaWebView) {
                        tab.clearFormData()
                    }
                }
            } catch (_: Throwable) {}
            clearedParts.add("Form data")
        }

        if (clearHistory) {
            try {
                BrowserUnit.clearHistory(activity)
                for (tab in BrowserContainer.list()) {
                    if (tab is NinjaWebView) {
                        tab.clearHistory()
                    }
                }
            } catch (_: Throwable) {}
            clearedParts.add("History")
        }

        if (clearWebStorage) {
            try {
                WebStorage.getInstance().deleteAllData()
                GeolocationPermissions.getInstance().clearAll()
            } catch (_: Throwable) {}
            Thread {
                val webviewDir = File(activity.filesDir.parentFile, "app_webview/Default")
                if (webviewDir.exists()) {
                    deleteDirContents(File(webviewDir, "Local Storage"))
                    deleteDirContents(File(webviewDir, "Session Storage"))
                    deleteDirContents(File(webviewDir, "IndexedDB"))
                    deleteDirContents(File(webviewDir, "databases"))
                    deleteDirContents(File(webviewDir, "Service Worker"))
                    deleteDirContents(File(webviewDir, "blob_storage"))
                }
            }.start()
            clearedParts.add("Web storage")
        }

        if (clearAppCache) {
            Thread {
                deleteDirContents(activity.cacheDir)
                deleteDirContents(activity.codeCacheDir)
                activity.externalCacheDir?.let { deleteDirContents(it) }
            }.start()
            clearedParts.add("App cache")
        }

        val finishUi = {
            WebsiteLanguageManager.reapplySelectedLanguage(activity, activeWebView)
            val lang = WebsiteLanguageManager.getSelectedLanguage(activity)
            val langSuffix = if (lang.code != WebsiteLanguageManager.CODE_SYSTEM) " · Language: ${lang.name}" else ""
            val summary = (if (clearedParts.isEmpty()) "Data cleared" else "Cleared: ${clearedParts.joinToString(", ")}") + langSuffix
            CatToast.show(activity, summary, 1)
            onCleared?.run()
        }

        if (clearCookies) {
            clearedParts.add("Cookies")
            try {
                val cm = CookieManager.getInstance()
                cm.removeAllCookies {
                    try {
                        cm.flush()
                    } catch (_: Throwable) {}
                    activity.runOnUiThread { finishUi() }
                }
                return
            } catch (_: Throwable) {}
        }

        finishUi()
    }

    private fun deleteDirContents(dir: File?) {
        if (dir == null || !dir.exists()) return
        val children = dir.listFiles() ?: return
        for (child in children) {
            try {
                if (child.isDirectory) {
                    deleteDirContents(child)
                }
                child.delete()
            } catch (_: Throwable) {}
        }
    }

    private fun resolveColor(context: Context, attrRes: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(attrRes, tv, true)) tv.data else fallback
    }
}
