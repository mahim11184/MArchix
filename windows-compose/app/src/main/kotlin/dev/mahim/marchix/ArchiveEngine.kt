package dev.mahim.marchix

import org.apache.commons.compress.archivers.ArchiveStreamFactory
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile

object ArchiveEngine {
    private val streamFormats = setOf("zip", "apk", "tar", "jar", "ar", "arj", "cpio", "dump")

    fun supports(extension: String): Boolean =
        extension.lowercase() in streamFormats + setOf("7z", "rar", "apk")

    fun list(archivePath: Path): List<FileEntry> {
        val extension = archivePath.fileName.toString().substringAfterLast('.', "").lowercase()
        return when (extension) {
            "7z" -> listSevenZip(archivePath)
            "rar" -> listRar(archivePath)
            else -> listStreamArchive(archivePath)
        }
    }

    private fun listStreamArchive(path: Path): List<FileEntry> {
        val result = ArrayList<FileEntry>()
        ArchiveStreamFactory().createArchiveInputStream(BufferedInputStream(Files.newInputStream(path))).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                result += FileEntry(
                    path.resolve(entry.name.trimEnd('/')), entry.name, entry.isDirectory,
                    entry.size.coerceAtLeast(0), 0L, false, false,
                    entry.name.substringAfterLast('.', "").lowercase(), true
                )
            }
        }
        return result
    }

    private fun listSevenZip(path: Path): List<FileEntry> {
        val result = ArrayList<FileEntry>()
        SevenZFile.builder().setFile(path.toFile()).get().use { archive ->
            while (true) {
                val entry = archive.nextEntry ?: break
                result += FileEntry(
                    path.resolve(entry.name), entry.name, entry.isDirectory,
                    entry.size.coerceAtLeast(0), entry.lastModifiedDate?.time ?: 0L,
                    false, false, entry.name.substringAfterLast('.', "").lowercase(), true
                )
            }
        }
        return result
    }

    private fun listRar(path: Path): List<FileEntry> {
        val junrar = runCatching { Class.forName("com.github.junrar.Junrar") }
            .getOrElse { throw IOException("RAR support library is unavailable", it) }
        val listMethod = junrar.methods.firstOrNull { it.name == "getContents" && it.parameterCount == 1 }
            ?: throw IOException("This RAR library version does not expose archive listing.")
        val contents = listMethod.invoke(null, path.toFile()) as? Iterable<*>
            ?: throw IOException("Unable to read RAR contents.")
        return contents.mapNotNull { item ->
            if (item == null) return@mapNotNull null
            val name = item.javaClass.methods.firstOrNull { it.name == "getFileName" && it.parameterCount == 0 }
                ?.invoke(item)?.toString() ?: return@mapNotNull null
            val directory = item.javaClass.methods.firstOrNull { it.name == "isDirectory" && it.parameterCount == 0 }
                ?.invoke(item) as? Boolean ?: false
            FileEntry(path.resolve(name), name, directory, 0L, 0L, false, false,
                name.substringAfterLast('.', "").lowercase(), true)
        }
    }

    fun extract(archivePath: Path, destination: Path, onProgress: (Int) -> Unit = {}) {
        val extension = archivePath.fileName.toString().substringAfterLast('.', "").lowercase()
        when (extension) {
            "7z" -> extractSevenZip(archivePath, destination, onProgress)
            "rar" -> extractRar(archivePath, destination)
            else -> extractStreamArchive(archivePath, destination, onProgress)
        }
    }

    private fun safeOutput(root: Path, entryName: String): Path {
        val output = root.resolve(entryName).normalize()
        if (!output.startsWith(root)) throw IOException("Unsafe archive entry path: $entryName")
        return output
    }

    private fun extractStreamArchive(path: Path, destination: Path, onProgress: (Int) -> Unit) {
        val root = destination.toAbsolutePath().normalize()
        Files.createDirectories(root)
        ArchiveStreamFactory().createArchiveInputStream(BufferedInputStream(Files.newInputStream(path))).use { input ->
            var count = 0
            while (true) {
                val entry = input.nextEntry ?: break
                val output = safeOutput(root, entry.name)
                if (entry.isDirectory) Files.createDirectories(output)
                else {
                    Files.createDirectories(output.parent)
                    Files.newOutputStream(output).use { out -> input.copyTo(out) }
                }
                count++
                onProgress(count)
            }
        }
    }

    private fun extractSevenZip(path: Path, destination: Path, onProgress: (Int) -> Unit) {
        val root = destination.toAbsolutePath().normalize()
        Files.createDirectories(root)
        SevenZFile.builder().setFile(path.toFile()).get().use { archive ->
            var count = 0
            while (true) {
                val entry = archive.nextEntry ?: break
                val output = safeOutput(root, entry.name)
                if (entry.isDirectory) Files.createDirectories(output)
                else {
                    Files.createDirectories(output.parent)
                    Files.newOutputStream(output).use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = archive.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                        }
                    }
                }
                count++
                onProgress(count)
            }
        }
    }

    private fun extractRar(path: Path, destination: Path) {
        val junrar = runCatching { Class.forName("com.github.junrar.Junrar") }
            .getOrElse { throw IOException("RAR support library is unavailable", it) }
        val method = junrar.methods.firstOrNull {
            it.name == "extract" && it.parameterCount == 2 &&
                it.parameterTypes[0] == File::class.java && it.parameterTypes[1] == File::class.java
        } ?: throw IOException("This RAR library version does not expose extraction.")
        method.invoke(null, path.toFile(), destination.toFile())
    }
}
