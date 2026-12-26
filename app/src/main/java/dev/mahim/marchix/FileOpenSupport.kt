package dev.mahim.marchix

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.net.URLConnection
import java.util.Locale

/**
 * Shared, safe file hand-off for both MArchix browsing modes.
 * Files are copied into MArchix cache and exposed through a read-only FileProvider URI,
 * so external apps never receive inaccessible raw file:// or foreign SAF URIs.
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

        val suffix = if (ext.isNotEmpty()) ".$ext" else ".bin"
        val staged = File.createTempFile("marchix_open_", suffix, context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(sourceUri)
                ?: throw IllegalStateException("MArchix cannot read this file")
            input.use { stream ->
                FileOutputStream(staged, false).use { output -> stream.copyTo(output) }
            }
            val contentUri = FileProvider.getUriForFile(
                context, context.packageName + ".fileprovider", staged
            )
            val action = if (ext == "apk") Intent.ACTION_INSTALL_PACKAGE else Intent.ACTION_VIEW
            val viewIntent = Intent(action).apply {
                setDataAndType(contentUri, if (ext == "apk") "application/vnd.android.package-archive" else mime)
                clipData = android.content.ClipData.newUri(
                    context.contentResolver, displayName.ifBlank { "MArchix file" }, contentUri
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(
                Intent.createChooser(viewIntent, "Open with")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (e: ActivityNotFoundException) {
            staged.delete()
            throw IllegalStateException("No installed app supports this file type ($mime)", e)
        } catch (e: Exception) {
            staged.delete()
            throw e
        }
    }
}
