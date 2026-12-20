package dev.mahim.marchix

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import java.io.File
import java.util.concurrent.Executors

class AppStorageAnalyzer(private val context: Context) {
    data class AppSize(
        val app: ApplicationInfo,
        val label: String,
        val apkBytes: Long,
        val dataBytes: Long,
        val cacheBytes: Long
    ) {
        val totalBytes: Long get() = apkBytes + dataBytes + cacheBytes
        val isSystem: Boolean get() = app.flags and ApplicationInfo.FLAG_SYSTEM != 0
    }

    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "MArchix-App-Storage-Scan").apply { isDaemon = true }
    }

    fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        ) == AppOpsManager.MODE_ALLOWED
    }

    fun usageAccessIntent() = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
    fun appSettingsIntent(pkg: String) =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))

    fun scan(
        includeSystem: Boolean,
        onProgress: (Int, Int, String) -> Unit,
        onDone: (List<AppSize>) -> Unit,
        onError: (String) -> Unit = {}
    ) {
        executor.execute {
            try {
                val pm = context.packageManager
                val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
                    .filter { includeSystem || it.flags and ApplicationInfo.FLAG_SYSTEM == 0 }
                val stats = context.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
                val storage = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
                val uuid = try {
                    storage.getUuidForPath(android.os.Environment.getDataDirectory())
                } catch (_: Exception) {
                    StorageManager.UUID_DEFAULT
                }
                val result = ArrayList<AppSize>(apps.size)
                apps.forEachIndexed { index, app ->
                    val label = try {
                        pm.getApplicationLabel(app).toString()
                    } catch (_: Exception) {
                        app.packageName
                    }
                    val apk = (listOfNotNull(app.sourceDir) + (app.splitSourceDirs?.toList() ?: emptyList()))
                        .sumOf { path -> try { File(path).length() } catch (_: Exception) { 0L } }
                    val size = try {
                        stats.queryStatsForPackage(uuid, app.packageName, Process.myUserHandle())
                    } catch (_: Exception) {
                        null
                    }
                    result.add(
                        AppSize(
                            app,
                            label,
                            size?.appBytes?.takeIf { it > 0L } ?: apk,
                            size?.dataBytes ?: 0L,
                            size?.cacheBytes ?: 0L
                        )
                    )
                    onProgress(index + 1, apps.size, label)
                }
                onDone(result.sortedByDescending { it.totalBytes })
            } catch (error: Exception) {
                onError(error.message ?: "Could not read installed app storage")
            }
        }
    }
}
