package tech.xvanturing.freeproxy.browser

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import com.google.android.material.progressindicator.CircularProgressIndicator
import kotlin.math.abs

/**
 * Lightweight, zero-dependency pull-to-refresh container built for [android.webkit.WebView].
 * Intercepts downward drags ONLY when the target content view is strictly at the top (`!canScrollVertically(-1)`),
 * leaving normal vertical/horizontal scrolling and pinch-to-zoom completely unaffected.
 */
class PullToRefreshLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    fun interface OnRefreshListener {
        fun onRefresh()
    }

    var onRefreshListener: OnRefreshListener? = null
    var canChildScrollUpProvider: (() -> Boolean)? = null

    private val density = context.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val triggerDistance = 76f * density
    private val maxDragDistance = 128f * density
    private val restingOffset = 18f * density
    private val hiddenOffset = -56f * density

    private val indicatorContainer: FrameLayout
    private val progressIndicator: CircularProgressIndicator

    private var startX = 0f
    private var startY = 0f
    private var isDragging = false
    private var isRefreshing = false
    private var currentDrag = 0f

    init {
        val sizePx = (40f * density).toInt()
        indicatorContainer = FrameLayout(context).apply {
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(resolveAttrColor(com.google.android.material.R.attr.colorSurfaceContainerHigh, 0xFF23262A.toInt()))
                setStroke((1f * density).toInt(), resolveAttrColor(com.google.android.material.R.attr.colorOutlineVariant, 0xFF3A3F45.toInt()))
            }
            background = bg
            elevation = 6f * density
            visibility = View.GONE
            translationY = hiddenOffset
            alpha = 0f
        }

        progressIndicator = CircularProgressIndicator(context).apply {
            indicatorSize = (22f * density).toInt()
            trackThickness = (2.5f * density).toInt()
            isIndeterminate = false
            max = 100
            progress = 0
            setIndicatorColor(resolveAttrColor(androidx.appcompat.R.attr.colorPrimary, 0xFF6BA6FF.toInt()))
            trackColor = 0x00000000
        }

        indicatorContainer.addView(
            progressIndicator,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
        addView(
            indicatorContainer,
            LayoutParams(sizePx, sizePx, Gravity.TOP or Gravity.CENTER_HORIZONTAL),
        )
    }

    override fun onFinishInflate() {
        super.onFinishInflate()
        indicatorContainer.bringToFront()
    }

    override fun addView(child: View?, index: Int, params: android.view.ViewGroup.LayoutParams?) {
        super.addView(child, index, params)
        if (child !== indicatorContainer) {
            indicatorContainer.bringToFront()
        }
    }

    fun setRefreshing(refreshing: Boolean) {
        if (isRefreshing == refreshing) return
        isRefreshing = refreshing
        if (refreshing) {
            indicatorContainer.visibility = View.VISIBLE
            indicatorContainer.bringToFront()
            progressIndicator.isIndeterminate = true
            indicatorContainer.animate()
                .translationY(restingOffset)
                .alpha(1f)
                .setDuration(180L)
                .start()
        } else {
            indicatorContainer.animate()
                .translationY(hiddenOffset)
                .alpha(0f)
                .setDuration(180L)
                .withEndAction {
                    if (!isRefreshing) {
                        progressIndicator.isIndeterminate = false
                        progressIndicator.progress = 0
                        indicatorContainer.visibility = View.GONE
                    }
                }
                .start()
        }
    }

    private fun canChildScrollUp(): Boolean {
        canChildScrollUpProvider?.let { return it() }
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child !== indicatorContainer && child.visibility == View.VISIBLE) {
                return child.canScrollVertically(-1)
            }
        }
        return false
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!isEnabled || isRefreshing || ev.pointerCount > 1) {
            isDragging = false
            return false
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = ev.x
                startY = ev.y
                isDragging = false
                currentDrag = 0f
            }
            MotionEvent.ACTION_MOVE -> {
                if (canChildScrollUp()) {
                    isDragging = false
                    return false
                }
                val dx = ev.x - startX
                val dy = ev.y - startY
                if (dy > touchSlop * 1.4f && dy > abs(dx) * 1.5f) {
                    isDragging = true
                    indicatorContainer.visibility = View.VISIBLE
                    indicatorContainer.bringToFront()
                    progressIndicator.isIndeterminate = false
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!isDragging) return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dy = (ev.y - startY).coerceAtLeast(0f)
                currentDrag = (dy * 0.55f).coerceAtMost(maxDragDistance)
                val fraction = (currentDrag / triggerDistance).coerceIn(0f, 1f)
                indicatorContainer.translationY = hiddenOffset + (restingOffset - hiddenOffset + 32f * density) * fraction
                indicatorContainer.alpha = (fraction * 1.25f).coerceIn(0f, 1f)
                indicatorContainer.rotation = fraction * 180f
                progressIndicator.progress = (fraction * 85f).toInt()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val shouldRefresh = currentDrag >= triggerDistance
                isDragging = false
                currentDrag = 0f
                indicatorContainer.rotation = 0f
                if (shouldRefresh && onRefreshListener != null) {
                    setRefreshing(true)
                    onRefreshListener?.onRefresh()
                    // Safety auto-hide in case a page stalls
                    postDelayed({ if (isRefreshing) setRefreshing(false) }, 3500L)
                } else {
                    indicatorContainer.animate()
                        .translationY(hiddenOffset)
                        .alpha(0f)
                        .setDuration(180L)
                        .withEndAction { indicatorContainer.visibility = View.GONE }
                        .start()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                currentDrag = 0f
                indicatorContainer.rotation = 0f
                indicatorContainer.animate()
                    .translationY(hiddenOffset)
                    .alpha(0f)
                    .setDuration(150L)
                    .withEndAction { indicatorContainer.visibility = View.GONE }
                    .start()
                return true
            }
        }
        return true
    }

    private fun resolveAttrColor(attrRes: Int, fallback: Int): Int {
        val tv = android.util.TypedValue()
        return if (context.theme.resolveAttribute(attrRes, tv, true)) tv.data else fallback
    }
}
