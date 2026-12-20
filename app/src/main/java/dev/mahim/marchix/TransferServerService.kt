package dev.mahim.marchix

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.Environment
import androidx.core.app.NotificationCompat
import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.NetworkInterface
import java.net.URLEncoder
import java.util.Collections
import java.util.UUID

class TransferServerService : Service() {
    companion object {
        const val ACTION_STATUS = "dev.mahim.marchix.TRANSFER_STATUS"
        const val EXTRA_URL = "url"
        const val EXTRA_ROOT = "root"
        const val PREFS = "marchix_transfer"
        const val PREF_URL = "transfer_url"
        const val PORT = 8765
        private const val CHANNEL = "marchix_transfer"
        private const val NOTIFICATION_ID = 8765
    }

    private var server: NanoHTTPD? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            stopSelf()
            return START_NOT_STICKY
        }
        createChannel()
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("MArchix file sharing")
            .setContentText("Your phone is sharing files over local Wi-Fi")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NOTIFICATION_ID, notification)

        if (server == null) {
            try {
                val root = sharingRoot()
                val token = UUID.randomUUID().toString().replace("-", "")
                val instance = object : NanoHTTPD("0.0.0.0", PORT) {
                    override fun serve(session: IHTTPSession): Response {
                        return try {
                            val params = session.parameters
                            if (params["key"]?.firstOrNull() != token) return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "Invalid sharing key")
                            val relative = params["path"]?.firstOrNull().orEmpty()
                            val target = safeFile(root, relative)
                                ?: return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "Path denied")
                            if (session.method == Method.POST || session.method == Method.PUT) {
                                if (session.uri != "/upload") return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
                                val rawName = params["name"]?.firstOrNull() ?: "upload.bin"
                                val name = File(rawName).name
                                if (name.isBlank() || name == "." || name == "..") return newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Invalid filename")
                                val destination = safeFile(root, if (relative.isBlank()) name else "$relative/$name")
                                    ?: return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "Path denied")
                                if (destination.exists()) return newFixedLengthResponse(Response.Status.CONFLICT, MIME_PLAINTEXT, "A file with that name already exists")
                                destination.parentFile?.mkdirs()
                                FileOutputStream(destination).use { output -> session.inputStream.copyTo(output) }
                                return newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "Uploaded: ${destination.name}")
                            }
                            if (session.method != Method.GET && session.method != Method.HEAD) {
                                return newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, MIME_PLAINTEXT, "Method not allowed")
                            }
                            if (target.isDirectory) {
                                val children = target.listFiles().orEmpty().sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
                                val base = relative.trim('/')
                                val rows = children.joinToString("") { child ->
                                    val rel = if (base.isBlank()) child.name else "$base/${child.name}"
                                    val href = URLEncoder.encode(rel, "UTF-8")
                                    val label = child.name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                                    "<li><a href='/?path=$href&key=$token'>${if (child.isDirectory) "📁 " else "📄 "}$label</a>${if (child.isFile) " <small>(${child.length()} bytes)</small>" else ""}</li>"
                                }
                                val html = """<!doctype html><meta name="viewport" content="width=device-width"><title>MArchix Share</title><style>body{font:16px system-ui;margin:24px;color:#17324d}a{color:#1676bd}li{padding:8px 0}section{background:#eef7ff;padding:16px;border-radius:14px}button{padding:10px 16px;background:#1676bd;color:white;border:0;border-radius:10px}</style><h2>MArchix file sharing</h2><p>Folder: /${base}</p><section><input id="f" type="file" multiple><button onclick="send()">Upload</button><p id="s"></p></section><ul>$rows</ul><script>async function send(){let fs=document.getElementById('f').files;for(let f of fs){let r=await fetch('/upload?path=${URLEncoder.encode(base, "UTF-8")}&key=$token&name='+encodeURIComponent(f.name),{method:'POST',body:f});document.getElementById('s').textContent=await r.text();if(!r.ok)break;}location.reload();}</script>"""
                                return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html)
                            }
                            if (!target.isFile || !target.canRead()) return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "File not found")
                            val stream = FileInputStream(target)
                            newFixedLengthResponse(Response.Status.OK, getMimeTypeForFile(target.name), stream, target.length())
                        } catch (e: Exception) {
                            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "Transfer error: ${e.message ?: "unknown"}")
                        }
                    }
                }
                instance.start(SOCKET_READ_TIMEOUT, false)
                server = instance
                val url = "http://${localIpv4Address()}:$PORT/?key=$token"
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_URL, url).putString("root", root.absolutePath).apply()
                sendBroadcast(Intent(ACTION_STATUS).setPackage(packageName).putExtra(EXTRA_URL, url).putExtra(EXTRA_ROOT, root.absolutePath))
            } catch (e: Exception) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(PREF_URL).apply()
                stopForeground(true)
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun sharingRoot(): File {
        val external = if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) Environment.getExternalStorageDirectory() else null
        val root = external ?: getExternalFilesDir(null) ?: filesDir
        if (!root.exists()) root.mkdirs()
        return root.canonicalFile
    }

    private fun safeFile(root: File, relative: String): File? {
        return try {
            val base = root.canonicalFile
            val file = File(base, relative.trimStart('/')).canonicalFile
            if (file.path == base.path || file.path.startsWith(base.path + File.separator)) file else null
        } catch (_: Exception) { null }
    }

    private fun localIpv4Address(): String {
        val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
        for (network in interfaces) {
            for (address in Collections.list(network.inetAddresses)) {
                if (!address.isLoopbackAddress && address is java.net.Inet4Address && address.isSiteLocalAddress) return address.hostAddress ?: continue
            }
        }
        return "127.0.0.1"
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "MArchix file sharing", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(PREF_URL).apply()
        sendBroadcast(Intent(ACTION_STATUS).setPackage(packageName).putExtra(EXTRA_URL, ""))
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
