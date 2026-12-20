package dev.mahim.marchix

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.documentfile.provider.DocumentFile
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.net.Socket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Inet4Address
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LAN-only read-only HTTP and FTP file sharing. The SAF tree permission is the security boundary:
 * the service never exposes files outside the user-selected folder.
 */
class WirelessShareService : Service() {
    private val running = AtomicBoolean(false)
    private val workers = Executors.newCachedThreadPool()
    @Volatile private var httpSocket: ServerSocket? = null
    @Volatile private var ftpSocket: ServerSocket? = null
    @Volatile private var treeUri: Uri? = null

    override fun onCreate() {
        super.onCreate()
        val channel = "marchix_lan_share"
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channel, "MArchix file sharing", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification: Notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("MArchix sharing is active")
            .setContentText("Files in your selected folder are available on your local network")
            .setOngoing(true).build()
        startForeground(3208, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val uri = intent?.data
        if (uri == null) { stopSelf(); return START_NOT_STICKY }
        treeUri = uri
        if (running.compareAndSet(false, true)) {
            workers.execute { serveHttp() }
            workers.execute { serveFtp() }
        }
        return START_STICKY
    }

    private fun root(): DocumentFile? = treeUri?.let { DocumentFile.fromTreeUri(this, it) }

    private fun serveHttp() {
        try {
            httpSocket = ServerSocket(8080)
            while (running.get()) {
                val client = httpSocket?.accept() ?: break
                workers.execute { handleHttp(client) }
            }
        } catch (_: Exception) { } finally { httpSocket?.close() }
    }

    private fun handleHttp(socket: Socket) {
        socket.use { client ->
            try {
                client.soTimeout = 12000
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.US_ASCII))
                val request = reader.readLine() ?: return
                while (reader.readLine()?.isNotEmpty() == true) {}
                val parts = request.split(" ")
                if (parts.size < 2 || parts[0] !in listOf("GET", "HEAD")) {
                    respond(client, 405, "Method Not Allowed", "Only GET and HEAD are supported."); return
                }
                val path = java.net.URLDecoder.decode(parts[1].substringBefore('?'), "UTF-8")
                    .removePrefix("/").split('/').filter { it.isNotBlank() && it != "." && it != ".." }
                var item = root() ?: run { respond(client, 503, "Unavailable", "Shared folder unavailable"); return }
                for (segment in path) item = item.findFile(segment) ?: run { respond(client, 404, "Not Found", "Not found"); return }
                if (item.isDirectory) {
                    val html = buildString {
                        append("<!doctype html><meta name='viewport' content='width=device-width'><h2>MArchix shared files</h2><ul>")
                        if (path.isNotEmpty()) append("<li><a href='../'>../</a></li>")
                        item.listFiles().sortedBy { it.name?.lowercase() }.forEach { child ->
                            val name = child.name ?: return@forEach
                            val href = path.joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8") }.let { if (it.isEmpty()) "" else "$it/" } + java.net.URLEncoder.encode(name, "UTF-8")
                            append("<li><a href='/$href${if (child.isDirectory) "/" else ""}'>${escape(name)}${if (child.isDirectory) "/" else ""}</a></li>")
                        }
                        append("</ul>")
                    }
                    respond(client, 200, "OK", html, "text/html; charset=utf-8")
                } else {
                    val input = contentResolver.openInputStream(item.uri)
                    if (input == null) { respond(client, 404, "Not Found", "Cannot read file"); return }
                    val out = client.getOutputStream()
                    val header = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${item.length()}\r\nContent-Disposition: attachment; filename=\"${(item.name ?: "download").replace("\"", "")}\"\r\nConnection: close\r\n\r\n"
                    out.write(header.toByteArray(Charsets.US_ASCII))
                    if (parts[0] == "GET") input.use { it.copyTo(out) } else input.close()
                    out.flush()
                }
            } catch (_: Exception) { }
        }
    }

    private fun respond(s: Socket, code: Int, reason: String, body: String, type: String = "text/plain; charset=utf-8") {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val out = s.getOutputStream()
        out.write("HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
        out.write(bytes); out.flush()
    }

    private fun serveFtp() {
        try {
            ftpSocket = ServerSocket(2121)
            while (running.get()) {
                val client = ftpSocket?.accept() ?: break
                workers.execute { handleFtp(client) }
            }
        } catch (_: Exception) { } finally { ftpSocket?.close() }
    }

    private fun handleFtp(control: Socket) {
        var passive: ServerSocket? = null
        var data: Socket? = null
        control.use { c ->
            val reader = BufferedReader(InputStreamReader(c.getInputStream(), Charsets.US_ASCII))
            val writer = BufferedWriter(OutputStreamWriter(c.getOutputStream(), Charsets.US_ASCII))
            fun reply(message: String) { writer.write(message + "\r\n"); writer.flush() }
            fun current(path: String): DocumentFile? {
                var d = root() ?: return null
                path.trim('/').split('/').filter { it.isNotBlank() && it != "." && it != ".." }.forEach {
                    d = d.findFile(it) ?: return null
                }
                return d
            }
            reply("220 MArchix FTP read-only server")
            try {
                while (running.get()) {
                    val line = reader.readLine() ?: break
                    val command = line.substringBefore(' ').uppercase()
                    val arg = line.substringAfter(' ', "")
                    when (command) {
                        "USER" -> reply("331 Password required")
                        "PASS" -> reply("230 Logged in")
                        "SYST" -> reply("215 UNIX Type: L8")
                        "FEAT" -> { reply("211-Features"); reply(" PASV"); reply("211 End") }
                        "PWD", "XPWD" -> reply("257 \"/\" is current directory")
                        "TYPE" -> reply("200 Type set")
                        "NOOP" -> reply("200 OK")
                        "PASV" -> {
                            passive?.close(); passive = ServerSocket(0)
                            val ip = localIp().split('.').map { it.toInt() }
                            val port = passive!!.localPort
                            reply("227 Entering Passive Mode (${ip[0]},${ip[1]},${ip[2]},${ip[3]},${port / 256},${port % 256})")
                        }
                        "LIST", "NLST", "RETR" -> {
                            val target = if (command == "RETR") current(arg) else current(arg.ifBlank { "/" })
                            if (target == null) { reply("550 Not found"); continue }
                            val server = passive
                            if (server == null) { reply("425 Use PASV first"); continue }
                            reply("150 Opening data connection")
                            data = server.accept(); server.close(); passive = null
                            data!!.use { ds ->
                                if (command == "RETR" && target.isFile) {
                                    contentResolver.openInputStream(target.uri)?.use { it.copyTo(ds.getOutputStream()) }
                                } else if (target.isDirectory) {
                                    val out = BufferedWriter(OutputStreamWriter(ds.getOutputStream(), Charsets.UTF_8))
                                    target.listFiles().forEach { child ->
                                        val name = child.name ?: return@forEach
                                        out.write(if (child.isDirectory) "drwxr-xr-x 1 user group 0 Jan 01 00:00 $name\r\n" else "-rw-r--r-- 1 user group ${child.length()} Jan 01 00:00 $name\r\n")
                                    }
                                    out.flush()
                                }
                            }
                            reply("226 Transfer complete")
                        }
                        "STOR", "APPE", "DELE", "MKD", "RMD", "RNFR", "RNTO" -> reply("550 Read-only sharing")
                        "CWD" -> reply(if (current(arg)?.isDirectory == true) "250 Directory changed" else "550 Not a directory")
                        "QUIT" -> { reply("221 Goodbye"); break }
                        else -> reply("502 Command not implemented")
                    }
                }
            } catch (_: Exception) { } finally { passive?.close(); data?.close() }
        }
    }

    private fun localIp(): String = try {
        NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }?.hostAddress ?: "127.0.0.1"
    } catch (_: Exception) { "127.0.0.1" }

    private fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    override fun onDestroy() {
        running.set(false)
        try { httpSocket?.close() } catch (_: Exception) {}
        try { ftpSocket?.close() } catch (_: Exception) {}
        workers.shutdownNow()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
