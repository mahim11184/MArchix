package dev.mahim.marchix

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/**
 * Crisp, scalable file-type artwork. No emoji glyphs or external icon packs.
 */
class FileTypeIconView(
    context: Context,
    extension: String = "",
    directory: Boolean = false,
    private val kindOverride: String? = null
) : View(context) {
    private var extension = extension
    private var directory = directory
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var kind = (kindOverride ?: extension.lowercase()).removePrefix(".")
    private val accent: Int get() = when {
        directory || kind == "folder" -> Color.rgb(255, 190, 78)
        kind in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "image") -> Color.rgb(75, 177, 231)
        kind in setOf("mp4", "mkv", "webm", "avi", "mov", "video") -> Color.rgb(183, 130, 245)
        kind in setOf("mp3", "wav", "ogg", "m4a", "flac", "audio") -> Color.rgb(55, 197, 169)
        kind in setOf("zip", "rar", "7z", "tar", "gz", "archive") -> Color.rgb(235, 166, 76)
        kind == "apk" || kind == "apps" -> Color.rgb(83, 194, 132)
        kind == "pdf" -> Color.rgb(241, 105, 111)
        kind in setOf("xml", "json", "kt", "java", "js", "css", "sh", "py", "code") -> Color.rgb(107, 153, 240)
        kind == "download" -> Color.rgb(80, 166, 240)
        else -> Color.rgb(139, 163, 190)
    }

    fun setFileType(value: String, isDirectory: Boolean) {
        extension = value
        directory = isDirectory
        kind = (kindOverride ?: value.lowercase()).removePrefix(".")
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = minOf(width, height).toFloat()
        if (side <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val size = side * 0.88f
        val box = RectF(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(34, accent ushr 16 and 255, accent ushr 8 and 255, accent and 255)
        canvas.drawRoundRect(box, size * .27f, size * .27f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f * density
        paint.color = Color.argb(100, accent ushr 16 and 255, accent ushr 8 and 255, accent and 255)
        canvas.drawRoundRect(box, size * .27f, size * .27f, paint)

        canvas.save()
        canvas.translate(cx, cy)
        val scale = size / 48f
        canvas.scale(scale, scale)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.4f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = accent
        if (kind == "storage") {
            paint.style = Paint.Style.FILL
            paint.color = accent
            canvas.drawRoundRect(-19f, -13f, 19f, 15f, 5f, 5f, paint)
            paint.color = Color.rgb(226, 239, 251)
            canvas.drawRoundRect(-15f, -8f, 15f, 11f, 3f, 3f, paint)
            paint.color = accent
            canvas.drawCircle(-9f, 6f, 2f, paint)
            canvas.drawCircle(9f, 6f, 2f, paint)
        } else if (directory || kind == "folder") {
            val folder = Path().apply {
                moveTo(-19f, -9f); lineTo(-5f, -9f); lineTo(0f, -4f)
                lineTo(19f, -4f); quadraticTo(21f, -4f, 21f, -1f)
                lineTo(18f, 15f); quadraticTo(18f, 18f, 15f, 18f)
                lineTo(-16f, 18f); quadraticTo(-20f, 18f, -20f, 14f)
                lineTo(-20f, -6f); quadraticTo(-20f, -9f, -19f, -9f); close()
            }
            paint.style = Paint.Style.FILL
            canvas.drawPath(folder, paint)
            paint.color = Color.argb(100, 255, 255, 255)
            canvas.drawLine(-14f, 1f, 14f, 1f, paint)
        } else {
            val doc = Path().apply {
                moveTo(-13f, -20f); lineTo(5f, -20f); lineTo(15f, -10f)
                lineTo(15f, 19f); quadraticTo(15f, 21f, 12f, 21f)
                lineTo(-12f, 21f); quadraticTo(-15f, 21f, -15f, 18f)
                lineTo(-15f, -17f); quadraticTo(-15f, -20f, -13f, -20f); close()
            }
            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(226, 239, 251)
            canvas.drawPath(doc, paint)
            paint.style = Paint.Style.STROKE
            paint.color = accent
            canvas.drawPath(doc, paint)
            canvas.drawLine(5f, -19f, 5f, -10f, paint)
            canvas.drawLine(5f, -10f, 14f, -10f, paint)
            paint.strokeWidth = 1.8f
            canvas.drawLine(-8f, 1f, 8f, 1f, paint)
            canvas.drawLine(-8f, 7f, 8f, 7f, paint)
            canvas.drawLine(-8f, 13f, 4f, 13f, paint)
            if (kind in setOf("image", "png", "jpg", "jpeg", "webp", "gif", "bmp")) {
                paint.style = Paint.Style.FILL
                canvas.drawCircle(-6f, -6f, 2.5f, paint)
                paint.style = Paint.Style.STROKE
                canvas.drawLine(-9f, 0f, -3f, -5f, paint)
                canvas.drawLine(-3f, -5f, 2f, 0f, paint)
            } else if (kind in setOf("video", "mp4", "mkv", "webm", "avi", "mov")) {
                paint.style = Paint.Style.FILL
                paint.color = accent
                val play = Path().apply { moveTo(-3f, -5f); lineTo(7f, 0f); lineTo(-3f, 5f); close() }
                canvas.drawPath(play, paint)
            } else if (kind in setOf("audio", "mp3", "wav", "ogg", "m4a", "flac")) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.5f
                canvas.drawLine(0f, -5f, 0f, 9f, paint)
                canvas.drawLine(0f, -5f, 8f, -8f, paint)
                canvas.drawLine(8f, -8f, 8f, 5f, paint)
            } else if (kind == "pdf") {
                paint.style = Paint.Style.FILL
                paint.color = accent
                paint.textSize = 8f
                paint.typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
                canvas.drawText("PDF", -8f, 15f, paint)
            } else if (kind == "download") {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.4f
                canvas.drawLine(0f, -6f, 0f, 9f, paint)
                canvas.drawLine(-6f, 3f, 0f, 9f, paint)
                canvas.drawLine(0f, 9f, 6f, 3f, paint)
            } else if (kind == "apk" || kind == "apps") {
                paint.style = Paint.Style.FILL
                paint.color = accent
                canvas.drawCircle(0f, 5f, 4f, paint)
                canvas.drawLine(-6f, -2f, -10f, -7f, paint)
                canvas.drawLine(6f, -2f, 10f, -7f, paint)
            } else if (kind in setOf("zip", "rar", "7z", "tar", "gz", "archive")) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2f
                canvas.drawLine(0f, -7f, 0f, 13f, paint)
                canvas.drawLine(-3f, -3f, 3f, -3f, paint)
                canvas.drawLine(-3f, 3f, 3f, 3f, paint)
            }
        }
        canvas.restore()
    }
}
