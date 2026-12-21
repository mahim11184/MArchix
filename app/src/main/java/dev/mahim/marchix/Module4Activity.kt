package dev.mahim.marchix

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.fragment.app.FragmentActivity
import java.io.*
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class Module4Activity : FragmentActivity() {
    private val prefs by lazy { getSharedPreferences("marchix_module4", MODE_PRIVATE) }
    private lateinit var root: LinearLayout
    private var player: MediaPlayer? = null
    private var pdf: PdfRenderer? = null
    private var pdfPfd: ParcelFileDescriptor? = null
    private var pdfPage = 0
    private val vaultDir by lazy { File(filesDir, "vault").apply { mkdirs() } }
    private val openViewer = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) showViewer(uri) }
    private val chooseVaultFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) askPasswordAndEncrypt(uri, false) }
    private val chooseVaultFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            askPasswordAndEncrypt(uri, true)
        }
    }
    private val chooseRestoreFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) restoreVault(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        renderHome()
        intent.getStringExtra("marchix_open_uri")?.let { raw ->
            runCatching { Uri.parse(raw) }.getOrNull()?.let { uri -> showViewer(uri) }
        }
    }
    override fun onDestroy() { releaseMedia(); super.onDestroy() }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun label(s: String, size: Float = 15f, bold: Boolean = false) = TextView(this).apply {
        text=s; textSize=size; setTextColor(Color.rgb(28,48,72)); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dp(14),dp(10),dp(14),dp(10))
    }
    private fun action(s: String, run: () -> Unit) = Button(this).apply { text=s; setOnClickListener { run() } }
    private fun base(title: String) {
        root = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(12),dp(10),dp(12),dp(12)); setBackgroundColor(Color.rgb(239,246,253)) }
        root.addView(label(title,22f,true))
        root.addView(action("‹  MArchix tools") { renderHome() })
        setContentView(root)
    }
    private fun renderHome() {
        base("Media, Bookmarks & Vault")
        root.addView(label("Open files inside MArchix",16f,true))
        root.addView(action("Open image / audio / video / PDF") { openViewer.launch(arrayOf("image/*","audio/*","video/*","application/pdf")) })
        root.addView(action("Bookmarks") { showBookmarks() })
        root.addView(action("Storage usage analyzer") { showStorageAnalyzer() })
        root.addView(action("Encrypted vault") { unlockVaultScreen() })
        root.addView(label("Vault uses AES-256-GCM with PBKDF2-HMAC-SHA256. Folder backups are encrypted as ZIP archives."))
    }

    private fun showViewer(uri: Uri) {
        releaseMedia()
        val mime = contentResolver.getType(uri) ?: ""
        val name = DocumentFile.fromSingleUri(this,uri)?.name ?: "Selected file"
        base(name)
        when {
            mime.startsWith("image/") -> {
                val image = ImageView(this).apply { adjustViewBounds=true; scaleType=ImageView.ScaleType.FIT_CENTER }
                root.addView(ScrollView(this).apply { addView(image) }, LinearLayout.LayoutParams(-1,0,1f))
                try { contentResolver.openInputStream(uri)?.use { image.setImageBitmap(BitmapFactory.decodeStream(it)) } } catch (_:Exception) { image.setImageDrawable(null) }
            }
            mime.startsWith("audio/") -> {
                root.addView(label("Audio playback",16f,true))
                val status=label("Preparing audio…")
                root.addView(status)
                val controls=action("Play / Pause") {
                    val p=player
                    if (p == null) {
                        try {
                            player=MediaPlayer().apply { setDataSource(this@Module4Activity,uri); setOnPreparedListener { status.text="Playing"; it.start() }; setOnCompletionListener { status.text="Finished" }; prepareAsync() }
                        } catch (e:Exception) { status.text="Could not play: ${e.message}" }
                    } else if (p.isPlaying) { p.pause(); status.text="Paused" } else { p.start(); status.text="Playing" }
                }
                root.addView(controls)
                controls.performClick()
            }
            mime.startsWith("video/") -> {
                val video=VideoView(this)
                root.addView(video,LinearLayout.LayoutParams(-1,0,1f))
                video.setVideoURI(uri)
                video.setMediaController(android.widget.MediaController(this).also { it.setAnchorView(video) })
                video.setOnPreparedListener { it.start() }
                video.setOnErrorListener { _,_,_ -> Toast.makeText(this,"This video format could not be played",Toast.LENGTH_LONG).show(); true }
            }
            mime=="application/pdf" || name.endsWith(".pdf",true) -> showPdf(uri)
            else -> root.addView(label("Unsupported file type: $mime"))
        }
    }
    private fun showPdf(uri: Uri) {
        try {
            pdfPfd=contentResolver.openFileDescriptor(uri,"r") ?: throw IOException("Cannot open PDF")
            pdf=PdfRenderer(pdfPfd!!)
            pdfPage=0
            val image=ImageView(this).apply { adjustViewBounds=true; scaleType=ImageView.ScaleType.FIT_CENTER }
            val pageLabel=label("")
            val holder=FrameLayout(this)
            holder.addView(ScrollView(this).apply { addView(image) },FrameLayout.LayoutParams(-1,-1))
            root.addView(holder,LinearLayout.LayoutParams(-1,0,1f))
            val nav=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER }
            nav.addView(action("Previous") { if(pdfPage>0){pdfPage--; renderPdfPage(image,pageLabel)} })
            nav.addView(pageLabel)
            nav.addView(action("Next") { if(pdfPage < (pdf?.pageCount ?: 1)-1){pdfPage++;renderPdfPage(image,pageLabel)} })
            root.addView(nav)
            renderPdfPage(image,pageLabel)
        } catch (e:Exception) { root.addView(label("PDF could not be rendered: ${e.message}")) }
    }
    private fun renderPdfPage(image: ImageView, info: TextView) {
        val renderer=pdf ?: return
        try {
            renderer.openPage(pdfPage).use { page ->
                val scale=minOf(2f, resources.displayMetrics.widthPixels.toFloat()/page.width)
                val bitmap=Bitmap.createBitmap((page.width*scale).toInt().coerceAtLeast(1),(page.height*scale).toInt().coerceAtLeast(1),Bitmap.Config.ARGB_8888)
                page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                image.setImageBitmap(bitmap)
            }
            info.text="${pdfPage+1} / ${renderer.pageCount}"
        } catch (_:Exception) { info.text="Page render failed" }
    }
    private fun releaseMedia() {
        try { player?.release() } catch (_:Exception) {}; player=null
        try { pdf?.close() } catch (_:Exception) {}; pdf=null
        try { pdfPfd?.close() } catch (_:Exception) {}; pdfPfd=null
    }

    private fun showBookmarks() {
        base("Bookmarks")
        val items=prefs.getStringSet("bookmarks", emptySet())!!.toList().sorted()
        root.addView(action("＋ Add bookmark (choose a file)") {
            openViewer.launch(arrayOf("*/*"))
        })
        items.forEach { encoded ->
            val uri=Uri.parse(encoded)
            val name=DocumentFile.fromSingleUri(this,uri)?.name ?: uri.lastPathSegment ?: "Saved item"
            val row=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
            row.addView(label(name),LinearLayout.LayoutParams(0,-2,1f))
            row.addView(action("Open") { showViewer(uri) })
            row.addView(action("Remove") { val next=prefs.getStringSet("bookmarks",emptySet())!!.toMutableSet(); next.remove(encoded); prefs.edit().putStringSet("bookmarks",next).apply(); showBookmarks() })
            root.addView(row)
        }
        root.addView(action("Add current file as bookmark") {
            Toast.makeText(this,"Choose a file first, then use Add bookmark from its viewer.",Toast.LENGTH_LONG).show()
        })
        root.addView(action("Select file to bookmark") { selectBookmark.launch(arrayOf("*/*")) })
    }
    private val selectBookmark = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null){ try{contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}catch(_:Exception){}; val next=prefs.getStringSet("bookmarks",emptySet())!!.toMutableSet(); next.add(uri.toString()); prefs.edit().putStringSet("bookmarks",next).apply(); showBookmarks() }
    }

    private fun showStorageAnalyzer() {
        base("Storage usage")
        val stat=android.os.StatFs(android.os.Environment.getDataDirectory().path)
        val total=stat.totalBytes; val free=stat.availableBytes; val used=total-free
        root.addView(label("Internal storage used: ${format(used)}"))
        root.addView(label("Available: ${format(free)} of ${format(total)}"))
        val bar=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply { max=100; progress=if(total>0)(used*100/total).toInt() else 0 }
        root.addView(bar,LinearLayout.LayoutParams(-1,dp(16)))
        root.addView(label("Per-app storage breakdown requires Usage Access permission.",13f))
        val analyzer=AppStorageAnalyzer(this)
        if(!analyzer.hasUsageAccess()) root.addView(action("Grant Usage Access") { startActivity(analyzer.usageAccessIntent()) })
        root.addView(action("Scan installed apps") {
            val scanStatus = label("Scanning installed apps…")
            root.addView(scanStatus)
            analyzer.scan(
                includeSystem = false,
                onProgress = { done, totalApps, name ->
                    runOnUiThread { scanStatus.text = "Scanning $done / $totalApps • $name" }
                },
                onDone = { apps ->
                    runOnUiThread {
                        scanStatus.text = "Scan complete • ${apps.size} apps"
                        apps.take(50).forEach { app ->
                            root.addView(label("${app.label} — ${format(app.totalBytes)}"))
                        }
                    }
                },
                onError = { error ->
                    runOnUiThread { scanStatus.text = error }
                }
            )
        })
    }
    private fun format(n:Long):String {
        var v=n.toDouble(); val units=arrayOf("B","KB","MB","GB","TB"); var i=0
        while(v>=1024 && i<units.lastIndex){v/=1024;i++}
        return String.format(java.util.Locale.US,"%.1f %s",v,units[i])
    }

    private fun unlockVaultScreen() {
        base("Encrypted vault")
        root.addView(label("Files are encrypted with AES-256-GCM. The password is never stored. Keep it safe: a forgotten password cannot recover vault data."))
        root.addView(action("Encrypt file") { chooseVaultFile.launch(arrayOf("*/*")) })
        root.addView(action("Encrypt folder") { chooseVaultFolder.launch(null) })
        root.addView(action("Unlock / view vault entries") { showVaultEntries() })
        root.addView(action("Enable biometric app lock") { setBiometricLock(true) })
        root.addView(action("Disable biometric app lock") { setBiometricLock(false) })
    }
    private fun setBiometricLock(enabled:Boolean) {
        if(!enabled){prefs.edit().putBoolean("bio_lock",false).apply();Toast.makeText(this,"Biometric lock disabled",Toast.LENGTH_SHORT).show();return}
        val manager=androidx.biometric.BiometricManager.from(this)
        if(manager.canAuthenticate(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL)!=androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS){
            Toast.makeText(this,"No supported biometric or device lock is enrolled",Toast.LENGTH_LONG).show();return
        }
        prefs.edit().putBoolean("bio_lock",true).apply()
        Toast.makeText(this,"Biometric gate enabled for vault access",Toast.LENGTH_SHORT).show()
    }
    private fun biometricGate(onSuccess:()->Unit) {
        if(!prefs.getBoolean("bio_lock",false)){onSuccess();return}
        val prompt=BiometricPrompt(this,ContextCompat.getMainExecutor(this),object:BiometricPrompt.AuthenticationCallback(){
            override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){onSuccess()}
        })
        val info=BiometricPrompt.PromptInfo.Builder().setTitle("Unlock MArchix vault").setSubtitle("Verify your identity to continue").setAllowedAuthenticators(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL).build()
        prompt.authenticate(info)
    }
    private fun askPasswordAndEncrypt(uri:Uri,folder:Boolean) {
        val input=EditText(this).apply { hint="Create vault password"; inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD }
        AlertDialog.Builder(this).setTitle("Encrypt ${if(folder)"folder" else "file"}").setMessage("Use at least 10 characters. Password cannot be recovered.").setView(input).setNegativeButton("Cancel",null).setPositiveButton("Encrypt"){_,_-> val pass=input.text.toString(); if(pass.length<10){Toast.makeText(this,"Use at least 10 characters",Toast.LENGTH_LONG).show()}else encryptUri(uri,folder,pass) }.show()
    }
    private fun encryptUri(uri:Uri,folder:Boolean,password:String) {
        Thread {
            try {
                val salt=ByteArray(16).also{SecureRandom().nextBytes(it)}
                val nonce=ByteArray(12).also{SecureRandom().nextBytes(it)}
                val key=derive(password,salt)
                val target=File(vaultDir,(System.currentTimeMillis().toString())+".mvault")
                FileOutputStream(target).use { raw ->
                    raw.write("MARCHIX1".toByteArray(Charsets.US_ASCII));raw.write(if(folder)1 else 0);raw.write(salt);raw.write(nonce)
                    val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key,GCMParameterSpec(128,nonce))
                    CipherOutputStream(raw,cipher).use { encrypted ->
                        if(folder) {
                            val temp=File(cacheDir,"marchix-vault-temp.zip")
                            try { FileOutputStream(temp).use { zipOut -> zipTree(uri,zipOut) }; FileInputStream(temp).use { it.copyTo(encrypted) } }
                            finally { temp.delete() }
                        } else contentResolver.openInputStream(uri)?.use { it.copyTo(encrypted) } ?: throw IOException("Cannot read source")
                    }
                }
                runOnUiThread { Toast.makeText(this,"Encrypted vault entry saved",Toast.LENGTH_LONG).show();showVaultEntries() }
            } catch(e:Exception){runOnUiThread{Toast.makeText(this,"Encryption failed: ${e.message}",Toast.LENGTH_LONG).show()}}
        }.start()
    }
    private fun zipTree(treeUri:Uri,out:OutputStream) {
        val rootDoc=DocumentFile.fromTreeUri(this,treeUri) ?: throw IOException("Folder unavailable")
        ZipOutputStream(BufferedOutputStream(out)).use { zip ->
            fun add(doc:DocumentFile,path:String) {
                if(doc.isDirectory){doc.listFiles().forEach{child->add(child,path+child.name+"/")}}
                else {
                    zip.putNextEntry(ZipEntry(path+doc.name))
                    contentResolver.openInputStream(doc.uri)?.use{it.copyTo(zip)} ?: throw IOException("Cannot read ${doc.name}")
                    zip.closeEntry()
                }
            }
            rootDoc.listFiles().forEach{add(it,it.name+"/")}
            zip.finish()
        }
    }
    private fun derive(password:String,salt:ByteArray):SecretKeySpec {
        val spec=PBEKeySpec(password.toCharArray(),salt,210000,256)
        val bytes=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes,"AES")
    }
    private fun showVaultEntries() {
        biometricGate {
            base("Vault entries")
            val files=vaultDir.listFiles()?.filter{it.extension=="mvault"}?.sortedByDescending{it.lastModified()}.orEmpty()
            if(files.isEmpty())root.addView(label("Vault is empty"))
            files.forEach { file ->
                val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
                row.addView(label(file.name),LinearLayout.LayoutParams(0,-2,1f))
                row.addView(action("Decrypt") { askDecryptPassword(file) })
                row.addView(action("Delete") { AlertDialog.Builder(this).setMessage("Permanently delete this encrypted entry?").setNegativeButton("Cancel",null).setPositiveButton("Delete"){_,_->file.delete();showVaultEntries()}.show() })
                root.addView(row)
            }
        }
    }
    private fun askDecryptPassword(file:File) {
        val input=EditText(this).apply{hint="Vault password";inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD}
        AlertDialog.Builder(this).setTitle("Decrypt vault entry").setView(input).setNegativeButton("Cancel",null).setPositiveButton("Continue"){_,_-> chooseRestoreFolder.launch(null); pendingRestoreFile=file; pendingRestorePassword=input.text.toString() }.show()
    }
    private var pendingRestoreFile:File?=null
    private var pendingRestorePassword:String=""
    private fun restoreVault(folderUri:Uri) {
        val file=pendingRestoreFile ?: return
        val password=pendingRestorePassword
        pendingRestoreFile=null;pendingRestorePassword=""
        Thread {
            try {
                val target=DocumentFile.fromTreeUri(this,folderUri) ?: throw IOException("Destination unavailable")
                DataInputStream(FileInputStream(file)).use { input ->
                    val magic=ByteArray(8);input.readFully(magic)
                    if(String(magic,Charsets.US_ASCII)!="MARCHIX1")throw IOException("Invalid vault file")
                    val isFolder=input.read()!=0
                    val salt=ByteArray(16);input.readFully(salt);val nonce=ByteArray(12);input.readFully(nonce)
                    val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,derive(password,salt),GCMParameterSpec(128,nonce))
                    CipherInputStream(input,cipher).use { decrypted ->
                        if(isFolder) unzipTo(decrypted,target) else {
                            val out=target.createFile("application/octet-stream",file.nameWithoutExtension+".restored") ?: throw IOException("Cannot create output")
                            contentResolver.openOutputStream(out.uri)?.use{decrypted.copyTo(it)} ?: throw IOException("Cannot write output")
                        }
                    }
                }
                runOnUiThread{Toast.makeText(this,"Vault entry restored",Toast.LENGTH_LONG).show();showVaultEntries()}
            }catch(e:Exception){runOnUiThread{Toast.makeText(this,"Decryption failed (wrong password or damaged entry): ${e.message}",Toast.LENGTH_LONG).show()}}
        }.start()
    }
    private fun unzipTo(input:InputStream,target:DocumentFile) {
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            while(true) {
                val entry=zip.nextEntry ?: break
                val parts=entry.name.replace('\\','/').split('/').filter{it.isNotBlank() && it!="."}
                if(parts.any{it==".."})throw IOException("Unsafe archive path")
                var parent=target
                for(part in parts.dropLast(if(entry.isDirectory)0 else 1)) parent=parent.findFile(part) ?: parent.createDirectory(part) ?: throw IOException("Cannot create folder")
                if(!entry.isDirectory && parts.isNotEmpty()) {
                    val out=parent.createFile("application/octet-stream",parts.last()) ?: throw IOException("Cannot create file")
                    contentResolver.openOutputStream(out.uri)?.use{zip.copyTo(it)} ?: throw IOException("Cannot write file")
                }
                zip.closeEntry()
            }
        }
    }
}
