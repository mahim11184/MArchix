package dev.mahim.marchix

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

object ApkToolkit {
    fun inspect(apk: Path): String {
        if (!Files.isRegularFile(apk) || apk.fileName.toString().substringAfterLast('.', "").lowercase() != "apk") {
            throw IOException("Select an .apk file.")
        }
        val entries = ZipFile(apk.toFile()).use { zip -> zip.entries().asSequence().map { it.name }.toList() }
        if ("AndroidManifest.xml" !in entries) throw IOException("This ZIP does not contain an Android APK manifest.")
        val dex = entries.filter { it.matches(Regex("classes(\\d*)\\.dex")) }
        val abis = entries.filter { it.startsWith("lib/") && it.count { ch -> ch == '/' } >= 2 }
            .map { it.split('/').getOrNull(1) ?: "" }.filter { it.isNotBlank() }.distinct().sorted()
        val signatures = entries.filter {
            it.startsWith("META-INF/") && (it.endsWith(".RSA", true) || it.endsWith(".DSA", true) || it.endsWith(".EC", true))
        }
        val packageInfo = readManifestMetadata(apk)
        return buildString {
            appendLine("APK INSPECTION")
            appendLine("File: ${apk.fileName}")
            appendLine("Size: ${formatBytes(Files.size(apk))}")
            appendLine("Package: ${packageInfo["package"] ?: "Not decoded"}")
            appendLine("App name: ${packageInfo["label"] ?: "Not decoded"}")
            appendLine("Version: ${packageInfo["version"] ?: "Not decoded"}")
            appendLine("DEX files: ${dex.size} (${dex.joinToString().ifBlank { "none" }})")
            appendLine("Native ABIs: ${abis.joinToString().ifBlank { "none" }}")
            appendLine("V1 signature files: ${signatures.size}")
            appendLine("Manifest: present")
            appendLine("Archive entries: ${entries.size}")
        }
    }

    private fun readManifestMetadata(apk: Path): Map<String, String> {
        return runCatching {
            val type = Class.forName("net.dongliu.apk.parser.ApkFile")
            val instance = type.getConstructor(File::class.java).newInstance(apk.toFile())
            try {
                val meta = type.getMethod("getApkMeta").invoke(instance)
                val cls = meta.javaClass
                buildMap {
                    listOf("package" to "getPackageName", "label" to "getLabel", "version" to "getVersionName").forEach { (key, method) ->
                        val value = runCatching { cls.getMethod(method).invoke(meta)?.toString() }.getOrNull()
                        if (!value.isNullOrBlank()) put(key, value)
                    }
                }
            } finally {
                runCatching { type.getMethod("close").invoke(instance) }
            }
        }.getOrDefault(emptyMap())
    }

    fun install(apk: Path): String {
        val adb = findAdb() ?: throw IOException("ADB was not found. Install Android SDK Platform Tools or add adb.exe to PATH.")
        val process = ProcessBuilder(adb.toString(), "install", "-r", apk.toAbsolutePath().toString())
            .redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw IOException("ADB install timed out.")
        }
        if (process.exitValue() != 0) throw IOException(output.ifBlank { "ADB installation failed." })
        return output.ifBlank { "APK installed successfully." }
    }

    private fun findAdb(): Path? {
        val candidates = ArrayList<Path>()
        System.getenv("ANDROID_HOME")?.let { candidates += Path.of(it, "platform-tools", "adb.exe") }
        System.getenv("ANDROID_SDK_ROOT")?.let { candidates += Path.of(it, "platform-tools", "adb.exe") }
        System.getenv("PATH")?.split(File.pathSeparator)?.forEach { candidates += Path.of(it, "adb.exe") }
        return candidates.firstOrNull { Files.isRegularFile(it) }
    }
}
