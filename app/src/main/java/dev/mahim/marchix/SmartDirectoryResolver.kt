package dev.mahim.marchix

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.storage.StorageManager
import java.io.File
import java.util.Locale

class SmartDirectoryResolver(private val context:Context) {
 private val names=listOf("acct","apex","bin","config","d","data","dev","etc","mnt","odm","oem","proc","product","sbin","sdcard","storage","sys","system","system_ext","vendor")
 fun list(path:String):List<FileEntry> {
  val p=try{File(path).canonicalPath}catch(_:Exception){path}
  val actual=try{File(p).listFiles()}catch(_:Exception){null}
  if(actual!=null)return actual.map{FileEntry(it.name,it.path,it.isDirectory,EntrySource.STANDARD_FILE,size=if(it.isFile)it.length() else 0L,lastModified=it.lastModified(),subtitle=if(it.isDirectory)"Folder" else "File")}.sortedWith(compareByDescending<FileEntry>{it.isDirectory}.thenBy{it.name.lowercase(Locale.ROOT)})
  if(p=="/")return names.mapNotNull{File("/"+it).takeIf{f->f.exists()&&f.isDirectory}?.let{f->virtual(f,"System directory")}}
  if(p=="/data")return listOf("/data/app","/data/local").map(::File).filter{it.exists()&&it.isDirectory}.map{virtual(it,"Restricted directory")}
  if(p=="/data/local")return listOf(File("/data/local/tmp")).filter{it.exists()&&it.isDirectory}.map{virtual(it,"Temporary directory")}
  if(p=="/data/app")return packageEntries()
  if(p.startsWith("/data/app/"))return packageEntries().flatMap{outer->try{context.packageManager.getInstalledApplications(PackageManager.GET_META_DATA).mapNotNull{a->val src=a.sourceDir?:return@mapNotNull null;val pkg=File(src).parentFile?:return@mapNotNull null;val parent=pkg.parentFile?:return@mapNotNull null;if(parent.canonicalPath==p)FileEntry(pkg.name,pkg.path,true,EntrySource.PACKAGE_MANAGER_NODE,subtitle=a.loadLabel(context.packageManager).toString(),customIcon=a.loadIcon(context.packageManager),isReadOnly=true)else null}}catch(_:Exception){emptyList()}}.distinctBy{it.path}
  if(p=="/storage")return storageEntries()
  if(p=="/storage/emulated")return listOf(File("/storage/emulated/0")).filter{it.exists()&&it.isDirectory}.map{virtual(it,"Primary storage")}
  if(p=="/mnt")return try{File("/proc/mounts").readLines().mapNotNull{line->val m=line.split(Regex("\\s+" )).getOrNull(1)?:return@mapNotNull null;if(m.startsWith("/mnt/")){val f=File(m);if(f.exists()&&f.isDirectory)virtual(f,"Mounted filesystem")else null}else null}.distinctBy{it.path}}catch(_:Exception){emptyList()}
  return emptyList()
 }
 private fun packageEntries():List<FileEntry> = try{context.packageManager.getInstalledApplications(PackageManager.GET_META_DATA).mapNotNull{a->val src=a.sourceDir?:return@mapNotNull null;if(!src.startsWith("/data/app/"))return@mapNotNull null;val pkg=File(src).parentFile?:return@mapNotNull null;val outer=pkg.parentFile?:return@mapNotNull null;val path=if(outer.path=="/data/app")pkg.path else outer.path;FileEntry(File(path).name,path,true,EntrySource.PACKAGE_MANAGER_NODE,subtitle=a.loadLabel(context.packageManager).toString(),customIcon=a.loadIcon(context.packageManager),isReadOnly=true)}.distinctBy{it.path}.sortedBy{it.name.lowercase(Locale.ROOT)}}catch(_:Exception){emptyList()}
 private fun storageEntries():List<FileEntry>{val map=linkedMapOf<String,String>();fun add(f:File?,s:String){if(f!=null&&f.exists()&&f.isDirectory)map.putIfAbsent(f.path,s)};add(File("/storage/emulated"),"Emulated storage");try{if(Build.VERSION.SDK_INT>=30)context.getSystemService(StorageManager::class.java)?.storageVolumes?.forEach{add(it.directory,if(it.isRemovable)"Removable storage" else "Storage volume")}}catch(_:Exception){};try{context.getExternalFilesDirs(null).filterNotNull().forEach{d->var f:File?=d;repeat(4){f=f?.parentFile};add(f,"External storage")}}catch(_:Exception){};return map.map{(p,s)->virtual(File(p),s)}}
 private fun virtual(f:File,s:String)=FileEntry(f.name,f.path,true,EntrySource.VIRTUAL_NODE,subtitle=s,isReadOnly=true)
}
