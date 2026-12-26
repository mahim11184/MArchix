package dev.mahim.marchix

import android.content.ContentResolver
import android.net.Uri
import net.lingala.zip4j.ZipFile
import org.apache.commons.compress.archivers.ArchiveEntry
import org.apache.commons.compress.archivers.ArchiveInputStream
import org.apache.commons.compress.archivers.ArchiveStreamFactory
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.compressors.CompressorStreamFactory
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

class UniversalArchive(private val resolver: ContentResolver, private val cacheDir: File) {
    enum class Format { ZIP, RAR, SEVEN_Z, TAR, AR, CPIO, GZIP, BZIP2, XZ, ZSTD, UNKNOWN }

    fun detect(uri: Uri): Format {
        val bytes = ByteArray(512)
        val count = resolver.openInputStream(uri)?.use { input ->
            var total = 0
            while (total < bytes.size) {
                val read = input.read(bytes, total, bytes.size - total)
                if (read < 0) break
                total += read
            }
            total
        } ?: return Format.UNKNOWN

        fun signature(vararg expected: Int): Boolean =
            count >= expected.size && expected.indices.all { (bytes[it].toInt() and 0xff) == expected[it] }

        return when {
            signature(0x50, 0x4b, 0x03, 0x04) ||
                signature(0x50, 0x4b, 0x05, 0x06) ||
                signature(0x50, 0x4b, 0x07, 0x08) -> Format.ZIP
            signature(0x52, 0x61, 0x72, 0x21, 0x1a, 0x07, 0x00) ||
                signature(0x52, 0x61, 0x72, 0x21, 0x1a, 0x07, 0x01) -> Format.RAR
            signature(0x37, 0x7a, 0xbc, 0xaf, 0x27, 0x1c) -> Format.SEVEN_Z
            signature(0x1f, 0x8b) -> Format.GZIP
            signature(0x42, 0x5a, 0x68) -> Format.BZIP2
            signature(0xfd, 0x37, 0x7a, 0x58, 0x5a, 0x00) -> Format.XZ
            signature(0x28, 0xb5, 0x2f, 0xfd) -> Format.ZSTD
            signature(0x21, 0x3c, 0x61, 0x72, 0x63, 0x68, 0x3e, 0x0a) -> Format.AR
            signature(0x30, 0x37, 0x30, 0x37, 0x30, 0x31) ||
                signature(0x30, 0x37, 0x30, 0x37, 0x30, 0x32) -> Format.CPIO
            count >= 512 && looksLikeTar(bytes) -> Format.TAR
            else -> Format.UNKNOWN
        }
    }

    fun extract(uri: Uri): File {
        val format = detect(uri)
        if (format == Format.UNKNOWN) throw IOException("Unknown archive signature")

        val root = File(cacheDir, "marchix_archive_${System.currentTimeMillis()}").canonicalFile
        if (!root.mkdirs()) throw IOException("Cannot create archive workspace")
        val staged = File(root, ".archive-source")

        try {
            val source = resolver.openInputStream(uri) ?: throw IOException("Cannot read archive")
            source.use { input -> FileOutputStream(staged).use { output -> input.copyTo(output) } }

            when (format) {
                Format.ZIP -> extractZip(staged, root)
                Format.SEVEN_Z -> extractSevenZip(staged, root)
                Format.RAR -> extractRar(staged, root)
                Format.TAR, Format.AR, Format.CPIO -> extractArchiveStream(FileInputStream(staged), root)
                Format.GZIP, Format.BZIP2, Format.XZ, Format.ZSTD -> extractCompressed(staged, root, uri, format)
                Format.UNKNOWN -> throw IOException("Unsupported archive format")
            }
            return root
        } catch (error: Exception) {
            root.deleteRecursively()
            if (error is IOException) throw IOException("Cannot extract ${format.name}: ${error.message}", error)
            throw IOException("Cannot extract ${format.name}: ${error.message}", error)
        } finally {
            staged.delete()
        }
    }

    private fun extractZip(file: File, root: File) {
        ZipFile(file).extractAll(root.absolutePath)
    }

    private fun extractSevenZip(file: File, root: File) {
        SevenZFile.builder().setFile(file).get().use { archive ->
            while (true) {
                val entry = archive.nextEntry ?: break
                val output = safeTarget(root, entry.name) ?: continue
                if (entry.isDirectory) {
                    output.mkdirs()
                } else {
                    output.parentFile?.mkdirs()
                    FileOutputStream(output).use { stream ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            val read = archive.read(buffer)
                            if (read < 0) break
                            stream.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
    }

    private fun extractArchiveStream(input: InputStream, root: File) {
        BufferedInputStream(input).use { buffered ->
            val archive: ArchiveInputStream<out ArchiveEntry> =
                ArchiveStreamFactory().createArchiveInputStream(buffered)
            archive.use { stream ->
                while (true) {
                    val entry = stream.nextEntry ?: break
                    val output = safeTarget(root, entry.name) ?: continue
                    if (entry.isDirectory) {
                        output.mkdirs()
                    } else {
                        output.parentFile?.mkdirs()
                        FileOutputStream(output).use { destination -> stream.copyTo(destination) }
                    }
                }
            }
        }
    }

    private fun extractCompressed(file: File, root: File, uri: Uri, format: Format) {
        val compressorName = when (format) {
            Format.GZIP -> CompressorStreamFactory.GZIP
            Format.BZIP2 -> CompressorStreamFactory.BZIP2
            Format.XZ -> CompressorStreamFactory.XZ
            Format.ZSTD -> CompressorStreamFactory.ZSTANDARD
            else -> throw IOException("Not a compressed stream")
        }

        val unpacked = File(root, ".marchix-decompressed")
        FileInputStream(file).use { raw ->
            BufferedInputStream(raw).use { buffered ->
                CompressorStreamFactory().createCompressorInputStream(compressorName, buffered).use { compressed ->
                    FileOutputStream(unpacked).use { output -> compressed.copyTo(output) }
                }
            }
        }

        if (format == Format.GZIP && looksLikeTarFile(unpacked)) {
            extractArchiveStream(FileInputStream(unpacked), root)
            unpacked.delete()
            return
        }

        val name = (uri.lastPathSegment ?: "decompressed.bin")
            .substringAfterLast('/')
            .substringBeforeLast('.', "decompressed")
            .ifBlank { "decompressed.bin" }
        val output = File(root, name)
        if (!unpacked.renameTo(output)) {
            unpacked.copyTo(output, overwrite = true)
            unpacked.delete()
        }
    }

    private fun looksLikeTarFile(file: File): Boolean {
        return FileInputStream(file).use { input ->
            val header = ByteArray(512)
            var total = 0
            while (total < header.size) {
                val read = input.read(header, total, header.size - total)
                if (read < 0) break
                total += read
            }
            total == 512 && looksLikeTar(header)
        }
    }

    private fun looksLikeTar(bytes: ByteArray): Boolean {
        if (bytes.size < 512) return false
        if (String(bytes, 257, 5, Charsets.US_ASCII) == "ustar") return true
        val checksumText = String(bytes, 148, 8, Charsets.US_ASCII).trim('\u0000', ' ')
        val expected = checksumText.toLongOrNull(8) ?: return false
        var sum = 0L
        for (index in 0 until 512) {
            sum += if (index in 148..155) 32 else (bytes[index].toInt() and 0xff).toLong()
        }
        return sum == expected
    }

    private fun safeTarget(root: File, entryName: String): File? {
        val cleanName = entryName.replace(92.toChar(), '/').trimStart('/')
        if (cleanName.isBlank() || cleanName.split('/').any { it == ".." || it.contains(':') }) return null
        val canonicalRoot = root.canonicalFile
        val target = File(canonicalRoot, cleanName).canonicalFile
        return target.takeIf { it.path.startsWith(canonicalRoot.path + File.separator) }
    }

    private fun extractRar(file: File, root: File) {
        val archive = com.github.junrar.Archive(file)
        try {
            while (true) {
                val entry = archive.nextFileHeader() ?: break
                val output = safeTarget(root, entry.fileNameString) ?: continue
                if (entry.isDirectory) {
                    output.mkdirs()
                } else {
                    output.parentFile?.mkdirs()
                    FileOutputStream(output).use { stream -> archive.extractFile(entry, stream) }
                }
            }
        } finally {
            archive.close()
        }
    }
}