package dev.mahim.marchix

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.text.InputType
import android.widget.EditText

/** Native, light Material dialogs. No full-screen overlays or glass bubbles. */
object GlassPrompt {
    fun message(activity: Activity, title: String, message: String) {
        if (activity.isFinishing) return
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    fun options(activity: Activity, title: String, options: List<String>, onSelect: (Int) -> Unit) {
        if (activity.isFinishing) return
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setItems(options.toTypedArray()) { _, which -> onSelect(which) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun input(
        activity: Activity,
        title: String,
        initial: String = "",
        actionLabel: String,
        onSubmit: (String) -> Unit
    ) {
        if (activity.isFinishing) return
        val field = EditText(activity).apply {
            setText(initial)
            setTextColor(Color.rgb(31, 41, 55))
            setHintTextColor(Color.rgb(120, 132, 146))
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setSelection(text.length)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(field)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(actionLabel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = field.text.toString().trim()
                if (value.isNotBlank()) {
                    dialog.dismiss()
                    onSubmit(value)
                } else {
                    field.error = "Enter a value"
                }
            }
        }
        dialog.show()
    }

    fun confirm(activity: Activity, title: String, message: String, actionLabel: String, onConfirm: () -> Unit) {
        if (activity.isFinishing) return
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(actionLabel) { _, _ -> onConfirm() }
            .show()
    }
}
