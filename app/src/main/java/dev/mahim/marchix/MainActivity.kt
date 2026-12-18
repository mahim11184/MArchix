package dev.mahim.marchix

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.BitmapFactory
import android.view.WindowManager
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.widget.*
import androidx.documentfile.provider.DocumentFile
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.util.Locale
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class MainActivity : Activity() {
    private val accent = Color.rgb(0, 126, 189)
    private val bg = Color.rgb(245, 248, 250)
    private val ink = Color.rgb(28, 39, 48)
    private val muted = Color.rgb(105, 119, 130)
    private val prefs by lazy { getSharedPreferences("marchix", MODE_PRIVATE) }
    private var root: DocumentFile? = null
    private val stack = mutableListOf<DocumentFile>()
    private val selected = linkedMapOf<String, DocumentFile>()
    private var clipboard = listOf<DocumentFile>()
    private var cutMode = false
    private var showHidden = false
    private var gridMode = false
    private var sortMode = 0
    private var query = ""
    private lateinit var page: LinearLayout
    private lateinit var listing: LinearLayout
    private lateinit var search: EditText
    private lateinit var selectionLabel: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        val saved = prefs.getString("root_uri", null)
        if (saved != null) try {
            val uri = Uri.parse(saved)
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            root = DocumentFile.fromTreeUri(this, uri)
            root?.let { stack.add(it) }
        } catch (_: Exception) { root = null }
        if (root == null && hasAllFilesAccess()) useAllFilesRoot()
        render()
    }

    override fun onResume() {
        super.onResume()
        if (hasAllFilesAccess() && root == null) { useAllFilesRoot(); if (::page.isInitialized) render() }
    }

    private fun hasAllFilesAccess(): Boolean = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

    private fun useAllFilesRoot() {
        val storage = Environment.getExternalStorageDirectory()
        root = DocumentFile.fromFile(storage)
        stack.clear(); root?.let { stack.add(it) }
        prefs.edit().remove("root_uri").apply()
    }

    private fun requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT < 30) { chooseFolder(); return }
        if (Environment.isExternalStorageManager()) { useAllFilesRoot(); render(); return }
        try {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
            startActivity(intent)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }

    private fun rounded(fill: Int, stroke: Int = Color.TRANSPARENT, radius: Int = 16): GradientDrawable = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat()
        if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun text(value: String, size: Float = 14f, color: Int = ink, bold: Boolean = false) =
        TextView(this).apply {
            text = value; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
    private fun button(value: String, action: () -> Unit) = TextView(this).apply {
        text = value; textSize = 14f; setTextColor(accent); gravity = Gravity.CENTER
        setPadding(dp(10), dp(10), dp(10), dp(10)); setOnClickListener { action() }
    }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun current() = stack.lastOrNull()

    private fun render() {
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(bg)
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        val bar = row()
        bar.addView(button("☰") { mainMenu() })
        bar.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(text("MArchix", 23f, ink, true)); addView(text("POWERFUL INSIDE · CLEAN OUTSIDE", 9f, muted, true)) }, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(button("＋") { createMenu() })
        bar.addView(button("⋮") { mainMenu() })
        page.addView(bar)
        val path = row()
        path.addView(button("‹") { goUp() })
        path.addView(text(current()?.name ?: "File manager", 14f, muted).apply { maxLines = 1 },
            LinearLayout.LayoutParams(0, -2, 1f))
        path.addView(button("↻") { refresh() })
        page.addView(path)
        search = EditText(this).apply {
            hint = "⌕  Search files and folders"; setSingleLine(true); textSize = 14f
            setPadding(dp(14), dp(5), dp(14), dp(5)); background = rounded(Color.WHITE, Color.rgb(225, 232, 237), 14)
            setText(query)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { query = s?.toString().orEmpty(); renderItems() }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        page.addView(search, LinearLayout.LayoutParams(-1, dp(46)))
        selectionLabel = text("", 12f, muted)
        page.addView(selectionLabel)
        val scroll = ScrollView(this)
        listing = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listing)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val actions = row()
        actions.addView(button("Copy") { copySelected(false) })
        actions.addView(button("Cut") { copySelected(true) })
        actions.addView(button("Paste") { paste() })
        actions.addView(button("Select all") { selectAll() })
        page.addView(actions)
        setContentView(page)
        renderItems()
    }

    private fun renderItems() {
        if (!::listing.isInitialized) return
        listing.removeAllViews()
        val folder = current()
        if (folder == null) {
            listing.addView(text("Your files, organised.", 23f, ink, true).apply { setPadding(0, dp(28), 0, dp(8)) })
            listing.addView(text("Choose a storage location to unlock file management.", 14f, muted))
            listing.addView(button("Grant access to all files  →") { requestAllFilesAccess() })
            listing.addView(button("Choose a folder instead") { chooseFolder() })
            listing.addView(text("All-files access is optional and must be enabled in Android Settings. It lets MArchix manage shared internal storage more broadly.", 12f, muted))
            return
        }
        val all = try { folder.listFiles().toList() } catch (_: Exception) { emptyList() }
        var files = all.filter { showHidden || !(it.name ?: "").startsWith(".") }
        if (query.isNotBlank()) files = files.filter { (it.name ?: "").contains(query, true) }
        files = when (sortMode) {
            1 -> files.sortedBy { (it.name ?: "").lowercase(Locale.ROOT) }
            2 -> files.sortedByDescending { it.lastModified() }
            3 -> files.sortedByDescending { it.length() }
            4 -> files.sortedBy { it.length() }
            else -> files.sortedWith(compareByDescending<DocumentFile> { it.isDirectory }.thenBy { (it.name ?: "").lowercase(Locale.ROOT) })
        }
        selectionLabel.text = if (selected.isEmpty()) "${files.size} items  •  ${if (gridMode) "Grid" else "List"}" else "${selected.size} selected"
        if (files.isEmpty()) listing.addView(text(if (query.isEmpty()) "This folder is empty" else "No matching files", 15f, muted).apply { setPadding(dp(8), dp(30), 0, 0) })
        files.forEach { file ->
            val key = file.uri.toString()
            val chosen = selected.containsKey(key)
            val item = row().apply {
                setPadding(dp(10), dp(9), dp(8), dp(9))
                background = rounded(if (chosen) Color.rgb(229, 244, 252) else Color.WHITE, if (chosen) accent else Color.rgb(232, 237, 241), 14)
                setOnClickListener {
                    if (selected.isNotEmpty()) toggleSelection(file)
                    else if (file.isDirectory) { stack.add(file); query = ""; render() } else openFile(file)
                }
                setOnLongClickListener { toggleSelection(file); true }
            }
            item.addView(text(if (chosen) "✓" else if (file.isDirectory) "📁" else iconFor(file), 21f, accent).apply { gravity = Gravity.CENTER })
            val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
            details.addView(text(file.name ?: "Unnamed", 14f, ink, true).apply { maxLines = 2 })
            val meta = if (file.isDirectory) "Folder  •  ${childCount(file)} items" else "${sizeText(file.length())}  •  ${file.type ?: "File"}"
            details.addView(text(meta, 11f, muted).apply { maxLines = 1 })
            item.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(button("⋮") { fileMenu(file) })
            listing.addView(item, LinearLayout.LayoutParams(-1, dp(68)).apply { bottomMargin = dp(7) })
        }
    }

    private fun iconFor(file: DocumentFile): String = when (file.type?.substringBefore("/") ) {
        "image" -> "🖼"; "video" -> "🎬"; "audio" -> "♫"; "text" -> "📄"; else -> "📄"
    }
    private fun childCount(file: DocumentFile) = try { file.listFiles().size } catch (_: Exception) { 0 }
    private fun sizeText(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1048576 -> String.format(Locale.US, "%.1f KB", bytes / 1024f)
        bytes < 1073741824 -> String.format(Locale.US, "%.1f MB", bytes / 1048576f)
        else -> String.format(Locale.US, "%.2f GB", bytes / 1073741824f)
    }

    private fun chooseFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, 41)
    }
    @Deprecated("SAF callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 41 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            contentResolver.takePersistableUriPermission(uri, flags)
            root = DocumentFile.fromTreeUri(this, uri)
            stack.clear(); root?.let { stack.add(it) }
            prefs.edit().putString("root_uri", uri.toString()).apply()
            selected.clear(); query = ""; render()
        }
    }

    private fun goUp() {
        if (selected.isNotEmpty()) { selected.clear(); renderItems(); return }
        if (stack.size > 1) { stack.removeAt(stack.lastIndex); query = ""; render() }
        else showHome()
    }
    private fun showHome() { stack.clear(); render() }
    @Deprecated("Back navigation")
    override fun onBackPressed() {
        if (selected.isNotEmpty()) { selected.clear(); renderItems() }
        else if (query.isNotEmpty()) { query = ""; search.setText(""); }
        else if (stack.size > 1) { stack.removeAt(stack.lastIndex); render() }
        else super.onBackPressed()
    }
    private fun refresh() { renderItems(); Toast.makeText(this, "Refreshed", Toast.LENGTH_SHORT).show() }

    private fun mainMenu() {
        val options = arrayOf("Manage all files access", "Choose storage folder", "Sort by", "Show hidden files: ${if (showHidden) "ON" else "OFF"}",
            "Switch to ${if (gridMode) "list" else "grid"} view", "Create", "Settings", "About")
        AlertDialog.Builder(this).setTitle("MArchix").setItems(options) { _, which ->
            when (which) {
                0 -> requestAllFilesAccess()
                1 -> chooseFolder()
                2 -> sortMenu()
                3 -> { showHidden = !showHidden; renderItems() }
                4 -> { gridMode = !gridMode; renderItems() }
                5 -> createMenu()
                6 -> settings()
                7 -> AlertDialog.Builder(this).setTitle("MArchix").setMessage("MArchix 0.2\nNative Android file manager\nPowerful inside. Clean outside.").setPositiveButton("OK", null).show()
            }
        }.show()
    }
    private fun sortMenu() {
        AlertDialog.Builder(this).setTitle("Sort files").setSingleChoiceItems(arrayOf("Folders first, name", "Name A–Z", "Modified (newest)", "Size (largest)", "Size (smallest)"), sortMode) { d, which ->
            sortMode = which; d.dismiss(); renderItems()
        }.setNegativeButton("Cancel", null).show()
    }
    private fun settings() {
        AlertDialog.Builder(this).setTitle("Settings").setItems(arrayOf("Manage all files access", "Show hidden files", "Default sorting", "Grid / list view", "Change storage folder")) { _, which ->
            when (which) { 0 -> requestAllFilesAccess(); 1 -> { showHidden = !showHidden; renderItems() }; 2 -> { sortMode = 0; renderItems() }; 3 -> { gridMode = !gridMode; renderItems() }; 4 -> chooseFolder() }
        }.show()
    }
    private fun createMenu() {
        AlertDialog.Builder(this).setTitle("Create new").setItems(arrayOf("Folder", "Text file", "ZIP archive from selection")) { _, which ->
            when (which) { 0 -> createFolder(); 1 -> createTextFile(); 2 -> createZipSelected() }
        }.show()
    }
    private fun createFolder() = askName("New folder name") { name ->
        val parent = current() ?: return@askName
        if (parent.createDirectory(name) == null) toast("Could not create folder") else renderItems()
    }
    private fun createTextFile() = askName("File name (example.txt)") { name ->
        val parent = current() ?: return@askName
        if (parent.createFile("text/plain", name) == null) toast("Could not create file") else renderItems()
    }
    private fun askName(title: String, done: (String) -> Unit) {
        val input = EditText(this).apply { hint = title }
        AlertDialog.Builder(this).setTitle(title).setView(input).setNegativeButton("Cancel", null)
            .setPositiveButton("Create") { _, _ -> input.text.toString().trim().takeIf { it.isNotBlank() }?.let(done) }.show()
    }

    private fun fileMenu(file: DocumentFile) {
        val actions = mutableListOf("Open", "Select", "Rename", "Copy", "Cut", "Delete", "Share", "Details")
        if (file.name?.endsWith(".zip", true) == true) actions.add(6, "Extract here")
        AlertDialog.Builder(this).setTitle(file.name).setItems(actions.toTypedArray()) { _, which ->
            when (actions[which]) {
                "Open" -> if (file.isDirectory) { stack.add(file); render() } else openFile(file)
                "Select" -> toggleSelection(file)
                "Rename" -> rename(file)
                "Copy" -> { clipboard = listOf(file); cutMode = false; toast("Copied. Navigate to a folder and tap Paste.") }
                "Cut" -> { clipboard = listOf(file); cutMode = true; toast("Ready to move. Navigate to a folder and tap Paste.") }
                "Delete" -> confirmDelete(listOf(file))
                "Share" -> share(file)
                "Details" -> details(file)
                "Extract here" -> extractZip(file, current()!!)
            }
        }.show()
    }
    private fun toggleSelection(file: DocumentFile) {
        val key = file.uri.toString()
        if (selected.containsKey(key)) selected.remove(key) else selected[key] = file
        renderItems()
    }
    private fun selectAll() {
        val folder = current() ?: return
        folder.listFiles().filter { showHidden || !(it.name ?: "").startsWith(".") }.forEach { selected[it.uri.toString()] = it }
        renderItems()
    }
    private fun selectedFiles() = selected.values.toList()
    private fun clearSelection() { selected.clear(); renderItems() }
    private fun copySelected(cut: Boolean) {
        if (selected.isEmpty()) { toast("Long-press files to select them first"); return }
        clipboard = selectedFiles(); cutMode = cut
        toast(if (cut) "Selected items ready to move" else "Selected items copied")
        clearSelection()
    }
    private fun paste() {
        val target = current() ?: return
        if (clipboard.isEmpty()) { toast("Clipboard is empty"); return }
        var ok = 0
        clipboard.forEach { src ->
            try {
                val destName = uniqueName(target, src.name ?: "Item")
                if (copyTree(src, target, destName)) {
                    ok++
                    if (cutMode) deleteTree(src)
                }
            } catch (_: Exception) {}
        }
        clipboard = emptyList(); cutMode = false; renderItems(); toast("$ok item(s) pasted")
    }
    private fun uniqueName(parent: DocumentFile, name: String): String {
        if (parent.findFile(name) == null) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (parent.findFile("$base ($i)$ext") != null) i++
        return "$base ($i)$ext"
    }
    private fun copyTree(source: DocumentFile, destination: DocumentFile, name: String): Boolean {
        if (source.isDirectory) {
            val dir = destination.createDirectory(name) ?: return false
            source.listFiles().forEach { child -> copyTree(child, dir, child.name ?: "Item") }
            return true
        }
        val target = destination.createFile(source.type ?: "application/octet-stream", name) ?: return false
        openInput(source).use { input ->
            openOutput(target).use { output ->
                if (input == null || output == null) return false
                input.copyTo(output)
            }
        }
        return true
    }
    private fun deleteTree(file: DocumentFile) {
        if (file.isDirectory) file.listFiles().forEach { deleteTree(it) }
        file.delete()
    }
    private fun rename(file: DocumentFile) {
        val input = EditText(this).apply { setText(file.name ?: "") }
        AlertDialog.Builder(this).setTitle("Rename").setView(input).setNegativeButton("Cancel", null)
            .setPositiveButton("Rename") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotBlank() && file.renameTo(name)) renderItems() else toast("Rename failed")
            }.show()
    }
    private fun confirmDelete(files: List<DocumentFile>) {
        AlertDialog.Builder(this).setTitle("Delete ${files.size} item(s)?")
            .setMessage("This permanently deletes the selected items.")
            .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ ->
                files.forEach { deleteTree(it) }; selected.clear(); renderItems()
            }.show()
    }
    private fun share(file: DocumentFile) {
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = file.type ?: "*/*"; putExtra(Intent.EXTRA_STREAM, file.uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "Share file"))
        } catch (_: Exception) { toast("Unable to share this item") }
    }
    private fun details(file: DocumentFile) {
        val message = "Name: ${file.name}\nType: ${file.type ?: "Folder"}\nSize: ${sizeText(file.length())}\nModified: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(file.lastModified()))}\nLocation: ${file.uri}"
        AlertDialog.Builder(this).setTitle("Details").setMessage(message).setPositiveButton("OK", null).show()
    }
    private fun openInput(file: DocumentFile): java.io.InputStream? =
        if (file.uri.scheme == "file") FileInputStream(File(file.uri.path!!))
        else contentResolver.openInputStream(file.uri)

    private fun openOutput(file: DocumentFile): java.io.OutputStream? =
        if (file.uri.scheme == "file") FileOutputStream(File(file.uri.path!!))
        else contentResolver.openOutputStream(file.uri)

    private fun extension(file: DocumentFile): String =
        (file.name ?: "").substringAfterLast('.', "").lowercase(Locale.ROOT)

    private fun openFile(file: DocumentFile) {
        when (extension(file)) {
            "txt", "md", "log", "json", "xml", "csv", "html", "htm", "kt", "java", "js", "css", "yaml", "yml", "ini", "conf", "sh", "py" -> previewText(file)
            "png", "jpg", "jpeg", "webp", "gif", "bmp" -> previewImage(file)
            "zip" -> browseZip(file)
            else -> openWithExternalApp(file)
        }
    }

    private fun previewText(file: DocumentFile) {
        try {
            val content = openInput(file)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: throw Exception("Cannot read this file")
            val body = TextView(this).apply {
                text = content; textSize = 13f; setTextColor(ink)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                setTextIsSelectable(true); typeface = android.graphics.Typeface.MONOSPACE
            }
            val scroll = ScrollView(this).apply { addView(body) }
            AlertDialog.Builder(this).setTitle(file.name ?: "Text file")
                .setView(scroll).setPositiveButton("Close", null)
                .setNeutralButton("Share") { _, _ -> share(file) }.show()
        } catch (e: Exception) { toast("Cannot preview text: ${e.message}") }
    }

    private fun previewImage(file: DocumentFile) {
        try {
            val bitmap = openInput(file)?.use { BitmapFactory.decodeStream(it) }
                ?: throw Exception("Unsupported or damaged image")
            val image = ImageView(this).apply {
                setImageBitmap(bitmap); adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(Color.BLACK)
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            val dialog = AlertDialog.Builder(this).setTitle(file.name ?: "Image")
                .setView(image).setPositiveButton("Close", null)
                .setNeutralButton("Share") { _, _ -> share(file) }.create()
            dialog.window?.setBackgroundDrawableResource(android.R.color.black)
            dialog.show()
            dialog.window?.setLayout(
                (resources.displayMetrics.widthPixels * 0.94f).toInt(),
                (resources.displayMetrics.heightPixels * 0.78f).toInt()
            )
        } catch (e: Exception) { toast("Cannot display image: ${e.message}") }
    }

    private fun browseZip(file: DocumentFile) {
        try {
            val names = mutableListOf<String>()
            ZipInputStream(BufferedInputStream(openInput(file) ?: throw Exception("Cannot read archive"))).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    names.add((if (entry.isDirectory) "📁  " else "📄  ") + entry.name)
                    zip.closeEntry(); entry = zip.nextEntry
                }
            }
            val listing = if (names.isEmpty()) "This archive is empty." else names.joinToString("\\n")
            AlertDialog.Builder(this).setTitle(file.name ?: "ZIP archive")
                .setMessage(listing)
                .setPositiveButton("Close", null)
                .setNeutralButton("Extract here") { _, _ -> extractZip(file, current() ?: return@setNeutralButton) }
                .show()
        } catch (e: Exception) { toast("Cannot read ZIP: ${e.message}") }
    }

    private fun openWithExternalApp(file: DocumentFile) {
        try {
            if (file.uri.scheme == "file") {
                val path = file.uri.path ?: throw Exception("Missing file path")
                val contentUri = androidx.core.content.FileProvider.getUriForFile(
                    this, "$packageName.fileprovider", File(path)
                )
                startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, file.type ?: mimeForExtension(extension(file)))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            } else {
                startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(file.uri, file.type ?: mimeForExtension(extension(file)))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }
        } catch (_: Exception) { toast("No compatible app found for this file type") }
    }

    private fun mimeForExtension(ext: String): String = when (ext) {
        "pdf" -> "application/pdf"
        "apk" -> "application/vnd.android.package-archive"
        "mp3" -> "audio/mpeg"
        "mp4" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "doc" -> "application/msword"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        else -> "*/*"
    }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun createZipSelected() {
        val files = selectedFiles()
        if (files.isEmpty()) { toast("Select files or folders first"); return }
        askName("Archive name (example.zip)") { raw ->
            val name = if (raw.endsWith(".zip", true)) raw else "$raw.zip"
            val parent = current() ?: return@askName
            val target = parent.createFile("application/zip", uniqueName(parent, name))
            if (target == null) { toast("Could not create archive"); return@askName }
            try {
                openOutput(target).use { stream ->
                    if (stream == null) throw Exception("No output stream")
                    ZipOutputStream(BufferedOutputStream(stream)).use { zip ->
                        files.forEach { addToZip(zip, it, it.name ?: "Item", target.uri) }
                    }
                }
                selected.clear(); renderItems(); toast("ZIP archive created")
            } catch (e: Exception) { target.delete(); toast("Archive failed: ${e.message}") }
        }
    }
    private fun addToZip(zip: ZipOutputStream, file: DocumentFile, path: String, archiveUri: Uri) {
        if (file.uri == archiveUri) return
        if (file.isDirectory) {
            val dirPath = if (path.endsWith("/")) path else "$path/"
            zip.putNextEntry(ZipEntry(dirPath)); zip.closeEntry()
            file.listFiles().forEach { addToZip(zip, it, dirPath + (it.name ?: "Item"), archiveUri) }
        } else {
            zip.putNextEntry(ZipEntry(path))
            contentResolver.openInputStream(file.uri).use { input -> if (input != null) input.copyTo(zip) }
            zip.closeEntry()
        }
    }
    private fun extractZip(archive: DocumentFile, destination: DocumentFile) {
        try {
            openInput(archive).use { raw ->
                if (raw == null) throw Exception("Cannot read archive")
                ZipInputStream(BufferedInputStream(raw)).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val clean = entry.name.replace('\\', '/')
                        val parts = clean.split('/').filter { it.isNotBlank() && it != "." }
                        if (parts.isNotEmpty() && parts.none { it == ".." }) {
                            var parent = destination
                            parts.dropLast(1).forEach { part -> parent = parent.findFile(part) ?: parent.createDirectory(part) ?: parent }
                            val leaf = parts.last()
                            if (entry.isDirectory || clean.endsWith("/")) parent.createDirectory(leaf)
                            else {
                                val outFile = parent.createFile("application/octet-stream", uniqueName(parent, leaf))
                                if (outFile != null) openOutput(outFile).use { out -> if (out != null) zip.copyTo(out) }
                            }
                        }
                        zip.closeEntry(); entry = zip.nextEntry
                    }
                }
            }
            renderItems(); toast("Archive extracted")
        } catch (e: Exception) { toast("Could not extract ZIP: ${e.message}") }
    }
}
