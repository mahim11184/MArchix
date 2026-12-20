package dev.mahim.marchix

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.DirectoryStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.DosFileAttributes
import java.nio.file.FileSystems
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.swing.filechooser.FileSystemView
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.name

data class DriveInfo(
    val root: Path,
    val label: String,
    val type: String,
    val totalBytes: Long,
    val freeBytes: Long
)

data class QuickLocation(val name: String, val path: Path)

data class FileEntry(
    val path: Path,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modifiedMillis: Long,
    val hidden: Boolean,
    val system: Boolean,
    val extension: String,
    val zipEntry: Boolean = false
)

class WindowsFileEngine {
    private val fileSystemView = FileSystemView.getFileSystemView()

    suspend fun drives(): List<DriveInfo> = withContext(Dispatchers.IO) {
        FileSystems.getDefault().rootDirectories.mapNotNull { root ->
            try {
                val file = root.toFile()
                val store = Files.getFileStore(root)
                DriveInfo(
                    root = root,
                    label = runCatching { fileSystemView.getSystemDisplayName(file) }.getOrNull()
                        ?.takeIf { it.isNotBlank() } ?: root.toString(),
                    type = runCatching { fileSystemView.getSystemTypeDescription(file) }.getOrNull()
                        ?: store.type(),
                    totalBytes = store.totalSpace,
                    freeBytes = store.usableSpace
                )
            } catch (_: Exception) { null }
        }
    }

    suspend fun quickLocations(): List<QuickLocation> = withContext(Dispatchers.IO) {
        val home = Path.of(System.getProperty("user.home"))
        listOf(
            "Desktop" to home.resolve("Desktop"),
            "Documents" to home.resolve("Documents"),
            "Downloads" to home.resolve("Downloads"),
            "Pictures" to home.resolve("Pictures"),
            "Music" to home.resolve("Music"),
            "Videos" to home.resolve("Videos")
        ).map { QuickLocation(it.first, it.second) }.filter { Files.isDirectory(it.path) }
    }

    suspend fun list(path: Path, showHidden: Boolean = true): List<FileEntry> = withContext(Dispatchers.IO) {
        if (!Files.isDirectory(path)) throw IOException("Not a folder: $path")
        val result = ArrayList<FileEntry>()
        Files.newDirectoryStream(path).use { stream: DirectoryStream<Path> ->
            for (child in stream) {
                try {
                    val basic = Files.readAttributes(child, BasicFileAttributes::class.java)
                    val dos = runCatching { Files.readAttributes(child, DosFileAttributes::class.java) }.getOrNull()
                    val hidden = dos?.isHidden ?: runCatching { Files.isHidden(child) }.getOrDefault(false)
                    val system = dos?.isSystem ?: false
                    if (!showHidden && (hidden || system)) continue
                    result += FileEntry(
                        path = child,
                        name = child.fileName?.toString() ?: child.toString(),
                        isDirectory = basic.isDirectory,
                        size = if (basic.isRegularFile) basic.size() else 0L,
                        modifiedMillis = basic.lastModifiedTime().toMillis(),
                        hidden = hidden,
                        system = system,
                        extension = if (basic.isRegularFile) child.extension.lowercase() else ""
                    )
                } catch (_: AccessDeniedException) {
                    // Ignore individual protected entries; keep the rest of the directory usable.
                } catch (_: IOException) {
                    // A removable drive may disappear while it is being listed.
                }
            }
        }
        result.sortedWith(compareBy<FileEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
    }

    suspend fun copy(source: Path, destination: Path, replace: Boolean = false) = withContext(Dispatchers.IO) {
        val target = safeTarget(source, destination)
        if (Files.isDirectory(source)) {
            Files.walkFileTree(source, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val out = target.resolve(source.relativize(dir))
                    Files.createDirectories(out)
                    return FileVisitResult.CONTINUE
                }
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val out = target.resolve(source.relativize(file))
                    if (replace) Files.copy(file, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES)
                    else Files.copy(file, out, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES)
                    return FileVisitResult.CONTINUE
                }
            })
        } else {
            if (replace) Files.copy(source, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES)
            else Files.copy(source, target, java.nio.file.StandardCopyOption.COPY_ATTRIBUTES)
        }
    }

    suspend fun move(source: Path, destination: Path, replace: Boolean = false) = withContext(Dispatchers.IO) {
        val target = safeTarget(source, destination)
        if (replace) Files.move(source, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        else Files.move(source, target)
    }

    suspend fun rename(source: Path, newName: String): Path = withContext(Dispatchers.IO) {
        require(newName.isNotBlank() && newName != "." && newName != ".." && !newName.contains('/') && !newName.contains('\\')) {
            "Invalid file name"
        }
        val target = source.resolveSibling(newName)
        Files.move(source, target)
        target
    }

    suspend fun delete(path: Path, permanent: Boolean) = withContext(Dispatchers.IO) {
        if (!permanent && Desktop.isDesktopSupported()) {
            val desktop = Desktop.getDesktop()
            if (desktop.isSupported(Desktop.Action.MOVE_TO_TRASH) && desktop.moveToTrash(path.toFile())) return@withContext
        }
        if (!permanent) throw IOException("Windows Recycle Bin is unavailable. Use Shift+Delete to permanently delete.")
        deleteRecursively(path)
    }

    private fun deleteRecursively(path: Path) {
        if (!Files.exists(path)) return
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file); return FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.delete(dir); return FileVisitResult.CONTINUE
            }
        })
    }

    suspend fun createFolder(parent: Path, name: String): Path = withContext(Dispatchers.IO) {
        Files.createDirectory(validChild(parent, name))
    }

    suspend fun createFile(parent: Path, name: String): Path = withContext(Dispatchers.IO) {
        Files.createFile(validChild(parent, name))
    }

    suspend fun open(path: Path) = withContext(Dispatchers.IO) {
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            throw IOException("Opening files with the default Windows app is not supported on this system.")
        }
        Desktop.getDesktop().open(path.toFile())
    }

    suspend fun zipBrowse(zipPath: Path): List<FileEntry> = withContext(Dispatchers.IO) {
        ZipFile(zipPath.toFile()).use { zip ->
            zip.entries().asSequence().map { entry ->
                FileEntry(
                    path = zipPath.resolve(entry.name.trimEnd('/')),
                    name = entry.name,
                    isDirectory = entry.isDirectory,
                    size = entry.size.coerceAtLeast(0),
                    modifiedMillis = entry.time.takeIf { it > 0 } ?: 0L,
                    hidden = false,
                    system = false,
                    extension = entry.name.substringAfterLast('.', "").lowercase(),
                    zipEntry = true
                )
            }.toList()
        }
    }

    suspend fun extractZip(zipPath: Path, destination: Path, onProgress: suspend (Int) -> Unit = {}) = withContext(Dispatchers.IO) {
        ZipFile(zipPath.toFile()).use { zip ->
            val entries = zip.entries().asSequence().toList()
            val root = destination.toAbsolutePath().normalize()
            entries.forEachIndexed { index, entry ->
                val output = root.resolve(entry.name).normalize()
                if (!output.startsWith(root)) throw IOException("Unsafe ZIP entry path: ${entry.name}")
                if (entry.isDirectory) Files.createDirectories(output)
                else {
                    Files.createDirectories(output.parent)
                    zip.getInputStream(entry).use { input -> Files.newOutputStream(output).use { out -> input.copyTo(out) } }
                }
                withContext(Dispatchers.Main) { onProgress(((index + 1) * 100) / entries.size.coerceAtLeast(1)) }
            }
        }
    }

    suspend fun createZip(sources: List<Path>, output: Path, onProgress: suspend (Int) -> Unit = {}) = withContext(Dispatchers.IO) {
        val allFiles = sources.flatMap { source ->
            if (Files.isDirectory(source)) Files.walk(source).use { stream -> stream.filter { Files.isRegularFile(it) }.toList() } else listOf(source)
        }
        ZipOutputStream(Files.newOutputStream(output)).use { zip ->
            allFiles.forEachIndexed { index, file ->
                val base = file.parent ?: file
                val entryName = if (sources.size == 1 && Files.isDirectory(sources.first())) {
                    sources.first().relativize(file).toString().replace('\\', '/')
                } else file.fileName.toString()
                zip.putNextEntry(ZipEntry(entryName))
                Files.newInputStream(file).use { it.copyTo(zip) }
                zip.closeEntry()
                withContext(Dispatchers.Main) { onProgress(((index + 1) * 100) / allFiles.size.coerceAtLeast(1)) }
            }
        }
    }

    private fun safeTarget(source: Path, destination: Path): Path {
        val target = destination.resolve(source.fileName)
        if (Files.isDirectory(source) && destination.toAbsolutePath().normalize().startsWith(source.toAbsolutePath().normalize())) {
            throw IOException("Cannot copy or move a folder into itself.")
        }
        return target
    }

    private fun validChild(parent: Path, name: String): Path {
        require(name.isNotBlank() && name != "." && name != ".." && !name.contains('/') && !name.contains('\\')) { "Invalid name" }
        return parent.resolve(name)
    }
}
