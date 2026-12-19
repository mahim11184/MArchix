package dev.mahim.marchix
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.InputStream
import java.io.OutputStream

/** Persisted SAF access helper for Android/data and Android/obb. */
class SafStorageBridge(private val context: Context) {
    companion object {
        const val DATA_KEY = "android_data_tree_uri"
        const val OBB_KEY = "android_obb_tree_uri"
        fun initialUri(folder: String): Uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", if (folder == "data") "primary:Android/data" else "primary:Android/obb")
    }
    fun savedTree(folder: String): DocumentFile? {
        val key = if (folder == "data") DATA_KEY else OBB_KEY
        val uri = context.getSharedPreferences("marchix", Context.MODE_PRIVATE).getString(key, null)?.let(Uri::parse) ?: return null
        if (!context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }) return null
        return try { DocumentFile.fromTreeUri(context, uri)?.takeIf { it.exists() } } catch (_: Exception) { null }
    }
    fun remember(folder: String, result: Intent): Boolean {
        val uri = result.data ?: return false
        val expected = if (folder == "data") "primary:Android/data" else "primary:Android/obb"
        if (!DocumentsContract.getTreeDocumentId(uri).equals(expected, true)) return false
        val requested = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val flags = result.flags and requested
        if (flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) return false
        context.contentResolver.takePersistableUriPermission(uri, flags)
        context.getSharedPreferences("marchix", Context.MODE_PRIVATE).edit().putString(if (folder == "data") DATA_KEY else OBB_KEY, uri.toString()).apply()
        return true
    }
    fun openInput(uri: Uri): InputStream? = context.contentResolver.openInputStream(uri)
    fun openOutput(uri: Uri): OutputStream? = context.contentResolver.openOutputStream(uri)
}