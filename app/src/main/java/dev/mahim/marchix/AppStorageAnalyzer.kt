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

class AppStorageAnalyzer(private val context:Context) {
    data class AppSize(val app:ApplicationInfo,val label:String,val apkBytes:Long,val dataBytes:Long,val cacheBytes:Long) {
        val totalBytes get()=apkBytes+dataBytes+cacheBytes
        val isSystem get()=app.flags and ApplicationInfo.FLAG_SYSTEM!=0
    }
    fun hasUsageAccess():Boolean { val ops=context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager; return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,Process.myUid(),context.packageName)==AppOpsManager.MODE_ALLOWED }
    fun usageAccessIntent()=Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
    fun appSettingsIntent(pkg:String)=Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+pkg))
    fun scan(includeSystem:Boolean,onProgress:(Int,Int)->Unit,onDone:(List<AppSize>)->Unit) {
        Thread {
            val pm=context.packageManager
            val apps=pm.getInstalledApplications(PackageManager.GET_META_DATA).filter { includeSystem||it.flags and ApplicationInfo.FLAG_SYSTEM==0 }
            val stats=context.getSystemService(Context.STORAGE_STATS_SERVICE) as StorageStatsManager
            val storage=context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
            val uuid=try{storage.getUuidForPath(android.os.Environment.getDataDirectory())}catch(_:Exception){StorageManager.UUID_DEFAULT}
            val result=mutableListOf<AppSize>()
            apps.forEachIndexed { index,app ->
                val label=try{pm.getApplicationLabel(app).toString()}catch(_:Exception){app.packageName}
                val apk=(listOfNotNull(app.sourceDir)+(app.splitSourceDirs?.toList()?:emptyList())).sumOf { try{java.io.File(it).length()}catch(_:Exception){0L} }
                try { val s=stats.queryStatsForPackage(uuid,app.packageName,Process.myUserHandle()); result.add(AppSize(app,label,if(s.appBytes>0)s.appBytes else apk,s.dataBytes,s.cacheBytes)) }
                catch(_:Exception){result.add(AppSize(app,label,apk,0,0))}
                onProgress(index+1,apps.size)
            }
            onDone(result)
        }.start()
    }
}
