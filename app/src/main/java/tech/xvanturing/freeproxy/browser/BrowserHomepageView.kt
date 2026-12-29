package tech.xvanturing.freeproxy.browser

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import de.baumann.browser.database.FaviconHelper
import de.baumann.browser.database.Record
import de.baumann.browser.database.RecordAction
import de.baumann.browser.database.RecordUnit
import de.baumann.browser.unit.HelperUtils
import de.baumann.browser.view.CatToast
import tech.xvanturing.freeproxy.R
import java.util.Locale
import kotlin.math.abs

/**
 * Clean Browser Homepage displaying the user's saved bookmarks & shortcuts in a responsive
 * circular-icon grid matching the reference browser UI.
 */
class BrowserHomepageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    fun interface OnShortcutClickListener {
        fun onShortcutClick(url: String)
    }

    var onShortcutClickListener: OnShortcutClickListener? = null
    var onSearchClickListener: Runnable? = null
    var onClearDataClickListener: Runnable? = null

    private val density = context.resources.displayMetrics.density
    private val recyclerView: RecyclerView
    private val emptyHint: TextView
    private val items = ArrayList<Record>()
    private val adapter = ShortcutAdapter()

    private val badgePalette = intArrayOf(
        0xFF5D7FA3.toInt(),
        0xFF7D9A68.toInt(),
        0xFF6B7BA8.toInt(),
        0xFF9C7B63.toInt(),
        0xFF648C86.toInt(),
        0xFF9C6994.toInt(),
        0xFF8C6464.toInt(),
        0xFF7A8F5E.toInt(),
        0xFF5E7E94.toInt(),
        0xFF8A7A58.toInt(),
    )

    init {
        orientation = VERTICAL
        setBackgroundColor(resolveColor(com.google.android.material.R.attr.colorSurface, 0xFF1F272E.toInt()))
        isClickable = true
        isFocusable = true

        val onSurface = resolveColor(com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
        val onSurfaceVariant = resolveColor(com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFFB0BEC5.toInt())

        // Top Homepage Header: [Search] Homepage .......... [Clear Data] [Add Shortcut]
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (56 * density).toInt()
            setPadding((6 * density).toInt(), (4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt())
        }

        val searchTrigger = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (48 * density).toInt()
            isClickable = true
            isFocusable = true
            background = resolveSelectableBackground()
            setPadding((10 * density).toInt(), 0, (12 * density).toInt(), 0)
            setOnClickListener { onSearchClickListener?.run() }
        }

        val searchIcon = ImageView(context).apply {
            setImageResource(R.drawable.icon_search)
            imageTintList = ColorStateList.valueOf(onSurface)
            contentDescription = "Search or enter URL"
        }
        val titleView = TextView(context).apply {
            text = "Homepage"
            setTextColor(onSurface)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            setPadding((14 * density).toInt(), 0, 0, 0)
        }
        searchTrigger.addView(searchIcon, LayoutParams((24 * density).toInt(), (24 * density).toInt()))
        searchTrigger.addView(titleView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        val clearBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_clear_data)
            imageTintList = ColorStateList.valueOf(onSurface)
            background = resolveBorderlessBackground()
            contentDescription = "Clear data"
            setPadding((12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt())
            setOnClickListener { onClearDataClickListener?.run() }
        }

        val addBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_clicker_add)
            imageTintList = ColorStateList.valueOf(onSurface)
            background = resolveBorderlessBackground()
            contentDescription = "Add shortcut"
            setPadding((12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt())
            setOnClickListener { showAddShortcutDialog() }
        }

        header.addView(searchTrigger, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        header.addView(clearBtn, LayoutParams((48 * density).toInt(), (48 * density).toInt()))
        header.addView(addBtn, LayoutParams((48 * density).toInt(), (48 * density).toInt()))
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Responsive Grid of Shortcuts
        recyclerView = RecyclerView(context).apply {
            clipToPadding = false
            setPadding((10 * density).toInt(), (8 * density).toInt(), (10 * density).toInt(), (16 * density).toInt())
            layoutManager = GridLayoutManager(context, 5)
            this.adapter = this@BrowserHomepageView.adapter
            overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        }

        emptyHint = TextView(context).apply {
            text = "No shortcuts yet.\nTap + to add a website or tap Homepage to search."
            gravity = Gravity.CENTER
            setTextColor(onSurfaceVariant)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding((24 * density).toInt(), (48 * density).toInt(), (24 * density).toInt(), (24 * density).toInt())
            visibility = GONE
        }

        val contentBox = FrameLayout(context).apply {
            addView(recyclerView, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(emptyHint, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        addView(contentBox, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0) {
            val widthDp = w / density
            val span = (widthDp / 76f).toInt().coerceIn(4, 8)
            val gm = recyclerView.layoutManager as? GridLayoutManager
            if (gm != null && gm.spanCount != span) {
                gm.spanCount = span
            }
        }
    }

    fun reloadShortcuts() {
        val loaded = ArrayList<Record>()
        try {
            val action = RecordAction(context)
            action.open(false)
            try {
                loaded.addAll(action.listBookmark(context, false, 0L))
            } finally {
                action.close()
            }
        } catch (_: Throwable) {}

        items.clear()
        items.addAll(loaded)
        adapter.notifyDataSetChanged()
        emptyHint.visibility = if (items.isEmpty()) VISIBLE else GONE
    }

    private fun showAddShortcutDialog() {
        val pad = (18 * density).toInt()
        val form = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val titleInput = EditText(context).apply {
            hint = "Site name (e.g. Facebook)"
            isSingleLine = true
        }
        val urlInput = EditText(context).apply {
            hint = "https://example.com"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        form.addView(titleInput, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val urlLp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = (10 * density).toInt()
        }
        form.addView(urlInput, urlLp)

        MaterialAlertDialogBuilder(context)
            .setTitle("Add shortcut")
            .setView(form)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Add") { _, _ ->
                val rawUrl = urlInput.text?.toString()?.trim().orEmpty()
                if (rawUrl.isEmpty()) {
                    CatToast.show(context, "Enter a website URL", 2)
                    return@setPositiveButton
                }
                val normalizedUrl = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
                    rawUrl
                } else {
                    "https://$rawUrl"
                }
                val label = titleInput.text?.toString()?.trim().orEmpty().ifEmpty {
                    HelperUtils.domain(normalizedUrl).ifEmpty { normalizedUrl }
                }
                try {
                    val action = RecordAction(context)
                    action.open(true)
                    try {
                        action.deleteURL(normalizedUrl, RecordUnit.TABLE_BOOKMARK)
                        action.addBookmark(Record(label, normalizedUrl, 0L, 0L))
                    } finally {
                        action.close()
                    }
                    reloadShortcuts()
                    CatToast.show(context, "Shortcut added", 1)
                } catch (_: Throwable) {
                    CatToast.show(context, "Could not save shortcut", 2)
                }
            }
            .show()
    }

    private fun showRemoveShortcutDialog(record: Record) {
        MaterialAlertDialogBuilder(context)
            .setTitle(record.title ?: HelperUtils.domain(record.url))
            .setMessage(record.url ?: "")
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton("Remove") { _, _ ->
                try {
                    val action = RecordAction(context)
                    action.open(true)
                    try {
                        action.deleteURL(record.url, RecordUnit.TABLE_BOOKMARK)
                    } finally {
                        action.close()
                    }
                    reloadShortcuts()
                    CatToast.show(context, "Shortcut removed", 1)
                } catch (_: Throwable) {}
            }
            .setPositiveButton("Open") { _, _ ->
                record.url?.let { onShortcutClickListener?.onShortcutClick(it) }
            }
            .show()
    }

    private inner class ShortcutAdapter : RecyclerView.Adapter<ShortcutVH>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ShortcutVH {
            val container = LinearLayout(parent.context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
                background = resolveSelectableBackground()
                setPadding((4 * density).toInt(), (10 * density).toInt(), (4 * density).toInt(), (10 * density).toInt())
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }

            val circleSize = (46 * density).toInt()
            val circleFrame = FrameLayout(parent.context)
            val bgCircle = View(parent.context)
            val letterText = TextView(parent.context).apply {
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            }
            val favicon = ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                visibility = GONE
                val pad = (8 * density).toInt()
                setPadding(pad, pad, pad, pad)
            }
            circleFrame.addView(bgCircle, FrameLayout.LayoutParams(circleSize, circleSize, Gravity.CENTER))
            circleFrame.addView(letterText, FrameLayout.LayoutParams(circleSize, circleSize, Gravity.CENTER))
            circleFrame.addView(favicon, FrameLayout.LayoutParams(circleSize, circleSize, Gravity.CENTER))

            val label = TextView(parent.context).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(resolveColor(com.google.android.material.R.attr.colorOnSurface, Color.WHITE))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                val lp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (6 * density).toInt()
                }
                layoutParams = lp
            }

            container.addView(circleFrame, LayoutParams(circleSize, circleSize))
            container.addView(label)
            return ShortcutVH(container, bgCircle, letterText, favicon, label)
        }

        override fun onBindViewHolder(holder: ShortcutVH, position: Int) {
            val record = items[position]
            val url = record.url.orEmpty()
            val rawTitle = record.title?.trim().orEmpty().ifEmpty { HelperUtils.domain(url) }
            val domain = HelperUtils.domain(url).ifEmpty { rawTitle }
            val firstChar = rawTitle.firstOrNull { it.isLetterOrDigit() }?.toString()?.uppercase(Locale.ROOT) ?: "•"

            holder.label.text = rawTitle
            holder.letter.text = firstChar
            holder.letter.visibility = VISIBLE
            holder.favicon.visibility = GONE
            holder.favicon.tag = url

            val color = badgePalette[abs(domain.hashCode()) % badgePalette.size]
            holder.bgCircle.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
            }

            // Load real cached favicon if available (cleanly stays as colored letter circle otherwise)
            FaviconHelper.loadCachedFavicon(context, url) { bmp ->
                if (bmp != null && !bmp.isRecycled && holder.favicon.tag == url) {
                    holder.favicon.setImageBitmap(bmp)
                    holder.favicon.visibility = VISIBLE
                    holder.letter.visibility = GONE
                    holder.bgCircle.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.WHITE)
                    }
                }
            }

            holder.itemView.setOnClickListener {
                if (url.isNotEmpty()) {
                    onShortcutClickListener?.onShortcutClick(url)
                }
            }
            holder.itemView.setOnLongClickListener {
                showRemoveShortcutDialog(record)
                true
            }
        }

        override fun getItemCount(): Int = items.size
    }

    private class ShortcutVH(
        view: View,
        val bgCircle: View,
        val letter: TextView,
        val favicon: ImageView,
        val label: TextView,
    ) : RecyclerView.ViewHolder(view) {
        init {
            if (favicon.id == NO_ID) {
                favicon.id = View.generateViewId()
            }
        }
    }

    private fun resolveColor(attrRes: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(attrRes, tv, true)) tv.data else fallback
    }

    private fun resolveSelectableBackground() = TypedValue().let { tv ->
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        context.getDrawable(tv.resourceId)
    }

    private fun resolveBorderlessBackground() = TypedValue().let { tv ->
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        context.getDrawable(tv.resourceId)
    }
}
