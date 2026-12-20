package dev.mahim.marchix

import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Small in-window glass prompts; no AlertDialog, PopupWindow or platform menu. */
object GlassPrompt {
    private fun dp(activity: Activity, value: Int) =
        (value * activity.resources.displayMetrics.density).toInt()

    private fun show(activity: Activity, title: String, content: View, actions: List<Pair<String, () -> Unit>>) {
        val decor = activity.window.decorView as? ViewGroup ?: return
        val scrim = FrameLayout(activity).apply {
            setBackgroundColor(Color.argb(160, 2, 7, 15))
            alpha = 0f
        }
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = activity.getDrawable(R.drawable.bg_glass_card_elevated)
            elevation = dp(activity, 18).toFloat()
            setPadding(dp(activity, 20), dp(activity, 18), dp(activity, 20), dp(activity, 14))
            addView(TextView(activity).apply {
                text = title
                textSize = 18f
                setTextColor(Color.WHITE)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, 0, 0, dp(activity, 12))
            })
            addView(content, LinearLayout.LayoutParams(-1, -2))
            val buttons = LinearLayout(activity).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(activity, 14), 0, 0)
            }
            actions.forEach { (label, action) ->
                val button = TextView(activity).apply {
                    text = label
                    textSize = 14f
                    setTextColor(Color.rgb(133, 204, 255))
                    gravity = Gravity.CENTER
                    setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
                    background = activity.getDrawable(R.drawable.bg_glass_pill)
                    setOnClickListener {
                        remove()
                        action()
                    }
                }
                buttons.addView(button, LinearLayout.LayoutParams(-2, -2).apply {
                    leftMargin = dp(activity, 6)
                })
            }
            addView(buttons)
        }
        fun close() {
            card.animate().alpha(0f).scaleX(.94f).scaleY(.94f).setDuration(120L)
                .withEndAction { (scrim.parent as? ViewGroup)?.removeView(scrim) }.start()
            scrim.animate().alpha(0f).setDuration(120L).start()
        }
        scrim.setOnClickListener { close() }
        card.setOnClickListener { /* consume card background taps */ }
        scrim.addView(card, FrameLayout.LayoutParams(
            minOf(dp(activity, 340), (activity.resources.displayMetrics.widthPixels * .88f).toInt()),
            -2, Gravity.CENTER
        ))
        decor.addView(scrim, ViewGroup.LayoutParams(-1, -1))
        card.scaleX = .94f
        card.scaleY = .94f
        card.alpha = 0f
        card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(190L)
            .setInterpolator(DecelerateInterpolator()).start()
        scrim.animate().alpha(1f).setDuration(160L).start()
    }

    private fun remove() {
        // Kept as a private no-op marker for the inline action closure below.
    }

    fun message(activity: Activity, title: String, message: String) {
        val body = TextView(activity).apply {
            text = message
            textSize = 14f
            setTextColor(Color.rgb(205, 218, 233))
            setTextIsSelectable(true)
        }
        show(activity, title, body, listOf("OK" to {}))
    }

    fun options(activity: Activity, title: String, options: List<String>, onSelect: (Int) -> Unit) {
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        options.forEachIndexed { index, label ->
            val row = TextView(activity).apply {
                text = label
                textSize = 14f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(activity, 12), dp(activity, 12), dp(activity, 12), dp(activity, 12))
                background = activity.getDrawable(R.drawable.bg_glass_pill)
                setOnClickListener { onSelect(index) }
            }
            body.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(activity, 5)
            })
        }
        show(activity, title, body, listOf("Close" to {}))
    }

    fun input(activity: Activity, title: String, initial: String = "", actionLabel: String, onSubmit: (String) -> Unit) {
        val field = EditText(activity).apply {
            setText(initial)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(153, 174, 197))
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
            background = activity.getDrawable(R.drawable.bg_glass_pill)
        }
        show(activity, title, field, listOf("Cancel" to {}, actionLabel to {
            field.text.toString().trim().takeIf { it.isNotBlank() }?.let(onSubmit)
        }))
        field.requestFocus()
    }

    fun confirm(activity: Activity, title: String, message: String, actionLabel: String, onConfirm: () -> Unit) {
        val body = TextView(activity).apply {
            text = message
            textSize = 14f
            setTextColor(Color.rgb(205, 218, 233))
        }
        show(activity, title, body, listOf("Cancel" to {}, actionLabel to onConfirm))
    }
}
