package dev.mahim.marchix

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

class ApkInspector(private val context: Context) {
    data class Report(
        val packageName: String,
        val label: String,
        val versionName: String,
        val versionCode: Long,
        val minSdk: Int?,
        val targetSdk: Int?,
        val requestedPermissions: List<String>,
        val activities: List<String>,
        val signature: ApkSigningEngine.Verification
    )

    @Suppress("DEPRECATION")
    fun inspect(apk: File): Report {
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES or
            if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info: PackageInfo = context.packageManager.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: throw IllegalArgumentException("Android could not parse this APK")
        val app = info.applicationInfo ?: throw IllegalArgumentException("APK has no application metadata")
        app.sourceDir = apk.absolutePath
        app.publicSourceDir = apk.absolutePath
        val label = try { context.packageManager.getApplicationLabel(app).toString() } catch (_: Exception) { info.packageName }
        val signing = ApkSigningEngine(context.contentResolver, context.cacheDir).verify(apk)
        return Report(
            info.packageName,
            label,
            info.versionName ?: "",
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong(),
            app?.minSdkVersion,
            app?.targetSdkVersion,
            info.requestedPermissions?.toList() ?: emptyList(),
            info.activities?.mapNotNull { it.name } ?: emptyList(),
            signing
        )
    }
}
