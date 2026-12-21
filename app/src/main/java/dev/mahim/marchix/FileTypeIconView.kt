package dev.mahim.marchix

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/**
 * Small, consistent file glyphs for the browser and home screen.
 * Folder icons use the familiar warm folder colour; other files stay neutral.
 */
class FileTypeIconView(
    context: Context,
    extension: String = "",
    directory: Boolean = false,
    private val kindOverride: String? = null
) : View(context) {
    private var extension = extension
    private var directory = directory
    private var kind = (kindOverride ?: extension.lowercase()).removePrefix(".")
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val folderColor = Color.rgb(239, 165, 48)
    private val folderLight = Color.rgb(255, 196, 91)
    private val paper = Color.rgb(250, 251, 252)
    private val outline = Color.rgb(139, 149, 160)
    private val accent: Int
        get() = when (kind) {
            "image", "png", "jpg", "jpeg", "webp", "gif", "bmp" -> Color.rgb(48, 145, 194)
            "video", "mp4", "mkv", "webm", "avi", "mov" -> Color.rgb(111, 111, 190)
            "audio", "mp3", "wav", "ogg", "m4a", "flac" -> Color.rgb(43, 151, 126)
            "zip", "rar", "7z", "tar", "gz", "archive" -> Color.rgb(190, 132, 47)
            "apk", "apps" -> Color.rgb(54, 145, 93)
            "pdf" -> Color.rgb(196, 76, 76)
            "download" -> Color.rgb(44, 126, 198)
            else -> Color.rgb(104, 119, 135)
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
        val scale = side / 48f
        canvas.save()
        canvas.translate((width - side) / 2f, (height - side) / 2f)
        canvas.scale(scale, scale)

        paint.style = Paint.Style.FILL
        paint.strokeWidth = 1.8f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND

        if (directory || kind == "folder") {
            val back = Path().apply {
                moveTo(4f, 12f); lineTo(18f, 12f); lineTo(22f, 16f)
                lineTo(43f, 16f); lineTo(43f, 37f); quadTo(43f, 40f, 40f, 40f)
                lineTo(7f, 40f); quadTo(4f, 40f, 4f, 37f); close()
            }
            paint.color = folderColor
            canvas.drawPath(back, paint)
            val front = Path().apply {
                moveTo(4f, 19f); lineTo(43f, 19f); lineTo(40f, 37f)
                quadTo(40f, 40f, 37f, 40f); lineTo(8f, 40f)
                quadTo(5f, 40f, 5f, 37f); close()
            }
            paint.color = folderLight
            canvas.drawPath(front, paint)
        } else if (kind == "storage" || kind == "drive") {
            paint.color = Color.rgb(36, 126, 190)
            canvas.drawRoundRect(4f, 9f, 44f, 39f, 5f, 5f, paint)
            paint.color = Color.rgb(226, 242, 255)
            canvas.drawRoundRect(8f, 14f, 40f, 34f, 3f, 3f, paint)
            paint.color = Color.rgb(36, 126, 190)
            canvas.drawRoundRect(12f, 18f, 36f, 30f, 2f, 2f, paint)
            paint.color = Color.WHITE
            canvas.drawCircle(15f, 24f, 1.5f, paint)
            canvas.drawCircle(21f, 24f, 1.5f, paint)
            canvas.drawCircle(27f, 24f, 1.5f, paint)
        } else if (kind == "download") {
            paint.color = accent
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3f
            canvas.drawLine(24f, 6f, 24f, 29f, paint)
            canvas.drawLine(15f, 21f, 24f, 30f, paint)
            canvas.drawLine(24f, 30f, 33f, 21f, paint)
            canvas.drawLine(9f, 37f, 39f, 37f, paint)
        } else {
            val document = Path().apply {
                moveTo(11f, 5f); lineTo(29f, 5f); lineTo(38f, 14f)
                lineTo(38f, 41f); quadTo(38f, 43f, 35f, 43f)
                lineTo(11f, 43f); quadTo(9f, 43f, 9f, 41f)
                lineTo(9f, 8f); quadTo(9f, 5f, 11f, 5f); close()
            }
            paint.color = paper
            canvas.drawPath(document, paint)
            paint.color = outline
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.7f
            canvas.drawPath(document, paint)
            canvas.drawLine(29f, 6f, 29f, 14f, paint)
            canvas.drawLine(29f, 14f, 37f, 14f, paint)

            paint.color = accent
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.2f
            when (kind) {
                "image", "png", "jpg", "jpeg", "webp", "gif", "bmp" -> {
                    canvas.drawCircle(18f, 21f, 3f, paint)
                    canvas.drawLine(14f, 34f, 21f, 27f, paint)
                    canvas.drawLine(21f, 27f, 27f, 33f, paint)
                    canvas.drawLine(27f, 33f, 33f, 26f, paint)
                }
                "video", "mp4", "mkv", "webm", "avi", "mov" -> {
                    paint.style = Paint.Style.FILL
                    val play = Path().apply { moveTo(19f, 20f); lineTo(31f, 26f); lineTo(19f, 33f); close() }
                    canvas.drawPath(play, paint)
                }
                "audio", "mp3", "wav", "ogg", "m4a", "flac" -> {
                    canvas.drawLine(25f, 18f, 25f, 34f, paint)
                    canvas.drawLine(25f, 18f, 33f, 15f, paint)
                    canvas.drawLine(33f, 15f, 33f, 30f, paint)
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(21f, 35f, 4f, paint)
                    canvas.drawCircle(29f, 31f, 4f, paint)
                }
                "pdf" -> {
                    paint.textSize = 8f
                    paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                    paint.style = Paint.Style.FILL
                    canvas.drawText("PDF", 15f, 34f, paint)
                }
                "apk", "apps" -> {
                    paint.style = Paint.Style.STROKE
                    canvas.drawLine(18f, 22f, 14f, 17f, paint)
                    canvas.drawLine(30f, 22f, 34f, 17f, paint)
                    canvas.drawRoundRect(16f, 21f, 32f, 34f, 4f, 4f, paint)
                }
                "zip", "rar", "7z", "tar", "gz", "archive" -> {
                    canvas.drawLine(24f, 18f, 24f, 35f, paint)
                    canvas.drawLine(21f, 22f, 27f, 22f, paint)
                    canvas.drawLine(21f, 28f, 27f, 28f, paint)
                }
                else -> {
                    canvas.drawLine(16f, 23f, 31f, 23f, paint)
                    canvas.drawLine(16f, 29f, 31f, 29f, paint)
                    canvas.drawLine(16f, 35f, 27f, 35f, paint)
                }
            }
        }
        if (!directory && kind !in setOf("image", "video", "audio", "pdf", "apk", "apps", "zip", "rar", "7z", "tar", "gz", "archive", "download", "storage", "drive")) {
            val suffix = extension.removePrefix(".").uppercase().take(4)
            if (suffix.isNotBlank()) {
                paint.style = Paint.Style.FILL
                paint.color = accent
                canvas.drawRoundRect(10f, 31f, 38f, 41f, 2f, 2f, paint)
                paint.color = Color.WHITE
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = if (suffix.length > 3) 6.5f else 7.5f
                paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                canvas.drawText(suffix, 24f, 38.5f, paint)
            }
        }
        canvas.restore()
    }
}
