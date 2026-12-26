package dev.mahim.marchix

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.net.URLConnection
import java.util.Locale

/**
 * Shared file hand-off and graphical app picker for both MArchix browsing modes.
 */
object FileOpenSupport {
    private val knownMimeTypes = mapOf(
        "pdf" to "application/pdf", "apk" to "application/vnd.android.package-archive",
        "zip" to "application/zip", "rar" to "application/vnd.rar", "7z" to "application/x-7z-compressed",
        "tar" to "application/x-tar", "gz" to "application/gzip", "tgz" to "application/gzip",
        "bz2" to "application/x-bzip2", "xz" to "application/x-xz", "zst" to "application/zstd",
        "cpio" to "application/x-cpio", "ar" to "application/x-archive",
        "txt" to "text/plain", "log" to "text/plain", "md" to "text/markdown",
        "csv" to "text/csv", "tsv" to "text/tab-separated-values", "html" to "text/html",
        "htm" to "text/html", "css" to "text/css", "js" to "text/javascript",
        "json" to "application/json", "xml" to "application/xml", "yaml" to "application/yaml",
        "yml" to "application/yaml", "rtf" to "application/rtf",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "odt" to "application/vnd.oasis.opendocument.text",
        "ods" to "application/vnd.oasis.opendocument.spreadsheet",
        "odp" to "application/vnd.oasis.opendocument.presentation",
        "epub" to "application/epub+zip", "mobi" to "application/x-mobipocket-ebook",
        "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg",
        "gif" to "image/gif", "webp" to "image/webp", "bmp" to "image/bmp",
        "svg" to "image/svg+xml", "heic" to "image/heic", "heif" to "image/heif",
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac",
        "wav" to "audio/wav", "ogg" to "audio/ogg", "flac" to "audio/flac",
        "opus" to "audio/opus", "mid" to "audio/midi", "midi" to "audio/midi",
        "mp4" to "video/mp4", "m4v" to "video/x-m4v", "mkv" to "video/x-matroska",
        "webm" to "video/webm", "avi" to "video/x-msvideo", "mov" to "video/quicktime",
        "3gp" to "video/3gpp", "mpeg" to "video/mpeg", "mpg" to "video/mpeg",
        "apkx" to "application/octet-stream", "dex" to "application/octet-stream",
        "db" to "application/x-sqlite3", "sqlite" to "application/x-sqlite3",
        "sql" to "application/sql", "wasm" to "application/wasm",
        "ttf" to "font/ttf", "otf" to "font/otf", "woff" to "font/woff",
        "woff2" to "font/woff2", "obj" to "model/obj", "stl" to "model/stl",
        "glb" to "model/gltf-binary", "gltf" to "model/gltf+json"
    )

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun open(context: Context, sourceUri: Uri, displayName: String) {
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            .takeIf { it.matches(Regex("[a-z0-9]{1,12}")) }.orEmpty()
        val resolverType = runCatching { context.contentResolver.getType(sourceUri) }.getOrNull()
        val mappedType = knownMimeTypes[ext]
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: URLConnection.guessContentTypeFromName(displayName)
        val mime = sequenceOf(mappedType, resolverType)
            .firstOrNull { !it.isNullOrBlank() && it != "application/octet-stream" }
            ?: "*/*"

        val staged = File.createTempFile("marchix_open_", if (ext.isNotEmpty()) ".$ext" else ".bin", context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(sourceUri)
                ?: throw IllegalStateException("MArchix cannot read this file")
            input.use { stream ->
                FileOutputStream(staged, false).use { output -> stream.copyTo(output) }
            }
            val contentUri = FileProvider.getUriForFile(
                context, context.packageName + ".fileprovider", staged
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, mime)
                clipData = android.content.ClipData.newUri(
                    context.contentResolver, displayName.ifBlank { "MArchix file" }, contentUri
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            showAppPicker(context, intent, displayName, mime, staged)
        } catch (e: Exception) {
            staged.delete()
            throw e
        }
    }

    private fun showAppPicker(
        context: Context,
        baseIntent: Intent,
        displayName: String,
        mime: String,
        stagedFile: File
    ) {
        val pm = context.packageManager
        val handlers = try {
            pm.queryIntentActivities(baseIntent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                .distinctBy { it.activityInfo.packageName }
                .sortedBy { it.loadLabel(pm).toString().lowercase(Locale.ROOT) }
        } catch (_: Exception) { emptyList() }

        if (handlers.isEmpty()) {
            stagedFile.delete()
            throw ActivityNotFoundException("No installed app can open this file ($mime)")
        }

        val density = context.resources.displayMetrics.density
        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 12))
            setBackgroundColor(Color.WHITE)
        }
        val heading = TextView(context).apply {
            text = "Open with"
            textSize = 19f
            setTextColor(Color.rgb(28, 42, 58))
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(context, 8), 0, dp(context, 3))
        }
        outer.addView(heading)
        val subtitle = TextView(context).apply {
            text = displayName
            textSize = 12f
            setTextColor(Color.rgb(105, 119, 135))
            maxLines = 2
            setPadding(0, 0, 0, dp(context, 12))
        }
        outer.addView(subtitle)

        val scroll = ScrollView(context).apply { isFillViewport = true }
        val grid = GridLayout(context).apply {
            columnCount = 3
            useDefaultMargins = false
            alignmentMode = GridLayout.ALIGN_BOUNDS
        }
        val screenWidth = context.resources.displayMetrics.widthPixels
        val horizontalPadding = dp(context, 32)
        val cellWidth = ((screenWidth - horizontalPadding) / 3).coerceAtLeast(dp(context, 84))

        lateinit var pickerDialog: AlertDialog
        handlers.forEach { resolveInfo ->
            val appName = resolveInfo.loadLabel(pm)?.toString()
                ?.takeIf { it.isNotBlank() } ?: resolveInfo.activityInfo.packageName
            val tile = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(context, 5), dp(context, 12), dp(context, 5), dp(context, 12))
                background = GradientDrawable().apply {
                    setColor(Color.rgb(247, 250, 253))
                    cornerRadius = dp(context, 14).toFloat()
                    setStroke(dp(context, 1), Color.rgb(230, 237, 245))
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    try {
                        val launchIntent = Intent(baseIntent).apply {
                            component = android.content.ComponentName(
                                resolveInfo.activityInfo.packageName,
                                resolveInfo.activityInfo.name
                            )
                        }
                        context.startActivity(launchIntent)
                        // Keep the staged file available to the selected viewer.
                    } catch (e: Exception) {
                        android.widget.Toast.makeText(
                            context, "Could not open with $appName: ${e.message ?: "unknown error"}",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                    if (::pickerDialog.isInitialized) pickerDialog.dismiss()
                }
            }
            val icon = ImageView(context).apply {
                setImageDrawable(resolveInfo.loadIcon(pm))
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            tile.addView(icon, LinearLayout.LayoutParams(dp(context, 46), dp(context, 46)))
            val label = TextView(context).apply {
                text = appName
                textSize = 11f
                setTextColor(Color.rgb(39, 52, 68))
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(context, 7), 0, 0)
            }
            tile.addView(label, LinearLayout.LayoutParams(-1, -2))
            grid.addView(tile, GridLayout.LayoutParams().apply {
                width = cellWidth
                height = dp(context, 106)
                setMargins(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3))
            })
        }
        scroll.addView(grid)
        outer.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        pickerDialog = AlertDialog.Builder(context)
            .setView(outer)
            .setNegativeButton("Cancel") { _, _ -> stagedFile.delete() }
            .create()
        pickerDialog.setOnDismissListener {
            // The selected app receives its own read grant; retain the cache copy for that app.
        }
        pickerDialog.show()
        pickerDialog.window?.setLayout(
            (screenWidth * 0.94f).toInt(),
            (context.resources.displayMetrics.heightPixels * 0.72f).toInt()
        )
    }

}
