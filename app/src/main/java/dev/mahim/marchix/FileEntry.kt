package dev.mahim.marchix
import android.graphics.drawable.Drawable
import android.net.Uri
enum class EntrySource { STANDARD_FILE, VIRTUAL_NODE, PACKAGE_MANAGER_NODE, SAF_DOCUMENT }
data class FileEntry(val name: String, val path: String, val isDirectory: Boolean, val sourceType: EntrySource, val safUri: Uri? = null, val size: Long = 0L, val lastModified: Long = 0L, val subtitle: String? = null, val customIcon: Drawable? = null, val isReadOnly: Boolean = false, val isPermissionPrompt: Boolean = false)