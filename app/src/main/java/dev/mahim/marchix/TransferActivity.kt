package dev.mahim.marchix

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import java.io.File

class TransferActivity : ComponentActivity() {
    private lateinit var content: LinearLayout
    private var currentUrl = ""
    private val treePicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                getSharedPreferences("marchix_transfer", MODE_PRIVATE).edit().putString("usb_tree_uri", uri.toString()).apply()
                val folder = DocumentFile.fromTreeUri(this, uri)
                Toast.makeText(this, "USB folder access granted: ${folder?.name ?: "storage"}", Toast.LENGTH_LONG).show()
                render()
            } catch (e: Exception) {
                Toast.makeText(this, "Could not keep USB access: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            currentUrl = intent?.getStringExtra(TransferServerService.EXTRA_URL).orEmpty()
            render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentUrl = getSharedPreferences(TransferServerService.PREFS, MODE_PRIVATE).getString(TransferServerService.PREF_URL, "").orEmpty()
        render()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(TransferServerService.ACTION_STATUS)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(statusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(statusReceiver, filter)
    }

    override fun onStop() {
        try { unregisterReceiver(statusReceiver) } catch (_: Exception) {}
        super.onStop()
    }

    private fun render() {
        val blue = Color.rgb(42, 126, 194)
        val ink = Color.rgb(26, 48, 70)
        val muted = Color.rgb(99, 120, 144)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(241,247,253)); setPadding(20,20,20,20) }
        root.addView(TextView(this).apply { text = "Wi-Fi & USB transfer"; textSize = 24f; setTextColor(ink); setTypeface(null, 1) })
        root.addView(TextView(this).apply { text = "Transfer files between your phone and another device on the same Wi-Fi network."; textSize = 14f; setTextColor(muted); setPadding(0,8,0,18) })
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16,16,16,16); setBackgroundColor(Color.WHITE) }
        card.addView(TextView(this).apply { text = "Wi-Fi file sharing"; textSize = 18f; setTextColor(ink); setTypeface(null,1) })
        card.addView(TextView(this).apply {
            text = if (currentUrl.isBlank()) "Server is stopped" else "Open this address on another device connected to the same Wi-Fi:"
            textSize = 14f; setTextColor(muted); setPadding(0,10,0,6)
        })
        if (currentUrl.isNotBlank()) {
            card.addView(TextView(this).apply { text = currentUrl; textSize = 18f; setTextColor(blue); setPadding(0,6,0,8); textIsSelectable = true })
            try {
                val matrix = MultiFormatWriter().encode(currentUrl, BarcodeFormat.QR_CODE, 480, 480)
                val bitmap = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.RGB_565)
                for (x in 0 until matrix.width) for (y in 0 until matrix.height) bitmap.setPixel(x,y,if(matrix.get(x,y)) Color.BLACK else Color.WHITE)
                card.addView(ImageView(this).apply { setImageBitmap(bitmap); adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER }, LinearLayout.LayoutParams(240,240).apply { gravity = Gravity.CENTER; topMargin = 12; bottomMargin = 12 })
            } catch (_: Exception) {}
        }
        val toggle = Button(this).apply {
            text = if (currentUrl.isBlank()) "Start Wi-Fi sharing" else "Stop sharing"
            setOnClickListener {
                if (currentUrl.isBlank()) {
                    val intent = Intent(this@TransferActivity, TransferServerService::class.java)
                    if (Build.VERSION.SDK_INT >= 26) ContextCompat.startForegroundService(this@TransferActivity, intent) else startService(intent)
                    Toast.makeText(this@TransferActivity, "Starting local file server…", Toast.LENGTH_SHORT).show()
                } else {
                    stopService(Intent(this@TransferActivity, TransferServerService::class.java))
                    currentUrl = ""
                    render()
                }
            }
        }
        card.addView(toggle)
        root.addView(card)
        val usb = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16,16,16,16); setBackgroundColor(Color.WHITE) }
        usb.addView(TextView(this).apply { text = "USB OTG / removable storage"; textSize = 18f; setTextColor(ink); setTypeface(null,1) })
        val drives = findUsbVolumes()
        usb.addView(TextView(this).apply {
            text = if (drives.isEmpty()) "No mounted USB / removable drive detected. Connect a drive, then refresh." else drives.joinToString("\n") { "• ${it.name} — ${it.path}" }
            textSize = 14f; setTextColor(muted); setPadding(0,8,0,10)
        })
        val saved = getSharedPreferences("marchix_transfer", MODE_PRIVATE).getString("usb_tree_uri", null)
        if (saved != null) {
            val granted = try { DocumentFile.fromTreeUri(this, android.net.Uri.parse(saved))?.name } catch (_: Exception) { null }
            usb.addView(TextView(this).apply { text = "Granted folder: ${granted ?: "saved permission"}"; setTextColor(blue); textSize = 13f })
        }
        usb.addView(Button(this).apply { text = "Grant / choose USB folder"; setOnClickListener { treePicker.launch(null) } })
        usb.addView(Button(this).apply { text = "Refresh USB detection"; setOnClickListener { render() } })
        root.addView(usb, LinearLayout.LayoutParams(-1,-2).apply { topMargin = 16 })
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }

    private data class UsbVolume(val name: String, val path: String)

    private fun findUsbVolumes(): List<UsbVolume> {
        return getExternalFilesDirs(null).orEmpty().filterNotNull().mapNotNull { appDir ->
            try {
                if (!Environment.isExternalStorageRemovable(appDir)) return@mapNotNull null
                var volume: File? = appDir
                repeat(4) { volume = volume?.parentFile }
                val mounted = volume?.takeIf { it.exists() && it.canRead() } ?: return@mapNotNull null
                UsbVolume(mounted.name.ifBlank { "Removable storage" }, mounted.absolutePath)
            } catch (_: Exception) { null }
        }.distinctBy { it.path }
    }
}
