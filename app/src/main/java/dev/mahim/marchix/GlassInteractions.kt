package dev.mahim.marchix

import android.app.Activity
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewAnimationUtils
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.interpolator.view.animation.FastOutLinearInInterpolator
import androidx.transition.TransitionManager
import com.google.android.material.transition.MaterialContainerTransform
import kotlin.math.max
import kotlin.math.min

/** Reversible FAB-to-card transform. FAB and card must share the same transitionName. */
class FabMorphController(
    private val activity: Activity,
    private val fab: View,
    private val card: View,
    private val scrim: View,
    private val sceneRoot: ViewGroup = activity.findViewById(android.R.id.content)
) {
    var isExpanded: Boolean = false
        private set

    init {
        card.visibility = View.GONE
        scrim.visibility = View.GONE
        scrim.setOnClickListener { collapse() }
    }

    fun expand() {
        if (isExpanded) return
        isExpanded = true
        val transform = MaterialContainerTransform().apply {
            startView = fab
            endView = card
            duration = 360L
            scrimColor = Color.TRANSPARENT
            fadeMode = MaterialContainerTransform.FADE_MODE_CROSS
            drawingViewId = android.R.id.content
        }
        TransitionManager.beginDelayedTransition(sceneRoot, transform)
        scrim.alpha = 0f
        scrim.visibility = View.VISIBLE
        card.visibility = View.VISIBLE
        fab.visibility = View.INVISIBLE
        scrim.animate().alpha(1f).setDuration(180L).start()
        cascadeActions()
    }

    fun collapse() {
        if (!isExpanded) return
        isExpanded = false
        val transform = MaterialContainerTransform().apply {
            startView = card
            endView = fab
            duration = 280L
            scrimColor = Color.TRANSPARENT
            fadeMode = MaterialContainerTransform.FADE_MODE_CROSS
            drawingViewId = android.R.id.content
        }
        TransitionManager.beginDelayedTransition(sceneRoot, transform)
        card.visibility = View.GONE
        fab.visibility = View.VISIBLE
        scrim.animate().alpha(0f).setDuration(150L).withEndAction {
            if (!isExpanded) scrim.visibility = View.GONE
        }.start()
    }

    private fun cascadeActions() {
        if (card !is ViewGroup) return
        for (i in 0 until card.childCount) {
            val child = card.getChildAt(i)
            child.alpha = 0f
            child.translationY = activity.resources.displayMetrics.density * 12f
            child.postDelayed({
                if (isExpanded) child.animate().alpha(1f).translationY(0f)
                    .setDuration(190L).setInterpolator(DecelerateInterpolator()).start()
            }, i * 32L)
        }
    }
}

/** In-window overlay; intentionally not a PopupWindow/PopupMenu. */
class SpringGlassMenu(
    private val activity: Activity,
    private val entries: List<Entry>
) {
    data class Entry(val label: String, val action: () -> Unit)

    private val handler = Handler(Looper.getMainLooper())
    private var overlay: FrameLayout? = null
    private var panel: LinearLayout? = null

    fun show(anchorXOnScreen: Int, anchorYOnScreen: Int) {
        dismissImmediately()
        val decor = activity.window.decorView as? ViewGroup ?: return
        val location = IntArray(2)
        decor.getLocationOnScreen(location)
        val density = activity.resources.displayMetrics.density
        val width = (224f * density).toInt()
        val margin = (12f * density).toInt()
        val decorW = decor.width
        val decorH = decor.height
        val x = (anchorXOnScreen - location[0]).coerceIn(margin, max(margin, decorW - width - margin))
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = activity.getDrawable(R.drawable.bg_glass_card_elevated)
            elevation = 16f * density
            setPadding((8*density).toInt(), (8*density).toInt(), (8*density).toInt(), (8*density).toInt())
            pivotX = 0f
            pivotY = 0f
        }
        entries.forEachIndexed { index, entry ->
            val item = TextView(activity).apply {
                text = entry.label
                textSize = 14f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER_VERTICAL
                setPadding((16*density).toInt(), 0, (12*density).toInt(), 0)
                minHeight = (48*density).toInt()
                alpha = 0f
                translationY = 10f * density
                background = activity.getDrawable(R.drawable.bg_glass_pill)
                setOnClickListener { entry.action(); dismiss() }
            }
            card.addView(item, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = (3*density).toInt()
            })
            item.postDelayed({
                if (panel === card) item.animate().alpha(1f).translationY(0f)
                    .setDuration(170L).setInterpolator(DecelerateInterpolator()).start()
            }, index * 25L)
        }
        val maxTop = max(margin, decorH - (entries.size * 51f * density).toInt() - margin)
        val top = (anchorYOnScreen - location[1]).coerceIn(margin, maxTop)
        val frame = FrameLayout(activity).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            setOnClickListener { dismiss() }
            addView(card, FrameLayout.LayoutParams(width, WRAP_CONTENT, Gravity.TOP or Gravity.LEFT).apply {
                leftMargin = x
                topMargin = top
            })
        }
        card.setOnClickListener { /* consume touches inside the glass card */ }
        overlay = frame
        panel = card
        decor.addView(frame, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        card.scaleX = .75f
        card.scaleY = .75f
        card.alpha = 0f
        SpringAnimation(card, DynamicAnimation.SCALE_X, 1f).apply { spring = springSpec() }.start()
        SpringAnimation(card, DynamicAnimation.SCALE_Y, 1f).apply { spring = springSpec() }.start()
        SpringAnimation(card, DynamicAnimation.ALPHA, 1f).apply { spring = springSpec() }.start()
    }

    private fun springSpec() = SpringForce(1f).apply {
        dampingRatio = .65f
        stiffness = 400f
    }

    fun dismiss() {
        val card = panel ?: return
        card.animate().scaleX(.88f).scaleY(.88f).alpha(0f).setDuration(120L)
            .setInterpolator(FastOutLinearInInterpolator()).withEndAction { dismissImmediately() }.start()
    }

    fun dismissImmediately() {
        overlay?.let { (it.parent as? ViewGroup)?.removeView(it) }
        overlay = null
        panel = null
        handler.removeCallbacksAndMessages(null)
    }
}

/** Attach to clickable rows/buttons; returning false preserves normal click handling. */
fun View.installGlassPressScale(onTouchDown: ((Float, Float) -> Unit)? = null) {
    setOnTouchListener { view, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onTouchDown?.invoke(event.rawX, event.rawY)
                view.animate().scaleX(.97f).scaleY(.97f).setDuration(75L).setInterpolator(AccelerateInterpolator()).start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                SpringAnimation(view, DynamicAnimation.SCALE_X, 1f).apply {
                    spring = SpringForce(1f).apply { dampingRatio = SpringForce.DAMPING_RATIO_NO_BOUNCY; stiffness = SpringForce.STIFFNESS_MEDIUM }
                }.start()
                SpringAnimation(view, DynamicAnimation.SCALE_Y, 1f).apply {
                    spring = SpringForce(1f).apply { dampingRatio = SpringForce.DAMPING_RATIO_NO_BOUNCY; stiffness = SpringForce.STIFFNESS_MEDIUM }
                }.start()
            }
        }
        false
    }
}

/** Expands a custom anchored glass pill using a circular reveal, with spring overshoot. */
fun View.revealGlassPill() {
    if (visibility == View.VISIBLE) {
        animate().alpha(0f).setDuration(130L).withEndAction { visibility = View.GONE }.start()
        return
    }
    visibility = View.VISIBLE
    alpha = 1f
    val cx = width / 2
    val cy = height / 2
    val radius = kotlin.math.hypot(width.toDouble(), height.toDouble()).toFloat()
    if (android.os.Build.VERSION.SDK_INT >= 21) {
        ViewAnimationUtils.createCircularReveal(this, cx, cy, 0f, radius).apply {
            duration = 260L
            interpolator = DecelerateInterpolator()
            start()
        }
    } else {
        scaleX = .85f
        scaleY = .85f
        SpringAnimation(this, DynamicAnimation.SCALE_X, 1f).apply { spring = SpringForce(1f).apply { dampingRatio = .72f; stiffness = 420f } }.start()
        SpringAnimation(this, DynamicAnimation.SCALE_Y, 1f).apply { spring = SpringForce(1f).apply { dampingRatio = .72f; stiffness = 420f } }.start()
    }
}
