package dev.mahim.marchix

import android.content.Context
import android.net.Uri
import net.lingala.zip4j.ZipFile
import java.io.File

object ArchiveExtractToTab {
    fun extractZip(context: Context, archiveValue: String, destinationValue: String, password: String? = null) {
        val archiveUri = Uri.parse(if (archiveValue.startsWith("content://") || archiveValue.startsWith("file://")) archiveValue else Uri.fromFile(File(archiveValue)).toString())
        val archiveTemp = File.createTempFile("marchix-archive-", ".zip", context.cacheDir)
        val extracted = File(context.cacheDir, "marchix-extract-${System.currentTimeMillis()}")
        try {
            val input = if (archiveUri.scheme == "file") File(archiveUri.path!!).inputStream()
                else context.contentResolver.openInputStream(archiveUri) ?: throw IllegalStateException("Cannot read archive")
            input.use { src -> archiveTemp.outputStream().use { dst -> src.copyTo(dst) } }
            val zip = if (password.isNullOrEmpty()) ZipFile(archiveTemp) else ZipFile(archiveTemp, password.toCharArray())
            val destinationUri = Uri.parse(if (destinationValue.startsWith("content://") || destinationValue.startsWith("file://")) destinationValue else Uri.fromFile(File(destinationValue)).toString())
            if (destinationUri.scheme == "file") {
                val destination = File(destinationUri.path!!)
                if (!destination.exists() && !destination.mkdirs()) throw IllegalStateException("Cannot create destination folder")
                zip.extractAll(destination.absolutePath)
            } else {
                if (!extracted.mkdirs()) throw IllegalStateException("Cannot create temporary extraction folder")
                zip.extractAll(extracted.absolutePath)
                val children = extracted.listFiles() ?: emptyArray()
                val copied = children.all { child ->
                    TabFileOperations.copyInto(context, Uri.fromFile(child).toString(), destinationUri.toString(), false)
                }
                if (!copied) throw IllegalStateException("Some extracted items could not be written to the SAF folder")
            }
        } finally {
            archiveTemp.delete()
            extracted.deleteRecursively()
        }
    }
}
