package dev.mahim.marchix

import android.content.ContentResolver
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.*

/** ZIP/APK/ZIPX backend with Zip4j AES-256 support and SAF stream extraction. */
class ArchiveEngine(private val resolver: ContentResolver, private val cacheDir: File) {
    data class Item(val name:String,val directory:Boolean,val size:Long,val compressedSize:Long)
    data class Progress(val current:String,val bytes:Long,val totalBytes:Long)
    private fun stage(uri:Uri):File {
        val f=File.createTempFile("marchix_archive_",".zip",cacheDir)
        resolver.openInputStream(uri)?.use { input -> FileOutputStream(f).use { input.copyTo(it) } } ?: throw IOException("Cannot read archive")
        return f
    }
    fun listZip(uri:Uri,password:CharArray?=null):List<Item> {
        val f=stage(uri)
        try {
            val z=if(password==null) ZipFile(f) else ZipFile(f,password)
            return z.fileHeaders.map { Item(it.fileName,it.isDirectory,it.uncompressedSize,it.compressedSize) }
        } finally { f.delete() }
    }
    fun extractZip(uri:Uri,destination:DocumentFile,password:CharArray?=null,progress:(Progress)->Unit={},cancelled:()->Boolean={false}) {
        val f=stage(uri)
        try {
            val z=if(password==null) ZipFile(f) else ZipFile(f,password)
            val headers=z.fileHeaders; val total=headers.sumOf { it.uncompressedSize.coerceAtLeast(0L) }.coerceAtLeast(1L)
            var done=0L
            headers.forEach { h ->
                if(cancelled()) throw InterruptedIOException("Cancelled")
                val parts=safeParts(h.fileName) ?: return@forEach
                var parent=destination
                parts.dropLast(1).forEach { p -> parent=parent.findFile(p) ?: parent.createDirectory(p) ?: throw IOException("Cannot create folder") }
                val leaf=parts.last()
                if(h.isDirectory) { if(parent.findFile(leaf)==null && parent.createDirectory(leaf)==null) throw IOException("Cannot create folder") }
                else {
                    val out=parent.createFile("application/octet-stream",uniqueName(parent,leaf)) ?: throw IOException("Cannot create output")
                    z.getInputStream(h).use { input ->
                        resolver.openOutputStream(out.uri,"w")?.use { output ->
                            val b=ByteArray(65536)
                            while(true) { if(cancelled()) throw InterruptedIOException("Cancelled"); val n=input.read(b); if(n<0) break; output.write(b,0,n); done+=n; progress(Progress(h.fileName,done,total)) }
                        } ?: throw IOException("Cannot write destination")
                    }
                }
            }
        } finally { f.delete() }
    }
    fun createZip(files:List<File>,output:OutputStream,password:CharArray?=null,method:CompressionMethod=CompressionMethod.DEFLATE,progress:(Progress)->Unit={},cancelled:()->Boolean={false}) {
        val out=if(password==null) net.lingala.zip4j.io.outputstream.ZipOutputStream(output) else net.lingala.zip4j.io.outputstream.ZipOutputStream(output,password)
        out.use {
            val total=files.sumOf { sizeTree(it) }.coerceAtLeast(1L); var done=0L
            fun add(f:File,path:String) {
                if(cancelled()) throw InterruptedIOException("Cancelled")
                val p=ZipParameters().apply { fileNameInZip=path.replace(File.separatorChar,'/'); compressionMethod=method; isEncryptFiles=password!=null
                    if(password!=null) { encryptionMethod=EncryptionMethod.AES; aesKeyStrength=AesKeyStrength.KEY_STRENGTH_256 } }
                if(f.isDirectory) { p.fileNameInZip=p.fileNameInZip.trimEnd('/')+"/"; it.putNextEntry(p); it.closeEntry(); f.listFiles()?.forEach { child -> add(child,p.fileNameInZip+child.name) } }
                else { it.putNextEntry(p); FileInputStream(f).use { input -> val b=ByteArray(65536); while(true) { if(cancelled()) throw InterruptedIOException("Cancelled"); val n=input.read(b); if(n<0) break; it.write(b,0,n); done+=n; progress(Progress(f.name,done,total)) } }; it.closeEntry() }
            }
            files.forEach { f -> add(f,f.name) }
        }
    }
    fun supportsZipFamily(name:String)=name.lowercase().let { it.endsWith(".zip")||it.endsWith(".zipx")||it.endsWith(".apk")||it.endsWith(".apks")||it.endsWith(".xapk") }
    private fun safeParts(name:String):List<String>? { val p=name.replace('\\','/').split('/').filter { it.isNotBlank()&&it!="." }; return if(p.isEmpty()||p.any { it==".."||it.contains(':') }) null else p }
    private fun uniqueName(parent:DocumentFile,name:String):String { if(parent.findFile(name)==null)return name; val d=name.lastIndexOf('.'); val b=if(d>0)name.substring(0,d) else name; val e=if(d>0)name.substring(d) else ""; var i=1; while(parent.findFile(b+" ("+i+")"+e)!=null)i++; return b+" ("+i+")"+e }
    private fun sizeTree(f:File):Long=if(f.isFile)f.length() else f.listFiles()?.sumOf { sizeTree(it) }?:0L
}
