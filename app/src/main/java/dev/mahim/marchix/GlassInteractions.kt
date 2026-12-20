package dev.mahim.marchix

import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max

/** Simple flat context menu anchored to the selected file. */
class SpringGlassMenu(
    private val activity: Activity,
    private val entries: List<Entry>
) {
    data class Entry(val label: String, val action: () -> Unit)

    private var overlay: FrameLayout? = null

    fun show(anchorXOnScreen: Int, anchorYOnScreen: Int) {
        dismiss()
        val decor = activity.window.decorView as? ViewGroup ?: return
        val origin = IntArray(2)
        decor.getLocationOnScreen(origin)
        val density = activity.resources.displayMetrics.density
        val dp: (Int) -> Int = { (it * density).toInt() }
        val width = dp(224)
        val margin = dp(10)
        val left = (anchorXOnScreen - origin[0]).coerceIn(margin, max(margin, decor.width - width - margin))
        val estimatedHeight = dp(entries.size * 48 + 12)
        val top = (anchorYOnScreen - origin[1]).coerceIn(margin, max(margin, decor.height - estimatedHeight - margin))

        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = activity.getDrawable(R.drawable.bg_glass_card_elevated)
            elevation = dp(5).toFloat()
        }
        entries.forEach { entry ->
            panel.addView(TextView(activity).apply {
                text = entry.label
                textSize = 15f
                setTextColor(Color.rgb(31, 41, 55))
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), 0, dp(10), 0)
                minHeight = dp(46)
                setOnClickListener { dismiss(); entry.action() }
            }, LinearLayout.LayoutParams(-1, -2))
        }

        val layer = FrameLayout(activity).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            setOnClickListener { dismiss() }
            addView(panel, FrameLayout.LayoutParams(width, -2, Gravity.TOP or Gravity.LEFT).apply {
                leftMargin = left
                topMargin = top
            })
        }
        panel.setOnClickListener { /* consume taps on menu background */ }
        overlay = layer
        decor.addView(layer, ViewGroup.LayoutParams(-1, -1))
        panel.alpha = 0f
        panel.animate().alpha(1f).setDuration(100L).start()
    }

    fun dismiss() {
        overlay?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
        }
        overlay = null
    }
}

/** Keeps normal click handling while offering a tiny pressed-state response. */
fun View.installGlassPressScale(onTouchDown: ((Float, Float) -> Unit)? = null) {
    setOnTouchListener { view, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> onTouchDown?.invoke(event.rawX, event.rawY)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> Unit
        }
        false
    }
}

fun View.revealGlassPill() {
    visibility = if (visibility == View.VISIBLE) View.GONE else View.VISIBLE
}
