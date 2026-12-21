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
    fun CopyFileW(existingFileName: WString, newFileName: WString, failIfExists: Boolean): Boolean
    fun MoveFileExW(existingFileName: WString, newFileName: WString, flags: Int): Boolean
    fun DeleteFileW(fileName: WString): Boolean
    fun RemoveDirectoryW(directoryName: WString): Boolean
    fun CreateDirectoryW(directoryName: WString, securityAttributes: Pointer?): Boolean
    fun CreateFileW(
        fileName: WString, desiredAccess: Int, shareMode: Int, securityAttributes: Pointer?,
        creationDisposition: Int, flagsAndAttributes: Int, templateFile: Pointer?
    ): Pointer?
    fun CloseHandle(handle: Pointer?): Boolean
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

@com.sun.jna.Structure.FieldOrder("hwnd", "wFunc", "pFrom", "pTo", "fFlags", "fAnyOperationsAborted", "hNameMappings", "lpszProgressTitle")
private class ShellFileOperation : com.sun.jna.Structure() {
    @JvmField var hwnd: Pointer? = null
    @JvmField var wFunc: Int = 0
    @JvmField var pFrom: Pointer? = null
    @JvmField var pTo: Pointer? = null
    @JvmField var fFlags: Short = 0
    @JvmField var fAnyOperationsAborted: Int = 0
    @JvmField var hNameMappings: Pointer? = null
    @JvmField var lpszProgressTitle: Pointer? = null
}

private interface Shell32Native : StdCallLibrary {
    fun SHFileOperationW(operation: ShellFileOperation): Int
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

    fun copyFile(source: String, destination: String, replace: Boolean = false) {
        if (!kernel.CopyFileW(WString(source), WString(destination), !replace)) {
            throw IOException("Win32 CopyFileW failed for: $source")
        }
    }

    fun moveFile(source: String, destination: String, replace: Boolean = false) {
        val flags = 0x2 or if (replace) 0x1 else 0
        if (!kernel.MoveFileExW(WString(source), WString(destination), flags)) {
            throw IOException("Win32 MoveFileExW failed for: $source")
        }
    }

    fun deleteFile(path: String) {
        if (!kernel.DeleteFileW(WString(path))) throw IOException("Win32 DeleteFileW failed for: $path")
    }

    fun removeDirectory(path: String) {
        if (!kernel.RemoveDirectoryW(WString(path))) throw IOException("Win32 RemoveDirectoryW failed for: $path")
    }

    fun createDirectory(path: String) {
        if (!kernel.CreateDirectoryW(WString(path), null)) throw IOException("Win32 CreateDirectoryW failed for: $path")
    }

    fun createEmptyFile(path: String) {
        val handle = kernel.CreateFileW(WString(path), 0x40000000, 0, null, 1, 0x80, null)
        if (handle == null || Pointer.nativeValue(handle) == -1L) throw IOException("Win32 CreateFileW failed for: $path")
        if (!kernel.CloseHandle(handle)) throw IOException("Win32 CloseHandle failed for: $path")
    }

    fun moveToRecycleBin(path: String): Boolean {
        if (!isWindows()) return false
        val from = com.sun.jna.Memory(((path.length + 2) * 2).toLong())
        from.setWideString(0, path)
        val operation = ShellFileOperation().apply {
            wFunc = 3 // FO_DELETE
            pFrom = from // double-NUL terminated by zero-initialized Memory
            fFlags = (0x40 or 0x10 or 0x4 or 0x400).toShort() // allow undo, quiet, no UI
        }
        operation.write()
        val result = shell.SHFileOperationW(operation)
        operation.read()
        return result == 0 && operation.fAnyOperationsAborted == 0
    }

    fun open(path: String) {
        if (!isWindows()) throw IOException("Native ShellExecute is only available on Windows.")
        val result = shell.ShellExecuteW(null, WString("open"), WString(path), null, null, 1)
        val code = result?.let { Pointer.nativeValue(it) } ?: 0L
        if (code <= 32L) throw IOException("Windows ShellExecute failed (code $code) for: $path")
    }
}
