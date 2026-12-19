package dev.mahim.marchix

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.InputStream
import java.net.URLConnection

object TabFileOperations {
    fun copyInto(context: Context, sourceValue: String, destinationValue: String, move: Boolean): Boolean {
        val source = normalize(sourceValue)
        val destination = normalize(destinationValue)
        val destinationFile = fileFor(destination)
        val destinationDoc = documentFor(context, destination)
        val copied = when {
            destinationFile != null && !isProtected(destinationFile.path) -> {
                if (!destinationFile.exists() && !destinationFile.mkdirs()) false
                else copyToFile(context, source, destinationFile)
            }
            destinationDoc?.isDirectory == true -> copyToDocument(context, source, destinationDoc)
            else -> false
        }
        if (copied && move && !isProtectedSource(source)) deleteSource(context, source)
        return copied
    }

    private fun normalize(value: String): Uri =
        if (value.startsWith("content://") || value.startsWith("file://")) Uri.parse(value) else Uri.fromFile(File(value))
    private fun fileFor(uri: Uri): File? = if (uri.scheme == "file") uri.path?.let(::File) else null
    private fun documentFor(context: Context, uri: Uri): DocumentFile? = try {
        if (uri.scheme != "content") null
        else if (DocumentsContract.isTreeUri(uri)) DocumentFile.fromTreeUri(context, uri)
        else DocumentFile.fromSingleUri(context, uri)
    } catch (_: Exception) { null }

    private fun sourceName(context: Context, uri: Uri): String =
        fileFor(uri)?.name ?: documentFor(context, uri)?.name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    private fun isDirectory(context: Context, uri: Uri): Boolean =
        fileFor(uri)?.isDirectory ?: (documentFor(context, uri)?.isDirectory == true)

    private fun children(context: Context, uri: Uri): List<Uri> {
        fileFor(uri)?.let { return it.listFiles()?.map { child -> Uri.fromFile(child) } ?: emptyList() }
        return documentFor(context, uri)?.listFiles()?.map { it.uri } ?: emptyList()
    }

    private fun input(context: Context, uri: Uri): InputStream? {
        fileFor(uri)?.let { return try { it.inputStream().buffered() } catch (_: Exception) { null } }
        return try { context.contentResolver.openInputStream(uri) } catch (_: Exception) { null }
    }

    private fun copyToFile(context: Context, source: Uri, parent: File): Boolean {
        val name = uniqueFileName(parent, sourceName(context, source))
        val target = File(parent, name)
        if (isDirectory(context, source)) {
            if (!target.mkdirs()) return false
            return children(context, source).all { copyToFile(context, it, target) }
        }
        val stream = input(context, source) ?: return false
        return try {
            stream.use { src -> target.outputStream().buffered().use { dst -> src.copyTo(dst) } }
            true
        } catch (_: Exception) { target.delete(); false }
    }

    private fun copyToDocument(context: Context, source: Uri, parent: DocumentFile): Boolean {
        val name = uniqueDocumentName(parent, sourceName(context, source))
        if (isDirectory(context, source)) {
            val target = parent.createDirectory(name) ?: return false
            return children(context, source).all { copyToDocument(context, it, target) }
        }
        val mime = URLConnection.guessContentTypeFromName(name) ?: "application/octet-stream"
        val target = parent.createFile(mime, name) ?: return false
        val stream = input(context, source) ?: run { target.delete(); return false }
        return try {
            stream.use { src ->
                context.contentResolver.openOutputStream(target.uri, "w")?.use { dst -> src.copyTo(dst) }
                    ?: throw IllegalStateException("Cannot open destination stream")
            }
            true
        } catch (_: Exception) { target.delete(); false }
    }

    private fun uniqueFileName(parent: File, original: String): String {
        if (!File(parent, original).exists()) return original
        val dot = original.lastIndexOf('.').takeIf { it > 0 } ?: original.length
        val base = original.substring(0, dot); val ext = original.substring(dot)
        var n = 1
        while (File(parent, "$base ($n)$ext").exists()) n++
        return "$base ($n)$ext"
    }

    private fun uniqueDocumentName(parent: DocumentFile, original: String): String {
        if (parent.findFile(original) == null) return original
        val dot = original.lastIndexOf('.').takeIf { it > 0 } ?: original.length
        val base = original.substring(0, dot); val ext = original.substring(dot)
        var n = 1
        while (parent.findFile("$base ($n)$ext") != null) n++
        return "$base ($n)$ext"
    }

    private fun isProtected(path: String): Boolean {
        val p = try { File(path).canonicalPath } catch (_: Exception) { path }
        return listOf("/system", "/system_ext", "/vendor", "/product", "/proc", "/sys", "/dev", "/data")
            .any { p == it || p.startsWith("$it/") }
    }
    private fun isProtectedSource(uri: Uri): Boolean = fileFor(uri)?.path?.let(::isProtected) == true
    private fun deleteSource(context: Context, uri: Uri) {
        fileFor(uri)?.let { it.deleteRecursively(); return }
        documentFor(context, uri)?.delete()
    }
}
