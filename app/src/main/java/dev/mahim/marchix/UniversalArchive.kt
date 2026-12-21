package dev.mahim.marchix

import android.content.ContentResolver
import android.net.Uri
import net.lingala.zip4j.ZipFile
import org.apache.commons.compress.archivers.ArchiveStreamFactory
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.compressors.CompressorStreamFactory
import java.io.*

class UniversalArchive(private val resolver: ContentResolver, private val cacheDir: File) {
    enum class Format { ZIP, RAR, SEVEN_Z, TAR, AR, CPIO, GZIP, BZIP2, XZ, ZSTD, UNKNOWN }
    fun detect(uri: Uri): Format {
        val b=ByteArray(512); val n=resolver.openInputStream(uri)?.use { input -> var total=0; while(total<b.size) { val read=input.read(b,total,b.size-total); if(read<0) break; total+=read }; total } ?: return Format.UNKNOWN
        fun sig(vararg x:Int)=n>=x.size && x.indices.all { (b[it].toInt() and 255)==x[it] }
        return when {
            sig(0x50,0x4b,0x03,0x04)||sig(0x50,0x4b,0x05,0x06)||sig(0x50,0x4b,0x07,0x08)->Format.ZIP
            sig(0x52,0x61,0x72,0x21,0x1a,0x07,0x00)||sig(0x52,0x61,0x72,0x21,0x1a,0x07,0x01)->Format.RAR
            sig(0x37,0x7a,0xbc,0xaf,0x27,0x1c)->Format.SEVEN_Z
            sig(0x1f,0x8b)->Format.GZIP
            sig(0x42,0x5a,0x68)->Format.BZIP2
            sig(0xfd,0x37,0x7a,0x58,0x5a,0x00)->Format.XZ
            sig(0x28,0xb5,0x2f,0xfd)->Format.ZSTD
            sig(0x21,0x3c,0x61,0x72,0x63,0x68,0x3e,0x0a)->Format.AR
            sig(0x30,0x37,0x30,0x37,0x30,0x31)||sig(0x30,0x37,0x30,0x37,0x30,0x32)->Format.CPIO
            n>=262 && String(b,257,5,Charsets.US_ASCII)=="ustar"->Format.TAR
            else->Format.UNKNOWN
        }
    }
    fun extract(uri:Uri):File {
        val format=detect(uri); if(format==Format.UNKNOWN) throw IOException("Unknown archive signature")
        val root=File(cacheDir,"marchix_archive_${System.currentTimeMillis()}").canonicalFile
        if(!root.mkdirs()) throw IOException("Cannot create archive workspace")
        val staged=File(root,".archive-source")
        resolver.openInputStream(uri)?.use { input->FileOutputStream(staged).use { input.copyTo(it) } } ?: throw IOException("Cannot read archive")
        try {
            when(format) {
                Format.ZIP->ZipFile(staged).extractAll(root.absolutePath)
                Format.SEVEN_Z->SevenZFile.builder().setFile(staged).get().use { z ->
                    while(true) { val e=z.nextEntry?:break; val t=target(root,e.name)?:continue
                        if(e.isDirectory)t.mkdirs() else { t.parentFile?.mkdirs(); FileOutputStream(t).use { out -> val buf=ByteArray(65536); while(true){val k=z.read(buf);if(k<0)break;out.write(buf,0,k)} } }
                    }
                }
                Format.RAR->extractRar(staged,root)
                Format.TAR,Format.AR,Format.CPIO->BufferedInputStream(FileInputStream(staged)).use { ins ->
                    ArchiveStreamFactory().createArchiveInputStream<org.apache.commons.compress.archivers.ArchiveInputStream>(ins).use { ar ->
                        while(true) { val e=ar.nextEntry?:break; val t=target(root,e.name)?:continue
                            if(e.isDirectory)t.mkdirs() else { t.parentFile?.mkdirs(); FileOutputStream(t).use { ar.copyTo(it) } }
                        }
                    }
                }
                else->BufferedInputStream(FileInputStream(staged)).use { ins ->
                    val kind=when(format){Format.GZIP->CompressorStreamFactory.GZIP;Format.BZIP2->CompressorStreamFactory.BZIP2;Format.XZ->CompressorStreamFactory.XZ;else->CompressorStreamFactory.ZSTANDARD}
                    CompressorStreamFactory().createCompressorInputStream(kind,ins).use { stream ->
                        val base=(uri.lastPathSegment?: "decompressed.bin").substringAfterLast('/').substringBeforeLast('.',"decompressed")
                        FileOutputStream(File(root,base.ifBlank{"decompressed.bin"})).use { stream.copyTo(it) }
                    }
                }
            }
        } catch(e:Exception) { root.deleteRecursively(); throw IOException("Cannot extract ${format.name}: ${e.message}",e) }
        finally { staged.delete() }
        return root
    }
    private fun target(root:File,name:String):File? {
        val clean=name.replace('\\','/').trimStart('/')
        if(clean.isBlank()||clean.split('/').any{it==".."||it.contains(':')})return null
        return File(root,clean).canonicalFile.takeIf{it.path.startsWith(root.canonicalPath+File.separator)}
    }
    private fun extractRar(file:File,root:File) {
        val ar=com.github.junrar.Archive(file)
        try { while(true) { val h=ar.nextFileHeader()?:break; val t=target(root,h.fileNameString)?:continue
            if(h.isDirectory)t.mkdirs() else {t.parentFile?.mkdirs();FileOutputStream(t).use{ar.extractFile(h,it)}}
        } } finally { ar.close() }
    }
}