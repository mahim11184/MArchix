package dev.mahim.marchix

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import java.net.Inet4Address
import java.net.NetworkInterface

class WirelessShareActivity : ComponentActivity() {
    private lateinit var root: LinearLayout
    private var shareUri: Uri? = null
    private val prefs by lazy { getSharedPreferences("marchix_share", MODE_PRIVATE) }
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try { contentResolver.takePersistableUriPermission(uri, flags) } catch (_: Exception) {}
            shareUri = uri
            prefs.edit().putString("share_tree", uri.toString()).apply()
            render()
        }
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        shareUri = prefs.getString("share_tree", null)?.let(Uri::parse)
        render()
    }

    private fun render() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(24))
            setBackgroundColor(0xFFEFF6FD.toInt())
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val back = Button(this).apply { text = "‹"; setOnClickListener { finish() } }
        header.addView(back)
        header.addView(TextView(this).apply {
            text = "Wireless & USB"; textSize = 23f; setTextColor(0xFF1C3048.toInt())
            setPadding(dp(12), 0, 0, 0)
        })
        root.addView(header)
        root.addView(TextView(this).apply {
            text = "Share a selected folder over your local Wi-Fi network. Devices must be on the same network."
            textSize = 14f; setTextColor(0xFF607D98.toInt()); setPadding(0, dp(12), 0, dp(12))
        })
        val selected = shareUri?.let { DocumentFile.fromTreeUri(this, it) }
        root.addView(TextView(this).apply {
            text = "Shared folder: " + (selected?.name ?: "Not selected")
            textSize = 15f; setTextColor(0xFF1C3048.toInt())
        })
        root.addView(button("Choose shared folder") { folderPicker.launch(shareUri) })
        root.addView(button("Start Wi-Fi sharing") { startSharing() })
        root.addView(button("Stop sharing") {
            stopService(Intent(this, WirelessShareService::class.java)); render()
        })
        val ip = localIpv4()
        val address = "http://$ip:8080/"
        root.addView(TextView(this).apply {
            text = "HTTP: $address\nFTP: ftp://$ip:2121/\n\nFTP login: anonymous\nPassword: anything"
            textSize = 14f; setTextColor(0xFF1C3048.toInt()); setPadding(0, dp(16), 0, dp(8))
        })
        if (ip != "Not connected") {
            try {
                val matrix = MultiFormatWriter().encode(address, BarcodeFormat.QR_CODE, 560, 560)
                val bitmap = Bitmap.createBitmap(560, 560, Bitmap.Config.RGB_565)
                for (x in 0 until 560) for (y in 0 until 560) bitmap.setPixel(x, y, if (matrix[x, y]) 0xFF17334D.toInt() else -1)
                root.addView(ImageView(this).apply {
                    setImageBitmap(bitmap); adjustViewBounds = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }, LinearLayout.LayoutParams(-1, dp(230)))
            } catch (_: Exception) {}
        }
        root.addView(TextView(this).apply {
            text = "USB OTG storage"
            textSize = 18f; setTextColor(0xFF357FC0.toInt()); setPadding(0, dp(20), 0, dp(8))
        })
        val usbVolumes = removableVolumes()
        if (usbVolumes.isEmpty()) {
            root.addView(TextView(this).apply {
                text = "No readable removable storage detected. Connect a USB OTG drive, wait for Android to mount it, then refresh."
                textSize = 13f; setTextColor(0xFF607D98.toInt())
            })
        } else {
            usbVolumes.forEach { volume ->
                root.addView(button("Open removable storage: ${volume.name ?: "USB drive"}") {
                    folderPicker.launch(null)
                })
                root.addView(TextView(this).apply {
                    text = "Mounted volume detected. Choose its root in Android's folder picker to browse it safely."
                    textSize = 12f; setTextColor(0xFF607D98.toInt())
                })
            }
        }
        root.addView(button("Refresh USB detection") { render() })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun startSharing() {
        val uri = shareUri
        if (uri == null || DocumentFile.fromTreeUri(this, uri)?.canRead() != true) {
            Toast.makeText(this, "Choose a readable folder first", Toast.LENGTH_LONG).show()
            folderPicker.launch(null); return
        }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val intent = Intent(this, WirelessShareService::class.java).setData(uri)
        try {
            ContextCompat.startForegroundService(this, intent)
            Toast.makeText(this, "Sharing service started", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Could not start sharing: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun removableVolumes(): List<java.io.File> = getExternalFilesDirs(null).orEmpty()
        .filterNotNull().filter { Environment.isExternalStorageRemovable(it) }
        .mapNotNull { appDir ->
            var f: java.io.File? = appDir
            repeat(4) { f = f?.parentFile }
            f?.takeIf { it.exists() && it.canRead() }
        }.distinctBy { it.absolutePath }

    private fun localIpv4(): String = try {
        NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }?.hostAddress ?: "Not connected"
    } catch (_: Exception) { "Not connected" }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setOnClickListener { action() }
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
