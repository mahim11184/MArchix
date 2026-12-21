package dev.mahim.marchix

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.util.TypedValue
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32

/**
 * MArchix Pro Tools — Module 2.
 * Uses streaming I/O throughout; file contents are never loaded for hash/hex operations in full.
 */
class ToolsActivity : ComponentActivity() {
    private val blue = Color.rgb(43, 126, 190)
    private val dark = Color.rgb(35, 57, 78)
    private lateinit var root: LinearLayout
    private var editUri: Uri? = null
    private var editName = ""
    private var editor: EditText? = null
    private var encoding = Charsets.UTF_8
    private val undo = ArrayDeque<String>()
    private val redo = ArrayDeque<String>()
    private var applyingHistory = false
    private var hexUri: Uri? = null
    private var hexChannel: FileChannel? = null
    private var hexWriteChannel: FileChannel? = null
    private var hexReadPfd: android.os.ParcelFileDescriptor? = null
    private var hexWritePfd: android.os.ParcelFileDescriptor? = null
    private var hexOffset = 0L
    private var hexLength = 0L
    private val hexPageSize = 256
    private var diffFirst: Uri? = null
    private var diffFirstName = ""

    private val openSecond = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            val first = diffFirst
            if (first != null) compareFiles(first, uri, diffFirstName, displayName(uri))
        }
    }
    private val openOne = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (_: Exception) {}
            when (pendingAction) {
                "editor" -> openEditor(uri)
                "hex" -> openHex(uri)
                "hash" -> calculateHashes(uri)
                "diff1" -> { diffFirst = uri; diffFirstName = displayName(uri); openSecond.launch(arrayOf("*/*")) }
            }
        }
        pendingAction = ""
    }
    private var pendingAction = ""
    private val openTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (_: Exception) {}
            batchRename(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showHome()
        intent.getStringExtra("marchix_open_uri")?.let { raw ->
            runCatching { Uri.parse(raw) }.getOrNull()?.let { uri ->
                val name = displayName(uri)
                val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (ext in setOf("bin", "dll", "so", "exe", "dat", "class", "dex", "odex", "oat", "jar", "wasm")) openHex(uri)
                else openEditor(uri)
            }
        }
    }

    private fun base(title: String) {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 12, 16, 16); setBackgroundColor(Color.rgb(245, 249, 253)) }
        root.addView(TextView(this).apply {
            text = "‹   $title"; textSize = 20f; setTextColor(dark); setPadding(0, 8, 0, 18)
            setOnClickListener { showHome() }
        })
        setContentView(root)
    }

    private fun action(label: String, detail: String, run: () -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(14, 13, 12, 13)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.WHITE); cornerRadius = 18f
                setStroke(1, Color.rgb(224, 235, 245))
            }
            isClickable = true; isFocusable = true; elevation = dp(1).toFloat()
            setOnClickListener { run() }
        }
        val glyph = when(label) {
            "Code & Text Editor" -> "✎"
            "Hex Editor" -> "⌗"
            "File Diff" -> "⇄"
            "Batch Rename" -> "✣"
            else -> "#"
        }
        card.addView(TextView(this).apply {
            text = glyph; textSize = 24f; gravity = Gravity.CENTER
            setTextColor(Color.rgb(28, 112, 190))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(232, 244, 255)); cornerRadius = 14f
            }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(13), 0, dp(8), 0) }
        copy.addView(TextView(this).apply { text = label; textSize = 15f; setTextColor(dark); setTypeface(typeface, android.graphics.Typeface.BOLD) })
        copy.addView(TextView(this).apply { text = detail; textSize = 11f; setTextColor(Color.rgb(112, 126, 143)); setPadding(0, dp(4), 0, 0) })
        card.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(TextView(this).apply { text = "›"; textSize = 25f; setTextColor(Color.rgb(145, 160, 177)) })
        root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
    }

    private fun showHome() {
        base("MArchix  •  Pro Tools")
        val intro = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.rgb(226, 240, 253))
                cornerRadius = dp(22).toFloat()
            }
        }
        intro.addView(TextView(this).apply {
            text = "Power tools for your files"
            textSize = 19f
            setTextColor(dark)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        intro.addView(TextView(this).apply {
            text = "Edit text, inspect binary data, compare files, rename folders and verify file integrity."
            textSize = 12f
            setTextColor(Color.rgb(82, 108, 134))
            setPadding(0, dp(6), 0, 0)
        })
        root.addView(intro, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })
        root.addView(TextView(this).apply {
            text = "EDIT & INSPECT"
            textSize = 11f
            setTextColor(Color.rgb(105, 125, 146))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(3), 0, 0, dp(9))
            letterSpacing = 0.08f
        })
        action("Code & Text Editor", "Text, XML, JSON, smali and scripts • Find / Replace • Undo / Redo") { choose("editor") }
        action("Hex Editor", "Inspect and patch .bin, .dll, .so and other binary files") { choose("hex") }
        root.addView(TextView(this).apply {
            text = "FILE OPERATIONS"
            textSize = 11f
            setTextColor(Color.rgb(105, 125, 146))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(3), dp(8), 0, dp(9))
            letterSpacing = 0.08f
        })
        action("File Diff", "Compare two text files and review changed lines") { pendingAction = "diff1"; openOne.launch(arrayOf("text/*", "application/json", "application/xml", "*/*")) }
        action("Batch Rename", "Rename folder items with find / replace, numbering and case rules") { openTree.launch(null) }
        action("Hash Calculator", "Streaming MD5, SHA-1, SHA-256 and CRC32 checksums") { choose("hash") }
        root.addView(TextView(this).apply {
            text = "Operations use streaming I/O where possible. Batch rename affects direct children of the selected folder; storage providers may restrict renaming."
            textSize = 11f
            setTextColor(Color.rgb(112, 126, 143))
            setPadding(dp(4), dp(12), dp(4), dp(8))
        })
    }

    private fun choose(action: String) {
        pendingAction = action
        openOne.launch(arrayOf("*/*"))
    }

    private fun displayName(uri: Uri): String {
        if (uri.scheme == "file") return File(uri.path ?: "").name
        return contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else uri.lastPathSegment ?: "file"
        } ?: "file"
    }

    private fun readText(uri: Uri, charset: Charset): String =
        contentResolver.openInputStream(uri)?.bufferedReader(charset)?.use { it.readText() }
            ?: throw IllegalStateException("Unable to read selected file")

    private fun openEditor(uri: Uri) {
        editUri = uri
        editName = displayName(uri)
        encoding = Charsets.UTF_8
        val initial = try { readText(uri, encoding) } catch (e: Exception) { toast("Cannot open text: ${e.message}"); return }
        undo.clear(); redo.clear()
        base("Text Editor • $editName")
        val bar = LinearLayout(this)
        bar.addView(smallButton("UTF-8") { chooseEncoding(Charsets.UTF_8) }, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(smallButton("Latin-1") { chooseEncoding(Charsets.ISO_8859_1) }, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(smallButton("Undo") { history(false) }, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(smallButton("Redo") { history(true) }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(bar)
        val findBar = LinearLayout(this)
        val find = EditText(this).apply { hint = "Find"; isSingleLine = true }
        val replace = EditText(this).apply { hint = "Replace with"; isSingleLine = true }
        findBar.addView(find, LinearLayout.LayoutParams(0, -2, 1f))
        findBar.addView(replace, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(findBar)
        root.addView(smallButton("Find next") {
            val text = editor?.text?.toString().orEmpty(); val term = find.text.toString()
            if (term.isNotEmpty()) {
                val start = (editor?.selectionStart ?: 0).coerceAtLeast(0)
                val index = text.indexOf(term, start, ignoreCase = false).let { if (it < 0) text.indexOf(term) else it }
                if (index >= 0) editor?.setSelection(index, index + term.length) else toast("No match")
            }
        })
        root.addView(smallButton("Replace all") {
            val term = find.text.toString()
            if (term.isNotEmpty()) editor?.setText(editor?.text?.toString()?.replace(term, replace.text.toString()) ?: "")
        })
        editor = EditText(this).apply {
            setText(initial); textSize = 13f; typeface = android.graphics.Typeface.MONOSPACE
            gravity = android.view.Gravity.TOP or Gravity.START
            setTextColor(Color.rgb(34, 48, 62)); setPadding(12, 12, 12, 12)
            setBackgroundColor(Color.WHITE); setHorizontallyScrolling(true)
            addTextChangedListener(object : android.text.TextWatcher {
                private var before = ""
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) { before = s?.toString().orEmpty() }
                override fun onTextChanged(s: CharSequence?, start: Int, beforeCount: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    if (!applyingHistory && before != s.toString()) { undo.addLast(before); if (undo.size > 100) undo.removeFirst(); redo.clear() }
                }
            })
        }
        root.addView(android.widget.ScrollView(this).apply { addView(editor) }, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(smallButton("Save") { saveEditor() })
    }

    private fun chooseEncoding(charset: Charset) {
        val uri = editUri ?: return
        encoding = charset
        try {
            val decoded = readText(uri, charset)
            applyingHistory = true
            editor?.setText(decoded)
            editor?.setSelection(decoded.length)
            applyingHistory = false
            undo.clear(); redo.clear()
            toast("Loaded as ${charset.name()}")
        } catch (e: Exception) { toast("Encoding change failed: ${e.message}") }
    }

    private fun history(redoAction: Boolean) {
        val from = if (redoAction) redo else undo
        val to = if (redoAction) undo else redo
        if (from.isEmpty()) return
        val current = editor?.text?.toString().orEmpty()
        val target = from.removeLast()
        to.addLast(current)
        applyingHistory = true
        editor?.setText(target)
        editor?.setSelection(target.length)
        applyingHistory = false
    }

    private fun saveEditor() {
        val uri = editUri ?: return
        try {
            contentResolver.openOutputStream(uri, "wt")?.bufferedWriter(encoding)?.use { it.write(editor?.text?.toString().orEmpty()) }
                ?: throw IllegalStateException("Provider did not allow writing")
            toast("Saved")
        } catch (e: Exception) { toast("Save failed: ${e.message}") }
    }

    private fun openHex(uri: Uri) {
        closeHex()
        val readPfd = try { contentResolver.openFileDescriptor(uri, "r") } catch (_: Exception) { null }
            ?: run { toast("This provider does not support random-access reading"); return }
        val writePfd = try { contentResolver.openFileDescriptor(uri, "rw") } catch (_: Exception) { null }
            ?: run { readPfd.close(); toast("This provider does not support random-access writing"); return }
        try {
            val channel = java.io.FileInputStream(readPfd.fileDescriptor).channel
            val writeChannel = java.io.FileOutputStream(writePfd.fileDescriptor).channel
            hexReadPfd = readPfd
            hexWritePfd = writePfd
            hexChannel = channel
            hexWriteChannel = writeChannel
            hexUri = uri
            hexLength = channel.size()
            hexOffset = 0
            base("Hex Editor • ${displayName(uri)}")
            val status = TextView(this).apply { setTextColor(dark); textSize = 12f }
            val content = TextView(this).apply {
                typeface = android.graphics.Typeface.MONOSPACE; textSize = 12f
                setTextColor(Color.rgb(34, 48, 62)); setPadding(12, 12, 12, 12); setBackgroundColor(Color.WHITE)
            }
            fun renderPage() {
                val ch = hexChannel ?: return
                val buffer = ByteBuffer.allocate(hexPageSize)
                ch.position(hexOffset)
                val count = ch.read(buffer).coerceAtLeast(0)
                buffer.flip()
                val bytes = ByteArray(count); buffer.get(bytes)
                val out = StringBuilder()
                var i = 0
                while (i < bytes.size) {
                    val lineStart = i
                    out.append(String.format(Locale.US, "%08X  ", hexOffset + i))
                    val ascii = StringBuilder()
                    for (j in 0 until 16) {
                        if (i + j < bytes.size) {
                            val b = bytes[i + j].toInt() and 255
                            out.append(String.format(Locale.US, "%02X ", b))
                            ascii.append(if (b in 32..126) b.toChar() else '.')
                        } else { out.append("   "); ascii.append(' ') }
                    }
                    out.append(" |").append(ascii).append("|\n")
                    i = lineStart + 16
                }
                content.text = out.toString()
                status.text = "Offset 0x${hexOffset.toString(16).uppercase()} / $hexLength bytes"
            }
            root.addView(status)
            root.addView(android.widget.ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
            val controls = LinearLayout(this)
            controls.addView(smallButton("◀ 256") { hexOffset = (hexOffset - hexPageSize).coerceAtLeast(0); renderPage() }, LinearLayout.LayoutParams(0, -2, 1f))
            controls.addView(smallButton("256 ▶") { hexOffset = (hexOffset + hexPageSize).coerceAtMost((hexLength - 1).coerceAtLeast(0)); renderPage() }, LinearLayout.LayoutParams(0, -2, 1f))
            controls.addView(smallButton("Patch") { patchHex(::renderPage) }, LinearLayout.LayoutParams(0, -2, 1f))
            root.addView(controls)
            renderPage()
        } catch (e: Exception) { try { readPfd.close() } catch (_: Exception) {}; try { writePfd.close() } catch (_: Exception) {}; closeHex(); toast("Hex open failed: ${e.message}") }
    }

    private fun patchHex(refresh: () -> Unit) {
        val channel = hexWriteChannel ?: return
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 8, 20, 0) }
        val offset = EditText(this).apply { hint = "Offset (hex), e.g. 10"; setSingleLine(true) }
        val bytes = EditText(this).apply { hint = "Bytes, e.g. DE AD BE EF"; setSingleLine(true) }
        form.addView(offset); form.addView(bytes)
        AlertDialog.Builder(this).setTitle("Patch bytes").setView(form)
            .setPositiveButton("Write") { _, _ ->
                try {
                    val pos = offset.text.toString().trim().removePrefix("0x").toLong(16)
                    val data = bytes.text.toString().trim().split(Regex("[ ,:]+")).filter { it.isNotBlank() }.map { it.toInt(16).toByte() }.toByteArray()
                    require(data.isNotEmpty() && pos >= 0 && pos + data.size <= hexLength)
                    channel.position(pos); channel.write(ByteBuffer.wrap(data)); hexOffset = (pos / hexPageSize) * hexPageSize
                    refresh(); toast("Bytes patched")
                } catch (e: Exception) { toast("Patch failed: ${e.message}") }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun closeHex() {
        try { hexChannel?.close() } catch (_: Exception) {}
        try { hexWriteChannel?.close() } catch (_: Exception) {}
        try { hexReadPfd?.close() } catch (_: Exception) {}
        try { hexWritePfd?.close() } catch (_: Exception) {}
        hexChannel = null; hexWriteChannel = null; hexReadPfd = null; hexWritePfd = null
    }

    private fun calculateHashes(uri: Uri) {
        base("Hash Calculator • ${displayName(uri)}")
        val output = TextView(this).apply { text = "Calculating…"; textSize = 13f; typeface = android.graphics.Typeface.MONOSPACE; setTextColor(dark) }
        root.addView(output)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val md5 = MessageDigest.getInstance("MD5"); val sha1 = MessageDigest.getInstance("SHA-1"); val sha256 = MessageDigest.getInstance("SHA-256"); val crc = CRC32()
                var total = 0L
                contentResolver.openInputStream(uri)?.buffered(64 * 1024)?.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer); if (n < 0) break
                        md5.update(buffer, 0, n); sha1.update(buffer, 0, n); sha256.update(buffer, 0, n); crc.update(buffer, 0, n); total += n
                    }
                } ?: throw IllegalStateException("Cannot read selected file")
                "Size: $total bytes\nMD5: ${md5.digest().hex()}\nSHA-1: ${sha1.digest().hex()}\nSHA-256: ${sha256.digest().hex()}\nCRC32: ${java.lang.Long.toHexString(crc.value).uppercase()}"
            }
            output.text = try { result } catch (e: Exception) { "Hash failed: ${e.message}" }
        }
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private fun compareFiles(first: Uri, second: Uri, firstName: String, secondName: String) {
        base("File Diff")
        val output = TextView(this).apply { textSize = 12f; typeface = android.graphics.Typeface.MONOSPACE; setTextColor(dark); setPadding(10, 10, 10, 10); setBackgroundColor(Color.WHITE) }
        root.addView(android.widget.ScrollView(this).apply { addView(output) }, LinearLayout.LayoutParams(-1, 0, 1f))
        lifecycleScope.launch {
            val diff = withContext(Dispatchers.IO) {
                val a = readText(first, Charsets.UTF_8).lines()
                val b = readText(second, Charsets.UTF_8).lines()
                val max = maxOf(a.size, b.size)
                buildString {
                    append("A: $firstName\nB: $secondName\n\n")
                    for (i in 0 until max) {
                        val left = a.getOrNull(i); val right = b.getOrNull(i)
                        when {
                            left == right -> append("  ${i + 1}: ${left.orEmpty()}\n")
                            left == null -> append("+ ${i + 1}: $right\n")
                            right == null -> append("- ${i + 1}: $left\n")
                            else -> { append("- ${i + 1}: $left\n"); append("+ ${i + 1}: $right\n") }
                        }
                    }
                }
            }
            output.text = try { diff } catch (e: Exception) { "Diff failed: ${e.message}" }
        }
    }

    private fun batchRename(treeUri: Uri) {
        val folder = DocumentFile.fromTreeUri(this, treeUri) ?: run { toast("Cannot open folder"); return }
        val files = folder.listFiles().filterNot { it.isDirectory }
        if (files.isEmpty()) { toast("No files in this folder"); return }
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 8, 20, 0) }
        fun field(hintText: String) = EditText(this).apply { hint = hintText; setSingleLine(true) }
        val find = field("Find text (optional)")
        val replace = field("Replace with")
        val prefix = field("Prefix")
        val suffix = field("Suffix")
        val start = field("Numbering start (optional, e.g. 1)")
        val width = field("Number width (default 3)")
        val regex = CheckBox(this).apply { text = "Treat Find as regular expression" }
        val case = Spinner(this).apply { adapter = ArrayAdapter(this@ToolsActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Keep case", "UPPERCASE", "lowercase")) }
        listOf(find, replace, prefix, suffix, start, width, regex, case).forEach { form.addView(it) }
        AlertDialog.Builder(this).setTitle("Batch Rename • ${files.size} files").setView(form)
            .setPositiveButton("Preview") { _, _ ->
                val preview = files.mapIndexed { index, doc ->
                    val old = doc.name ?: "file"
                    var new = old
                    val f = find.text.toString()
                    if (f.isNotEmpty()) new = try {
                        if (regex.isChecked) new.replace(Regex(f), replace.text.toString())
                        else new.replace(f, replace.text.toString())
                    } catch (_: Exception) { old }
                    new = prefix.text.toString() + new + suffix.text.toString()
                    new = when (case.selectedItemPosition) { 1 -> new.uppercase(); 2 -> new.lowercase(); else -> new }
                    if (start.text.isNotBlank()) {
                        val n = (start.text.toString().toIntOrNull() ?: 1) + index
                        val digits = (width.text.toString().toIntOrNull() ?: 3).coerceIn(1, 8)
                        val dot = new.lastIndexOf('.').takeIf { it > 0 } ?: new.length
                        new.substring(0, dot) + n.toString().padStart(digits, '0') + new.substring(dot)
                    } else new
                }
                AlertDialog.Builder(this).setTitle("Rename preview").setMessage(files.indices.joinToString("\n") { "${files[it].name}  →  ${preview[it]}" })
                    .setPositiveButton("Apply") { _, _ ->
                        var success = 0
                        files.forEachIndexed { i, doc ->
                            val name = preview[i]
                            if (name.isNotBlank() && folder.findFile(name) == null && doc.renameTo(name)) success++
                        }
                        toast("Renamed $success of ${files.size} files")
                    }.setNegativeButton("Cancel", null).show()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun smallButton(label: String, action: () -> Unit) = TextView(this).apply {
        text = label; gravity = Gravity.CENTER; textSize = 12f; setTextColor(blue); setPadding(8, 12, 8, 12)
        setOnClickListener { action() }
    }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    override fun onDestroy() { closeHex(); super.onDestroy() }
}
