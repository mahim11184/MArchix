package dev.mahim.marchix

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.W32APIOptions
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.IOException

/**
 * Thin direct bindings to Windows Kernel32.dll and Shell32.dll.
 * These are native Win32 calls; no Android API emulation or OS translation layer.
 */
private interface Kernel32Native : StdCallLibrary {
    fun GetLogicalDrives(): Int
    fun GetDriveTypeW(rootPathName: WString): Int
    fun GetVolumeInformationW(
        rootPathName: WString,
        volumeNameBuffer: Pointer?,
        volumeNameSize: Int,
        volumeSerialNumber: IntByReference?,
        maximumComponentLength: IntByReference?,
        fileSystemFlags: IntByReference?,
        fileSystemNameBuffer: Pointer?,
        fileSystemNameSize: Int
    ): Boolean
    fun GetDiskFreeSpaceExW(
        directoryName: WString,
        freeBytesAvailableToCaller: LongByReference,
        totalNumberOfBytes: LongByReference,
        totalNumberOfFreeBytes: LongByReference
    ): Boolean
}

private interface Shell32Native : StdCallLibrary {
    fun ShellExecuteW(
        hwnd: Pointer?,
        operation: WString?,
        file: WString,
        parameters: WString?,
        directory: WString?,
        showCommand: Int
    ): Pointer?
}

data class NativeDrive(
    val root: String,
    val label: String,
    val fileSystem: String,
    val type: String,
    val totalBytes: Long,
    val freeBytes: Long
)

object WindowsNativeApi {
    private val kernel: Kernel32Native by lazy {
        Native.load("kernel32", Kernel32Native::class.java, W32APIOptions.UNICODE_OPTIONS)
    }
    private val shell: Shell32Native by lazy {
        Native.load("shell32", Shell32Native::class.java, W32APIOptions.UNICODE_OPTIONS)
    }

    private fun isWindows(): Boolean = System.getProperty("os.name").startsWith("Windows", true)

    fun drives(): List<NativeDrive> {
        if (!isWindows()) return emptyList()
        val mask = kernel.GetLogicalDrives()
        val result = ArrayList<NativeDrive>()
        for (index in 0 until 26) {
            if ((mask and (1 shl index)) == 0) continue
            val letter = ('A'.code + index).toChar()
            val root = "$letter:\\"
            val kind = when (kernel.GetDriveTypeW(WString(root))) {
                2 -> "Removable"
                3 -> "Fixed"
                4 -> "Network"
                5 -> "Optical"
                6 -> "RAM disk"
                else -> "Unknown"
            }
            val volume = com.sun.jna.Memory(1024)
            val fs = com.sun.jna.Memory(256)
            val volumeOk = kernel.GetVolumeInformationW(
                WString(root), volume, 256, null, null, null, fs, 64
            )
            val free = LongByReference()
            val total = LongByReference()
            val totalFree = LongByReference()
            val spaceOk = kernel.GetDiskFreeSpaceExW(WString(root), free, total, totalFree)
            result += NativeDrive(
                root = root,
                label = if (volumeOk) volume.getWideString(0).ifBlank { "$letter:" } else "$letter:",
                fileSystem = if (volumeOk) fs.getWideString(0) else "",
                type = kind,
                totalBytes = if (spaceOk) total.value else 0L,
                freeBytes = if (spaceOk) free.value else 0L
            )
        }
        return result
    }

    fun open(path: String) {
        if (!isWindows()) throw IOException("Native ShellExecute is only available on Windows.")
        val result = shell.ShellExecuteW(null, WString("open"), WString(path), null, null, 1)
        val code = result?.let { Pointer.nativeValue(it) } ?: 0L
        if (code <= 32L) throw IOException("Windows ShellExecute failed (code $code) for: $path")
    }
}
