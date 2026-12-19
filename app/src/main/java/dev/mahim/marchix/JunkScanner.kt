package dev.mahim.marchix

import android.content.Context
import android.os.Environment
import android.os.StatFs
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class JunkScanner(private val context:Context) {
    enum class Kind { TRASH,TEMP,EMPTY_FOLDER,LARGE,ZERO_BYTE,CORRUPT }
    data class Finding(val file:File,val kind:Kind,val bytes:Long,val detail:String)
    data class Result(val findings:List<Finding>,val scanned:Int,val skipped:Int)
    private val cancelled=AtomicBoolean(false)
    fun cancel(){cancelled.set(true)}
    fun scan(thresholdBytes:Long=50L*1024*1024,progress:(String,Int)->Unit,done:(Result)->Unit) {
        cancelled.set(false)
        Executors.newSingleThreadExecutor().execute {
            val root=Environment.getExternalStorageDirectory(); val found=mutableListOf<Finding>(); var scanned=0; var skipped=0
            val pending=ArrayDeque<File>(); pending.add(root)
            while(pending.isNotEmpty()&&!cancelled.get()) {
                val dir=pending.removeLast()
                val children=try{dir.listFiles()}catch(_:Exception){null}
                if(children==null){skipped++;continue}
                if(children.isEmpty()&&dir!=root)found.add(Finding(dir,Kind.EMPTY_FOLDER,0,"Empty folder"))
                children.forEach { f ->
                    if(cancelled.get())return@forEach
                    scanned++
                    try {
                        if(f.isDirectory) {
                            val n=f.name.lowercase()
                            if(n==".thumbnails"||n==".tmp"||n==".temp")found.add(Finding(f,Kind.TEMP,sizeTree(f),"Temporary folder"))
                            else pending.add(f)
                        } else {
                            val n=f.name.lowercase(); val len=f.length()
                            when {
                                n.startsWith(".trashed-")->found.add(Finding(f,Kind.TRASH,len,"MediaStore trashed file"))
                                n.startsWith(".pending-")->found.add(Finding(f,Kind.TRASH,len,"Pending media file"))
                                n.endsWith(".tmp")||n.endsWith(".temp")||n.endsWith(".log")->found.add(Finding(f,Kind.TEMP,len,"Temporary or log file"))
                                len==0L->found.add(Finding(f,Kind.ZERO_BYTE,0,"Zero-byte file"))
                                len>=thresholdBytes->found.add(Finding(f,Kind.LARGE,len,"Large file"))
                            }
                            if(isCheckedFormat(n)&&len>0&&!validHeader(f,n))found.add(Finding(f,Kind.CORRUPT,len,"Invalid or unreadable file header"))
                        }
                    }catch(_:Exception){skipped++}
                }
                if(scanned%40==0)progress(dir.absolutePath,scanned)
            }
            done(Result(found.distinctBy { it.file.absolutePath }.sortedByDescending { it.bytes },scanned,skipped))
        }
    }
    private fun isCheckedFormat(n:String)=listOf(".jpg",".jpeg",".png",".zip",".apk",".mp4").any{n.endsWith(it)}
    private fun validHeader(f:File,n:String):Boolean=try{FileInputStream(f).use { input ->
        val b=ByteArray(12); val count=input.read(b)
        when {
            n.endsWith(".jpg")||n.endsWith(".jpeg")->count>=3&&b[0]==0xff.toByte()&&b[1]==0xd8.toByte()&&b[2]==0xff.toByte()
            n.endsWith(".png")->count>=8&&b.copyOfRange(0,8).contentEquals(byteArrayOf(0x89.toByte(),0x50,0x4e,0x47,0x0d,0x0a,0x1a,0x0a))
            n.endsWith(".zip")||n.endsWith(".apk")->count>=4&&b[0]==0x50.toByte()&&b[1]==0x4b.toByte()
            n.endsWith(".mp4")->count>=8&&String(b,4,4,Charsets.US_ASCII)=="ftyp"
            else->true
        }
    }}catch(_:Exception){false}
    private fun sizeTree(f:File):Long=if(f.isFile)f.length() else f.listFiles()?.sumOf{sizeTree(it)}?:0L
    fun delete(item:Finding):Boolean=try{if(!item.file.exists())true else if(item.file.isDirectory)item.file.deleteRecursively() else item.file.delete()}catch(_:Exception){false}
    fun summary():Triple<Long,Long,Long>{val s=StatFs(Environment.getExternalStorageDirectory().path);return Triple(s.totalBytes,s.availableBytes,s.totalBytes-s.availableBytes)}
}
