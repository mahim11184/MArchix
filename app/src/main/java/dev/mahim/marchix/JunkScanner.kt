package dev.mahim.marchix

import android.content.Context
import android.os.Environment
import android.os.StatFs
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class JunkScanner(private val context: Context) {
    enum class Kind { TRASH, TEMP, EMPTY_FOLDER, LARGE, ZERO_BYTE, CORRUPT }
    data class Finding(val file: File, val kind: Kind, val bytes: Long, val detail: String)
    data class Result(val findings: List<Finding>, val scanned: Int, val skipped: Int)

    private val cancelled = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "MArchix-Cleanup-Scan").apply { isDaemon = true }
    }

    fun cancel() { cancelled.set(true) }

    fun scan(
        thresholdBytes: Long = 50L * 1024 * 1024,
        progress: (String, Int) -> Unit,
        done: (Result) -> Unit
    ) {
        cancelled.set(false)
        executor.execute {
            val root = Environment.getExternalStorageDirectory()
            val found = mutableListOf<Finding>()
            var scanned = 0
            var skipped = 0
            val pending = ArrayDeque<File>()
            pending.add(root)
            while (pending.isNotEmpty() && !cancelled.get()) {
                val dir = pending.removeLast()
                val children = try { dir.listFiles() } catch (_: Exception) { null }
                if (children == null) {
                    skipped++
                    continue
                }
                if (children.isEmpty() && dir != root) {
                    found.add(Finding(dir, Kind.EMPTY_FOLDER, 0L, "Empty folder"))
                }
                for (file in children) {
                    if (cancelled.get()) break
                    scanned++
                    try {
                        if (file.isDirectory) {
                            val name = file.name.lowercase()
                            // These protected trees are slow, mostly inaccessible, and not cleanup targets.
                            if (dir == root && name == "android") {
                                skipped++
                                continue
                            }
                            if (name == ".thumbnails" || name == ".tmp" || name == ".temp") {
                                // Avoid a second recursive size pass; descendants are counted once as they are visited.
                                pending.add(file)
                            } else {
                                pending.add(file)
                            }
                        } else {
                            val name = file.name.lowercase()
                            val length = file.length()
                            val tempPath = file.parentFile?.name?.lowercase() in setOf(".thumbnails", ".tmp", ".temp")
                            when {
                                name.startsWith(".trashed-") -> found.add(Finding(file, Kind.TRASH, length, "Trashed media file"))
                                name.startsWith(".pending-") -> found.add(Finding(file, Kind.TRASH, length, "Pending media file"))
                                tempPath || name.endsWith(".tmp") || name.endsWith(".temp") || name.endsWith(".log") ->
                                    found.add(Finding(file, Kind.TEMP, length, "Temporary or log file"))
                                length == 0L -> found.add(Finding(file, Kind.ZERO_BYTE, 0L, "Zero-byte file"))
                                length >= thresholdBytes -> found.add(Finding(file, Kind.LARGE, length, "Large file"))
                            }
                            if (isCheckedFormat(name) && length > 0L && !validHeader(file, name)) {
                                found.add(Finding(file, Kind.CORRUPT, length, "Invalid or unreadable file header"))
                            }
                        }
                    } catch (_: Exception) {
                        skipped++
                    }
                    if (scanned % 32 == 0) progress(dir.absolutePath, scanned)
                }
            }
            if (!cancelled.get()) {
                progress(root.absolutePath, scanned)
                done(Result(found.distinctBy { it.file.absolutePath }.sortedByDescending { it.bytes }, scanned, skipped))
            }
        }
    }

    private fun isCheckedFormat(name: String) =
        listOf(".jpg", ".jpeg", ".png", ".zip", ".apk", ".mp4").any { name.endsWith(it) }

    private fun validHeader(file: File, name: String): Boolean = try {
        FileInputStream(file).use { input ->
            val bytes = ByteArray(12)
            val count = input.read(bytes)
            when {
                name.endsWith(".jpg") || name.endsWith(".jpeg") ->
                    count >= 3 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() && bytes[2] == 0xff.toByte()
                name.endsWith(".png") ->
                    count >= 8 && bytes.copyOfRange(0, 8).contentEquals(
                        byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
                    )
                name.endsWith(".zip") || name.endsWith(".apk") ->
                    count >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte()
                name.endsWith(".mp4") ->
                    count >= 8 && String(bytes, 4, 4, Charsets.US_ASCII) == "ftyp"
                else -> true
            }
        }
    } catch (_: Exception) {
        false
    }

    fun delete(item: Finding): Boolean = try {
        if (!item.file.exists()) true
        else if (item.file.isDirectory) item.file.deleteRecursively()
        else item.file.delete()
    } catch (_: Exception) { false }

    fun summary(): Triple<Long, Long, Long> {
        val stats = StatFs(Environment.getExternalStorageDirectory().path)
        return Triple(stats.totalBytes, stats.availableBytes, stats.totalBytes - stats.availableBytes)
    }
}
