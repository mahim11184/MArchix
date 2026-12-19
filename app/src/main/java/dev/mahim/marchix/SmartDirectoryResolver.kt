package dev.mahim.marchix

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.storage.StorageManager
import java.io.File
import java.util.Locale

/** Direct File.listFiles first; virtual entries are returned only when it is null. */
class SmartDirectoryResolver(private val context: Context) {
    private val rootNames = listOf("data", "etc", "mnt", "proc", "product", "sdcard", "storage", "system", "system_ext", "vendor")

    fun list(path: String): List<FileEntry> {
        val p = try { File(path).canonicalPath } catch (_: Exception) { path }
        val direct = try { File(p).listFiles() } catch (_: SecurityException) { null } catch (_: Exception) { null }
        if (direct != null) return direct.map(::fromFile).sortedWith(compareByDescending<FileEntry> { it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
        return when (p) {
            "/" -> rootNames.mapNotNull { name -> File("/$name").takeIf { it.exists() }?.let { virtual(it, "System directory") } }
            "/data" -> listOf("/data/app", "/data/local/tmp").map(::File).filter { it.exists() }.map { virtual(it, "Restricted directory") }
            "/data/local" -> listOf(File("/data/local/tmp")).filter { it.exists() }.map { virtual(it, "Temporary directory") }
            "/data/app" -> installedApps()
            "/storage" -> storageVolumes()
            "/storage/emulated" -> listOf(File("/storage/emulated/0")).filter { it.exists() }.map { virtual(it, "Internal Storage") }
            "/mnt" -> mountedPaths()
            else -> emptyList()
        }
    }

    private fun fromFile(f: File) = FileEntry(f.name.ifBlank { f.path }, f.path, f.isDirectory, EntrySource.STANDARD_FILE, size = if (f.isFile) f.length() else 0L, lastModified = f.lastModified(), subtitle = if (f.isDirectory) "Folder" else "File", isReadOnly = protected(f.path))

    @Suppress("DEPRECATION")
    private fun installedApps(): List<FileEntry> = try {
        context.packageManager.getInstalledApplications(0).mapNotNull { app ->
            val source = app.sourceDir?.let(::File) ?: return@mapNotNull null
            if (!source.path.startsWith("/data/app/")) return@mapNotNull null
            val packageDir = source.parentFile ?: return@mapNotNull null
            val label = try { app.loadLabel(context.packageManager).toString() } catch (_: Exception) { app.packageName }
            FileEntry(packageDir.name, packageDir.path, true, EntrySource.PACKAGE_MANAGER_NODE, subtitle = "$label • ${app.packageName}", customIcon = try { app.loadIcon(context.packageManager) } catch (_: Exception) { null }, isReadOnly = true)
        }.distinctBy { it.path }.sortedBy { it.subtitle?.lowercase(Locale.ROOT) }
    } catch (_: Exception) { emptyList() }

    private fun storageVolumes(): List<FileEntry> {
        val found = linkedMapOf<String, String>()
        fun add(f: File?, label: String) { if (f != null && f.exists() && f.isDirectory) found.putIfAbsent(f.path, label) }
        add(File("/storage/emulated"), "Emulated storage")
        try {
            if (Build.VERSION.SDK_INT >= 30) context.getSystemService(StorageManager::class.java)?.storageVolumes?.forEach { v ->
                add(v.directory, if (v.isRemovable) "External SD card" else "Storage volume")
            }
        } catch (_: Exception) { }
        try {
            context.getExternalFilesDirs(null).filterNotNull().forEach { appDir ->
                var volume: File? = appDir
                repeat(4) { volume = volume?.parentFile }
                add(volume, "External storage")
            }
        } catch (_: Exception) { }
        return found.map { (path, label) -> virtual(File(path), label) }
    }

    private fun mountedPaths(): List<FileEntry> {
        val found = linkedMapOf<String, FileEntry>()
        try { File("/proc/mounts").useLines { lines -> lines.forEach { line ->
            val mount = line.split(Regex("\\s+")).getOrNull(1) ?: return@forEach
            if (mount.startsWith("/mnt/")) { val f = File(mount); if (f.exists() && f.isDirectory) found.putIfAbsent(f.path, virtual(f, "Mounted filesystem")) }
        } } } catch (_: Exception) { }
        if (found.isEmpty()) listOf("/mnt/sdcard", "/mnt/media_rw", "/mnt/vendor").forEach { p -> File(p).takeIf { it.exists() }?.let { found.putIfAbsent(p, virtual(it, "Mount point")) } }
        return found.values.toList()
    }

    private fun virtual(f: File, subtitle: String) = FileEntry(f.name.ifBlank { f.path }, f.path, true, EntrySource.VIRTUAL_NODE, subtitle = subtitle, isReadOnly = true)
    private fun protected(path: String) = listOf("/system", "/system_ext", "/vendor", "/product", "/etc", "/proc", "/data/app").any { path == it || path.startsWith("$it/") }
}