package dev.mahim.marchix

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.StatFs
import android.graphics.BitmapFactory
import android.view.WindowManager
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.webkit.MimeTypeMap
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.provider.DocumentsContract
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.widget.*
import androidx.documentfile.provider.DocumentFile
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.util.Locale
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class MainActivity : ComponentActivity() {
    companion object {
        private const val PREF_ANDROID_DATA_URI = "android_data_tree_uri"
        private const val PREF_ANDROID_OBB_URI = "android_obb_tree_uri"
    }
    private val accent = Color.rgb(33, 126, 210)
    private val bg = Color.rgb(247, 249, 252)
    private val ink = Color.rgb(31, 41, 55)
    private val muted = Color.rgb(103, 115, 130)
    private val paleBlue = Color.rgb(232, 242, 252)
    private val glass = Color.rgb(255, 255, 255)
    private val prefs by lazy { getSharedPreferences("marchix", MODE_PRIVATE) }
    private var root: DocumentFile? = null
    private val stack = mutableListOf<DocumentFile>()
    private val secondaryStack = mutableListOf<DocumentFile>()
    private var activePanel = 0
    private val selected = linkedMapOf<String, DocumentFile>()
    private var clipboard = listOf<DocumentFile>()
    private var cutMode = false
    private var showHidden = false
    private var gridMode = false
    private var sortMode = 0
    private var animationsEnabled = true
    private var query = ""
    private lateinit var page: LinearLayout
    private lateinit var listing: LinearLayout
    private lateinit var search: EditText
    private lateinit var selectionLabel: TextView
    private lateinit var androidFolderPickerLauncher: ActivityResultLauncher<Intent>
    private var pendingAndroidFolderKey: String? = null
    private var viewerOpen = false
    private var listingRequestId = 0
    private var apkToolkitOpen = false
    private var apkToolkitScreen: ApkToolkitScreen? = null
    private var mainFab: TextView? = null
    private var createMenuOverlay: FrameLayout? = null
    private var createMenuFab: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidFolderPickerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val key = pendingAndroidFolderKey
            pendingAndroidFolderKey = null
            if (result.resultCode != Activity.RESULT_OK || key == null) return@registerForActivityResult
            val returnedIntent = result.data
            val treeUri = returnedIntent?.data
            if (treeUri == null) {
                toast("The folder picker did not return a folder")
                return@registerForActivityResult
            }
            val folderName = if (key == PREF_ANDROID_DATA_URI) "data" else "obb"
            val expectedId = "primary:Android/$folderName"
            try {
                val selectedId = DocumentsContract.getTreeDocumentId(treeUri)
                if (!selectedId.equals(expectedId, ignoreCase = true)) {
                    toast("Please select the Android/$folderName folder itself")
                    return@registerForActivityResult
                }
                val requestedFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                val grantedFlags = returnedIntent.flags and requestedFlags
                if ((grantedFlags and Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
                    toast("Android did not grant read access")
                    return@registerForActivityResult
                }
                contentResolver.takePersistableUriPermission(treeUri, grantedFlags)
                prefs.edit().putString(key, treeUri.toString()).apply()
                val folder = DocumentFile.fromTreeUri(this, treeUri)
                if (folder == null || !folder.exists()) {
                    prefs.edit().remove(key).apply()
                    toast("Android granted access, but MArchix could not open the folder")
                    return@registerForActivityResult
                }
                root = folder
                resetPanels(folder)
                selected.clear()
                query = ""
                toast("Android/$folderName opened")
                render()
            } catch (_: SecurityException) {
                toast("Could not keep permission for this folder")
            } catch (_: Exception) {
                toast("Could not save or open this folder")
            }
        }
        animationsEnabled = prefs.getBoolean("animations", true)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        val saved = prefs.getString("root_uri", null)
        if (saved != null) try {
            val uri = Uri.parse(saved)
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            root = DocumentFile.fromTreeUri(this, uri)
            resetPanels(null)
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
        resetPanels(null)
        prefs.edit().remove("root_uri").apply()
    }

    private fun navigateToAddress(rawAddress: String) {
        val value = rawAddress.trim()
        if (value.isBlank()) { toast("Enter a folder path"); return }
        if (value.startsWith("content://")) {
            toast("Use the Android folder picker for content:// locations")
            return
        }
        try {
            val target = File(value).canonicalFile
            // Allow device root; resolver provides direct or virtual entries.
            if (!target.exists()) { toast("Path does not exist"); return }
            if (target.path == "/storage/emulated/0/Android/data") {
                openAndroidPrivateFolder("data")
                return
            }
            if (target.path == "/storage/emulated/0/Android/obb") {
                openAndroidPrivateFolder("obb")
                return
            }
            val document = DocumentFile.fromFile(target)
            if (document.isDirectory) {
                root = document
                resetPanels(document)
                selected.clear()
                query = ""
                render()
            } else {
                val parent = target.parentFile
                if (parent != null && parent.isDirectory) {
                    root = DocumentFile.fromFile(parent)
                    resetPanels(root!!)
                    render()
                    openFile(document)
                } else toast("Cannot open this file location")
            }
        } catch (_: Exception) {
            toast("Invalid or inaccessible path")
        }
    }

    private fun openDirectory(file: DocumentFile) {
        val path = try { File(file.uri.path ?: "").canonicalPath } catch (_: Exception) { "" }
        when {
            path == "/storage/emulated/0/Android/data" -> {
                openAndroidPrivateFolder("data")
                return
            }
            path == "/storage/emulated/0/Android/obb" -> {
                openAndroidPrivateFolder("obb")
                return
            }
        }
        activeStack().add(file)
        query = ""
        render()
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
    private inner class PanelSwipeScrollView(context: Context) : ScrollView(context) {
        private var startX = 0f
        private var startY = 0f
        private var horizontalSwipe = false

        override fun onInterceptTouchEvent(event: android.view.MotionEvent): Boolean {
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    horizontalSwipe = false
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - startX
                    val dy = event.y - startY
                    if (kotlin.math.abs(dx) > dp(72) && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.25f) {
                        horizontalSwipe = true
                        return true
                    }
                }
            }
            return super.onInterceptTouchEvent(event)
        }

        override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
            if (event.actionMasked == android.view.MotionEvent.ACTION_UP && horizontalSwipe) {
                val dx = event.x - startX
                horizontalSwipe = false
                switchPanel(if (dx < 0f) 1 else 0)
                return true
            }
            if (event.actionMasked == android.view.MotionEvent.ACTION_CANCEL) horizontalSwipe = false
            return super.onTouchEvent(event)
        }
    }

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
    private fun activeStack(): MutableList<DocumentFile> = if (activePanel == 0) stack else secondaryStack

    private fun resetPanels(folder: DocumentFile?) {
        stack.clear()
        secondaryStack.clear()
        if (folder != null) { stack.add(folder); secondaryStack.add(folder) }
        activePanel = 0
    }

    private fun switchPanel(target: Int) {
        if (target !in 0..1 || target == activePanel) return
        if (secondaryStack.isEmpty()) secondaryStack.addAll(stack)
        activePanel = target
        selected.clear()
        query = ""
        render()
    }

    private fun current() = activeStack().lastOrNull()

    private fun render() {
        if (current() == null) renderHome() else renderBrowser()
    }

    private fun renderHome() {
        val frame = FrameLayout(this)
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(20))
            setBackgroundColor(Color.WHITE)
        }

        // Plain Android-style app bar: no hero card, gradients or decorative tiles.
        val header = row().apply {
            minimumHeight = dp(56)
            setPadding(dp(2), 0, 0, 0)
        }
        header.addView(ImageView(this).apply { setImageResource(R.drawable.icon); scaleType = ImageView.ScaleType.FIT_CENTER }, LinearLayout.LayoutParams(dp(38), dp(38)))
        header.addView(text("MArchix", 20f, ink, true), LinearLayout.LayoutParams(0, -2, 1f).apply {
            leftMargin = dp(10)
        })
        header.addView(iconButton("more") { mainMenu() })
        page.addView(header)
        page.addView(View(this).apply { setBackgroundColor(Color.rgb(232, 235, 239)) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { bottomMargin = dp(20) })

        page.addView(text("Storage", 16f, ink, true).apply {
            setPadding(dp(2), 0, 0, dp(10))
        })
        val drives = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        drives.addView(storageTile("Internal storage", Environment.getExternalStorageDirectory(), false) {
            if (hasAllFilesAccess()) useAllFilesRoot() else if (root == null) requestAllFilesAccess()
            resetPanels(root)
            render()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        removableStorageRoots().forEachIndexed { index, drive ->
            drives.addView(storageTile(if (index == 0) "SD card" else "USB drive", drive, true) {
                openStorageVolume(drive)
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        page.addView(drives)

        page.addView(text("Quick access", 16f, ink, true).apply {
            setPadding(dp(2), dp(24), 0, dp(8))
        })
        val downloads = row().apply {
            minimumHeight = dp(58)
            setPadding(dp(4), dp(8), dp(4), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { openHomeFolder("Download") }
        }
        downloads.addView(FileTypeIconView(this, kindOverride = "download"), LinearLayout.LayoutParams(dp(34), dp(34)))
        downloads.addView(text("Downloads", 15f, ink).apply {
            setPadding(dp(14), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        downloads.addView(IconView("back", muted).apply { rotation = 180f },
            LinearLayout.LayoutParams(dp(20), dp(20)))
        page.addView(downloads)
        page.addView(text("Browse folders", 16f, ink, true).apply {
            setPadding(dp(2), dp(16), 0, dp(5))
        })
        val folderShortcuts = row().apply { gravity = Gravity.CENTER_VERTICAL }
        listOf("Documents", "Pictures", "Music", "Movies").forEach { folderName ->
            val shortcut = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(dp(3), dp(7), dp(3), dp(7))
                isClickable = true; isFocusable = true
                setOnClickListener { openHomeFolder(folderName) }
            }
            val kind = when(folderName) { "Pictures" -> "image"; "Music" -> "audio"; "Movies" -> "video"; else -> "document" }
            shortcut.addView(FileTypeIconView(this, kindOverride = kind), LinearLayout.LayoutParams(dp(30), dp(30)))
            shortcut.addView(text(folderName, 10f, ink, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0) })
            folderShortcuts.addView(shortcut, LinearLayout.LayoutParams(0, -2, 1f))
        }
        page.addView(folderShortcuts)
        val pinnedUris = prefs.getStringSet("pinned_quick_access", emptySet()).orEmpty().toList()
        pinnedUris.forEach { raw ->
            val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return@forEach
            val pinned = runCatching {
                if (uri.scheme == "file") DocumentFile.fromFile(File(uri.path ?: "")) else DocumentFile.fromSingleUri(this, uri)
            }.getOrNull() ?: return@forEach
            if (!pinned.exists()) return@forEach
            val item = row().apply {
                minimumHeight = dp(50); setPadding(dp(4), dp(5), dp(4), dp(5))
                isClickable = true; isFocusable = true
                setOnClickListener { if (pinned.isDirectory) { resetPanels(root); activeStack().add(pinned); render() } else openFile(pinned) }
            }
            item.addView(FileTypeIconView(this, extension(pinned), pinned.isDirectory), LinearLayout.LayoutParams(dp(30), dp(30)))
            item.addView(text(pinned.name ?: "Pinned item", 14f, ink).apply { setPadding(dp(12), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(iconButton("more") {
                val next = prefs.getStringSet("pinned_quick_access", emptySet()).orEmpty().toMutableSet()
                next.remove(raw); prefs.edit().putStringSet("pinned_quick_access", next).apply(); renderHome()
            })
            page.addView(item)
        }
        page.addView(text("Tools", 16f, ink, true).apply { setPadding(dp(2), dp(20), 0, dp(8)) })
        val tools = row()
        fun homeTool(label: String, kind: String, action: () -> Unit) {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(dp(4), dp(8), dp(4), dp(8))
                isClickable = true; isFocusable = true
                setOnClickListener { action() }
            }
            tile.addView(FileTypeIconView(this, kindOverride = kind), LinearLayout.LayoutParams(dp(38), dp(38)))
            tile.addView(text(label, 11f, ink, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(5), 0, 0) })
            tools.addView(tile, LinearLayout.LayoutParams(0, -2, 1f))
        }
        homeTool("Cleanup", "storage") { openStorageCleanup() }
        homeTool("APK Toolkit", "apk") { launchApkToolkit(null) }
        homeTool("Media", "video") { startActivity(Intent(this, Module4Activity::class.java)) }
        page.addView(tools)
        page.addView(View(this).apply { setBackgroundColor(Color.rgb(235, 238, 242)) },
            LinearLayout.LayoutParams(-1, dp(1)))

        val scroll = ScrollView(this).apply {
            clipToPadding = false
            isFillViewport = true
            addView(page)
        }
        frame.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        setContentView(frame)
        window.statusBarColor = Color.WHITE
        window.navigationBarColor = Color.WHITE
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }

    private fun applyGlassInsets(root: View) {
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun openStorageCleanup() {
        setContentView(StorageCleanerScreen(this) { render() }.createView())
    }

    private fun removableStorageRoots(): List<File> {
        if (Build.VERSION.SDK_INT < 21) return emptyList()
        return getExternalFilesDirs(null).orEmpty().filterNotNull().mapNotNull { appDir ->
            try {
                if (!Environment.isExternalStorageRemovable(appDir)) return@mapNotNull null
                var volume: File? = appDir
                repeat(4) { volume = volume?.parentFile }
                volume?.takeIf { it.exists() && it.canRead() }
            } catch (_: Exception) { null }
        }.distinctBy { it.absolutePath }
    }

    private fun openStorageVolume(volume: File) {
        if (!hasAllFilesAccess()) { requestAllFilesAccess(); return }
        root = DocumentFile.fromFile(volume)
        resetPanels(root!!); query=""; render()
    }

    private fun storageTile(label: String, volume: File, removable: Boolean, action: () -> Unit): View {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(12), dp(4), dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        item.addView(FileTypeIconView(this, kindOverride = "storage"),
            LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(14) })
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        info.addView(text(label, 15f, ink, true))
        try {
            val stats = StatFs(volume.path)
            val total = stats.totalBytes.coerceAtLeast(1L)
            val free = stats.availableBytes.coerceAtLeast(0L)
            val used = (total - free).coerceAtLeast(0L)
            val percent = ((used * 100L) / total).toInt().coerceIn(0, 100)
            info.addView(text("$percent% used • ${sizeText(free)} free", 12f, muted))
            info.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = percent
                progressTintList = android.content.res.ColorStateList.valueOf(accent)
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(230, 233, 237))
            }, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(7) })
        } catch (_: Exception) {
            info.addView(text(if (removable) "Removable storage" else "Shared internal storage", 12f, muted))
        }
        item.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        item.addView(IconView("back", muted).apply { rotation = 180f },
            LinearLayout.LayoutParams(dp(18), dp(18)))
        return item
    }
    private fun iconButton(kind: String, action: () -> Unit): View = FrameLayout(this).apply {
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
        addView(IconView(kind, ink), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        setPadding(dp(10), dp(10), dp(10), dp(10))
    }

    private fun homeShortcut(iconName: String, label: String, color: Int, action: () -> Unit): View {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(10), dp(5), dp(8))
            background = getDrawable(R.drawable.bg_glass_card_elevated)
            isClickable = true
            isFocusable = true
            installGlassPressScale()
            setOnClickListener { action() }
        }
        tile.addView(FileTypeIconView(this@MainActivity, kindOverride = iconName),
            LinearLayout.LayoutParams(dp(44), dp(44)))
        tile.addView(text(label, 11f, ink, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(0, dp(7), 0, 0)
        })
        return tile
    }

    private fun iconKind(file: DocumentFile): String = when (extension(file)) {
        "png","jpg","jpeg","webp","gif","bmp" -> "image"
        "mp3","wav","ogg","m4a","flac" -> "audio"
        "mp4","mkv","webm","avi","mov" -> "video"
        "zip","rar","7z","tar","gz" -> "archive"
        "apk" -> "apps"
        "pdf" -> "pdf"
        "txt","md","log","json","xml","csv","html","htm","kt","java","js","css" -> "document"
        else -> "file"
    }

    private inner class IconView(private val kind: String, private val tint: Int) : View(this@MainActivity) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint; style = Paint.Style.STROKE; strokeWidth = 2.3f * resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val side = minOf(width, height).toFloat()
            val scale = side / 40f
            canvas.save()
            canvas.translate((width-side)/2f, (height-side)/2f)
            canvas.scale(scale, scale)
            val fill = Paint(p).apply { style = Paint.Style.FILL }
            fun line(x1:Float,y1:Float,x2:Float,y2:Float) = canvas.drawLine(x1,y1,x2,y2,p)
            fun rect(l:Float,t:Float,r:Float,b:Float,rad:Float=3f) = canvas.drawRoundRect(l,t,r,b,rad,rad,p)
            when(kind) {
                "drive" -> { rect(3f,7f,37f,33f,4f); line(8f,13f,32f,13f); canvas.drawCircle(12f,27f,2f,fill); canvas.drawCircle(28f,27f,2f,fill) }
                "folder","storage" -> {
                    canvas.drawRoundRect(3f,10f,37f,33f,4f,4f,fill)
                    canvas.drawRoundRect(3f,7f,17f,14f,3f,3f,fill)
                    p.color = Color.argb(180,255,255,255); line(7f,15f,33f,15f)
                }
                "download" -> {
                    line(20f,4f,20f,25f); line(12f,17f,20f,25f); line(28f,17f,20f,25f)
                    line(7f,31f,33f,31f); line(7f,31f,7f,35f); line(33f,31f,33f,35f); line(7f,35f,33f,35f)
                }
                "apps" -> { rect(8f,4f,32f,36f,5f); line(13f,10f,27f,10f); line(17f,31f,23f,31f) }
                "image" -> { rect(4f,6f,36f,34f,4f); canvas.drawCircle(14f,15f,3f,p); canvas.drawLine(7f,29f,17f,20f,p); canvas.drawLine(17f,20f,23f,26f,p); canvas.drawLine(23f,26f,29f,18f,p) }
                "audio" -> { canvas.drawArc(8f,4f,32f,28f,180f,180f,false,p); line(8f,16f,8f,29f); line(32f,16f,32f,29f); line(8f,29f,14f,29f); line(26f,29f,32f,29f); line(20f,9f,20f,27f) }
                "video" -> { rect(4f,8f,36f,32f,4f); line(15f,14f,15f,26f); line(15f,14f,27f,20f); line(27f,20f,15f,26f) }
                "archive" -> { rect(5f,8f,35f,34f,3f); line(5f,13f,35f,13f); line(17f,18f,23f,18f); line(17f,23f,23f,23f) }
                "pdf","document" -> { canvas.drawRoundRect(9f,4f,31f,36f,3f,3f,p); line(14f,15f,26f,15f); line(14f,21f,26f,21f); line(14f,27f,23f,27f) }
                "selected" -> { line(7f,21f,16f,30f); line(16f,30f,34f,10f) }
                "sort" -> { line(6f,10f,34f,10f); line(6f,20f,27f,20f); line(6f,30f,19f,30f) }
                "eye" -> { canvas.drawOval(3f,10f,37f,30f,p); canvas.drawCircle(20f,20f,5f,p) }
                "settings" -> { canvas.drawCircle(20f,20f,7f,p); canvas.drawCircle(20f,20f,14f,p) }
                "info" -> { canvas.drawCircle(20f,20f,15f,p); line(20f,18f,20f,28f); canvas.drawCircle(20f,11f,1.5f,fill) }
                "exit" -> { rect(5f,5f,35f,35f,3f); line(8f,20f,29f,20f); line(22f,13f,29f,20f); line(22f,27f,29f,20f) }
                "back" -> { line(28f,20f,8f,20f); line(8f,20f,18f,10f); line(8f,20f,18f,30f) }
                "search" -> { canvas.drawCircle(17f,17f,10f,p); line(24f,24f,34f,34f) }
                "list" -> { for (y in listOf(10f,20f,30f)) { canvas.drawCircle(7f,y,1.5f,fill); line(14f,y,34f,y) } }
                "grid" -> { for (x in listOf(7f,22f)) for (y in listOf(7f,22f)) canvas.drawRoundRect(x,y,x+11f,y+11f,2f,2f,p) }
                "more" -> { for (y in listOf(8f,20f,32f)) canvas.drawCircle(20f,y,2.2f,fill) }
                else -> { canvas.drawRoundRect(9f,4f,31f,36f,3f,3f,p); line(14f,16f,26f,16f); line(14f,22f,26f,22f) }
            }
            canvas.restore()
        }
    }

    private fun openHomeFolder(name: String) {
        if (root == null) { requestAllFilesAccess(); return }
        val folder = currentRootFolder(name)
        if (folder == null) { toast("$name folder not found"); return }
        resetPanels(root)
        activeStack().add(folder)
        query = ""
        render()
    }

    private fun hasPersistedFolderPermission(key: String): Boolean {
        val uri = prefs.getString(key, null)?.let(Uri::parse) ?: return false
        return contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission
        }
    }

    private fun openAndroidPrivateFolder(folderName: String) {
        val key = if (folderName == "data") PREF_ANDROID_DATA_URI else PREF_ANDROID_OBB_URI
        val savedUri = prefs.getString(key, null)?.let(Uri::parse)
        if (savedUri != null) {
            try {
                val granted = contentResolver.persistedUriPermissions.any { it.uri == savedUri && it.isReadPermission }
                if (granted) {
                    val folder = DocumentFile.fromTreeUri(this, savedUri)
                    if (folder != null && folder.exists()) {
                        root = folder
                        resetPanels(folder)
                        query = ""
                        render()
                        return
                    }
                }
            } catch (_: Exception) { }
            prefs.edit().remove(key).apply()
        }
        requestAndroidFolderAccess(folderName)
    }

    private fun requestAndroidFolderAccess(folderName: String) {
        val documentId = if (folderName == "data") "primary:Android/data" else "primary:Android/obb"
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                putExtra(
                    DocumentsContract.EXTRA_INITIAL_URI,
                    DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents",
                        documentId
                    )
                )
            }
        }
        pendingAndroidFolderKey = if (folderName == "data") PREF_ANDROID_DATA_URI else PREF_ANDROID_OBB_URI
        try {
            androidFolderPickerLauncher.launch(intent)
        } catch (_: Exception) {
            pendingAndroidFolderKey = null
            toast("This device cannot open the system folder picker")
        }
    }

    private fun currentRootFolder(name: String): DocumentFile? = try {
        root?.findFile(name)?.takeIf { it.isDirectory }
    } catch (_: Exception) { null }

    private fun loadHomeCategorySizes(images: TextView, audio: TextView, videos: TextView) {
        val base = Environment.getExternalStorageDirectory()
        Thread {
            fun sizeOf(folderName: String): Long {
                val folder = File(base, folderName)
                if (!folder.exists()) return 0L
                var total = 0L
                try {
                    folder.walkTopDown().forEach { if (it.isFile) total += it.length() }
                } catch (_: Exception) {}
                return total
            }
            val imageBytes = sizeOf("DCIM") + sizeOf("Pictures")
            val audioBytes = sizeOf("Music") + sizeOf("Podcasts") + sizeOf("Recordings")
            val videoBytes = sizeOf("Movies")
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                images.text = "Images     ${sizeText(imageBytes)}"
                audio.text = "Audio       ${sizeText(audioBytes)}"
                videos.text = "Videos     ${sizeText(videoBytes)}"
            }
        }.start()
    }

    private inner class StorageRingView : View(this@MainActivity) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(7).toFloat()
            strokeCap = Paint.Cap.ROUND
        }
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val total: Long
            val free: Long
            try {
                val stat = StatFs(Environment.getExternalStorageDirectory().path)
                total = stat.totalBytes
                free = stat.availableBytes
            } catch (_: Exception) { return }
            val used = (total - free).coerceAtLeast(0L)
            val percent = if (total > 0) (used * 100 / total).toInt() else 0
            val cx = width / 2f
            val cy = height / 2f
            val radius = minOf(width, height) / 2f - dp(8)
            stroke.color = Color.argb(85, 255, 255, 255)
            canvas.drawCircle(cx, cy, radius, stroke)
            stroke.color = Color.WHITE
            canvas.drawArc(RectF(cx-radius, cy-radius, cx+radius, cy+radius), -90f, 360f * percent / 100f, false, stroke)
            label.textSize = dp(25).toFloat()
            canvas.drawText("$percent%", cx, cy - dp(3).toFloat(), label)
            label.textSize = dp(13).toFloat()
            canvas.drawText("Main storage", cx, cy + dp(20).toFloat(), label)
            label.textSize = dp(11).toFloat()
            canvas.drawText("${sizeText(used)} / ${sizeText(total)}", cx, cy + dp(40).toFloat(), label)
        }
    }

    private fun renderBrowser() {
        window.statusBarColor = Color.rgb(211, 231, 244)
        window.navigationBarColor = Color.WHITE
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        val frame = FrameLayout(this)
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(250, 250, 250))
        }
        val toolbar = row().apply {
            setPadding(dp(8), dp(5), dp(8), dp(5))
            background = getDrawable(R.drawable.bg_glass_panel)
        }
        toolbar.addView(iconButton("back") { goUp() })
        val address = EditText(this).apply {
            val currentFilePath = current()?.uri?.takeIf { it.scheme == "file" }?.path
            val displayPath = currentFilePath ?: current()?.uri?.toString() ?: Environment.getExternalStorageDirectory().absolutePath
            setText(if (selected.isEmpty()) displayPath else "${selected.size} selected")
            hint = "Enter folder path"
            textSize = 14f
            setTextColor(ink)
            setHintTextColor(muted)
            setSingleLine(true)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = getDrawable(R.drawable.bg_glass_pill)
            isFocusableInTouchMode = true
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO ||
                    actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                    navigateToAddress(text.toString())
                    true
                } else false
            }
        }
        toolbar.addView(address, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
            setMargins(dp(4), 0, dp(4), 0)
        })
        toolbar.addView(button("⌕") {
            search.visibility = if (search.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            if (search.visibility == View.VISIBLE) search.requestFocus()
        }.apply { textSize = 25f; setTextColor(ink) })
        toolbar.addView(iconButton(if (gridMode) "list" else "grid") { gridMode = !gridMode; renderItems() })
        toolbar.addView(iconButton("more") { browserMenu() })
        page.addView(toolbar)
        search = EditText(this).apply {
            hint = "Search files and folders"
            setSingleLine(true)
            textSize = 14f
            setPadding(dp(14), dp(4), dp(14), dp(4))
            background = getDrawable(R.drawable.bg_glass_pill)
            setText(query)
            visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { query = s?.toString().orEmpty(); renderItems() }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        page.addView(search, LinearLayout.LayoutParams(-1, dp(44)).apply {
            setMargins(dp(12), dp(8), dp(12), dp(4))
        })
        selectionLabel = text("", 11f, muted).apply { setPadding(dp(16), dp(4), dp(16), dp(4)) }
        page.addView(selectionLabel)
        val scroll = PanelSwipeScrollView(this)
        listing = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listing)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottom = row().apply {
            setPadding(dp(8), dp(5), dp(8), dp(5))
            background = getDrawable(R.drawable.bg_glass_panel)
        }
        bottom.visibility = if (selected.isEmpty()) View.GONE else View.VISIBLE
        bottom.addView(button("Copy") { copySelected(false) }, LinearLayout.LayoutParams(0, -2, 1f))
        bottom.addView(button("Cut") { copySelected(true) }, LinearLayout.LayoutParams(0, -2, 1f))
        bottom.addView(button("Paste") { paste() }, LinearLayout.LayoutParams(0, -2, 1f))
        bottom.addView(button("Select all") { selectAll() }, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(bottom)
        val panelSwitcher = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, dp(7))
            setBackgroundColor(Color.WHITE)
        }
        repeat(2) { panelIndex ->
            panelSwitcher.addView(TextView(this).apply {
                text = if (activePanel == panelIndex) "●" else "○"
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(if (activePanel == panelIndex) accent else Color.rgb(170, 180, 190))
                setPadding(dp(12), 0, dp(12), 0)
                contentDescription = if (panelIndex == 0) "Left file panel" else "Right file panel"
                setOnClickListener { switchPanel(panelIndex) }
            }, LinearLayout.LayoutParams(dp(42), dp(28)))
        }
        page.addView(panelSwitcher)
        frame.addView(page, FrameLayout.LayoutParams(-1, -1))
        val fab = TextView(this).apply {
            text = "+"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(accent, radius = 30)
            elevation = dp(5).toFloat()
            installGlassPressScale()
        }
        frame.addView(fab, FrameLayout.LayoutParams(dp(58), dp(58), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(18), dp(44))
        })
        mainFab = fab
        fab.setOnClickListener {
            if (clipboard.isNotEmpty()) paste() else showCreateMenu(frame, fab)
        }
        updateFabForClipboard()
        setContentView(frame)
        renderItems()
    }

    private fun renderItems() {
        if (!::listing.isInitialized) return
        listing.removeAllViews()
        val folder = current() ?: return
        val requestId = ++listingRequestId
        val requestedQuery = query
        val requestedSort = sortMode
        val includeHidden = showHidden
        selectionLabel.text = "Loading folder…"
        listing.addView(text("Loading files…", 14f, muted).apply {
            setPadding(dp(18), dp(28), dp(18), dp(18))
        })
        Thread {
            data class Entry(
                val document: DocumentFile,
                val name: String,
                val directory: Boolean,
                val length: Long,
                val modified: Long,
                val mime: String?,
                val childCount: Int
            )
            val entries = try {
                val docs: List<DocumentFile> = if (folder.uri.scheme == "file") {
                    SmartDirectoryResolver(this).list(folder.uri.path ?: "/").mapNotNull { e ->
                        try { DocumentFile.fromFile(File(e.path)) } catch (_: Exception) { null }
                    }
                } else folder.listFiles().toList()
                docs.mapNotNull { document ->
                    try {
                        val name = document.name ?: "Unnamed"
                        if (!includeHidden && name.startsWith(".")) return@mapNotNull null
                        if (requestedQuery.isNotBlank() && !name.contains(requestedQuery, true)) return@mapNotNull null
                        Entry(
                            document = document,
                            name = name,
                            directory = document.isDirectory,
                            length = if (document.isDirectory) 0L else document.length(),
                            modified = document.lastModified(),
                            mime = document.type,
                            childCount = if (document.isDirectory) runCatching { document.listFiles().size }.getOrDefault(0) else 0
                        )
                    } catch (_: Exception) { null }
                }.let { items ->
                    when (requestedSort) {
                        1 -> items.sortedBy { it.name.lowercase(Locale.ROOT) }
                        2 -> items.sortedByDescending { if (it.directory) 0L else it.modified }
                        3 -> items.sortedByDescending { if (it.directory) 0L else it.length }
                        4 -> items.sortedBy { if (it.directory) Long.MAX_VALUE else it.length }
                        else -> items.sortedWith(compareByDescending<Entry> { it.directory }
                            .thenBy { it.name.lowercase(Locale.ROOT) })
                    }
                }
            } catch (_: Exception) { emptyList() }
            runOnUiThread {
                if (isFinishing || requestId != listingRequestId || current()?.uri != folder.uri || !::listing.isInitialized) return@runOnUiThread
                listing.removeAllViews()
                selectionLabel.text = if (selected.isEmpty()) "${entries.size} items" else "${selected.size} selected"
                if (entries.isEmpty()) listing.addView(text(
                    if (requestedQuery.isNotEmpty()) "No matching files"
                    else "This folder is empty or access is restricted",
                    15f, muted
                ).apply { setPadding(dp(18), dp(32), 0, 0) })
                entries.forEach { entry ->
                    val file = entry.document
                    val key = file.uri.toString()
                    val chosen = selected.containsKey(key)
                    val item = row().apply {
                        setPadding(dp(12), dp(7), dp(10), dp(7))
                        setBackgroundColor(if (chosen) paleBlue else Color.WHITE)
                        setOnClickListener {
                            if (selected.isNotEmpty()) toggleSelection(file)
                            else if (entry.directory) openDirectory(file) else openFile(file)
                        }
                        val rowView = this
                         var pressRawX = 0f
                         var pressRawY = 0f
                         setOnLongClickListener {
                             val point = IntArray(2)
                             rowView.getLocationOnScreen(point)
                             val actions = fileContextEntries(file)
                             val anchorX = if (pressRawX > 0f) pressRawX.toInt() else point[0] + rowView.width / 2
                             val anchorY = if (pressRawY > 0f) pressRawY.toInt() else point[1] + rowView.height / 2
                             SpringGlassMenu(this@MainActivity, actions).show(anchorX, anchorY)
                             true
                         }
                         installGlassPressScale { x, y -> pressRawX = x; pressRawY = y }
                    }
                    val iconName = if (chosen) "selected" else if (entry.directory) "folder" else iconKind(file)
                    val iconTint = if (chosen) accent else if (entry.directory) Color.rgb(230, 166, 67) else Color.rgb(91, 139, 183)
                    if (chosen) {
                        item.addView(IconView("selected", accent), LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                            setMargins(dp(4), 0, dp(12), 0)
                        })
                    } else {
                        item.addView(FileTypeIconView(this@MainActivity, extension(file), entry.directory),
                            LinearLayout.LayoutParams(dp(32), dp(32)).apply { setMargins(dp(4), 0, dp(12), 0) })
                    }
                    val details = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(8), 0, dp(6), 0)
                    }
                    details.addView(text(entry.name, 16f, ink).apply { maxLines = 1 })
                    val meta = if (entry.directory) "Folder • ${entry.childCount} ${if (entry.childCount == 1) "item" else "items"}" else "${sizeText(entry.length)}  •  ${entry.mime?.substringAfter("/") ?: extension(file).ifBlank { "File" }}"
                    details.addView(text(meta, 11f, muted).apply { maxLines = 1 })
                    item.addView(details, LinearLayout.LayoutParams(0, dp(58), 1f))
                    item.addView(iconButton("more") { fileMenu(file, item) })
                    listing.addView(item, LinearLayout.LayoutParams(-1, dp(60)))
                    listing.addView(View(this).apply { setBackgroundColor(Color.rgb(232, 234, 236)) }, LinearLayout.LayoutParams(-1, dp(1)))
                }
            }
        }.start()
    }

    private fun iconFor(file: DocumentFile): String = when (file.type?.substringBefore("/") ) {
        "image" -> "🖼"; "video" -> "🎬"; "audio" -> "♫"; "text" -> "📄"; else -> "📄"
    }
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
        if (requestCode in 7101..7105) { apkToolkitScreen?.onActivityResult(requestCode, resultCode, data); return }
        if (requestCode == 41 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            contentResolver.takePersistableUriPermission(uri, flags)
            root = DocumentFile.fromTreeUri(this, uri)
            resetPanels(null)
            prefs.edit().putString("root_uri", uri.toString()).apply()
            selected.clear(); query = ""; render()
        }
    }

    private fun goUp() {
        if (selected.isNotEmpty()) { selected.clear(); renderItems(); return }
        val paths = activeStack()
        if (paths.size > 1) { paths.removeAt(paths.lastIndex); query = ""; render() }
        else if (activePanel == 1) switchPanel(0) else showHome()
    }
    private fun showHome() { resetPanels(null); render() }
    @Deprecated("Back navigation")
    override fun onBackPressed() {
        if (createMenuOverlay != null) { closeCreateMenu(); return }
        if (apkToolkitOpen) { apkToolkitOpen = false; apkToolkitScreen = null; render(); return }
        if (viewerOpen) { viewerOpen = false; render(); return }
        if (selected.isNotEmpty()) { selected.clear(); renderItems() }
        else if (query.isNotEmpty()) { query = ""; search.setText(""); }
        else {
            val paths = activeStack()
            if (paths.size > 1) { paths.removeAt(paths.lastIndex); render() }
            else if (activePanel == 1) switchPanel(0)
            else super.onBackPressed()
        }
    }
    private fun refresh() { renderItems(); Toast.makeText(this, "Refreshed", Toast.LENGTH_SHORT).show() }

    // File-browser overflow: keep power tools beside the files, not in the home drawer.
    private fun browserMenu() {
        val options = listOf(
            "Search",
            "Select all",
            "Sort",
            if (showHidden) "Hide hidden files" else "Show hidden files",
            if (gridMode) "List view" else "Grid view",
            "Settings"
        )
        GlassPrompt.options(this, "File options", options) { which ->
            when (which) {
                0 -> {
                    search.visibility = View.VISIBLE
                    search.requestFocus()
                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                        .showSoftInput(search, InputMethodManager.SHOW_IMPLICIT)
                }
                1 -> selectAll()
                2 -> sortMenu()
                3 -> { showHidden = !showHidden; renderItems() }
                4 -> { gridMode = !gridMode; renderItems() }
                5 -> settings()
            }
        }
    }

    private fun mainMenu() {
        val decor = window.decorView as ViewGroup
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(110,10,28,48)); alpha=0f
            setOnClickListener { closeMenu(this) }
        }
        val panel = LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL; setPadding(dp(18),dp(22),dp(14),dp(18))
            background=GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadii=floatArrayOf(dp(12).toFloat(),dp(12).toFloat(),0f,0f,0f,0f,dp(12).toFloat(),dp(12).toFloat())
            }
            elevation=dp(18).toFloat(); setOnClickListener { }
        }
        val panelWidth=minOf(dp(318),(resources.displayMetrics.widthPixels*.86f).toInt())
        overlay.addView(panel,FrameLayout.LayoutParams(panelWidth,-1,Gravity.END))
        val head=row().apply { gravity=Gravity.CENTER_VERTICAL; setPadding(0,0,0,dp(18)) }
        head.addView(ImageView(this).apply { setImageResource(R.drawable.icon); scaleType=ImageView.ScaleType.FIT_CENTER },
            LinearLayout.LayoutParams(dp(42),dp(42)).apply { setMargins(0,0,dp(12),0) })
        head.addView(LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            addView(text("MArchix",20f,ink,true)); addView(text("File manager",12f,muted))
        },LinearLayout.LayoutParams(0,-2,1f))
        panel.addView(head)
        panel.addView(View(this).apply { setBackgroundColor(Color.argb(35,255,255,255)) },LinearLayout.LayoutParams(-1,dp(1)))
        val scroll=ScrollView(this)
        val items=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(0,dp(10),0,0) }
        scroll.addView(items); panel.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        fun addMenu(icon:String,label:String,action:()->Unit) {
            val item=row().apply {
                gravity=Gravity.CENTER_VERTICAL; setPadding(dp(8),dp(14),dp(8),dp(14))
                isClickable=true; isFocusable=true
                setOnClickListener { closeMenu(overlay); action() }
            }
            item.addView(IconView(icon,Color.rgb(83,133,181)),LinearLayout.LayoutParams(dp(25),dp(25)).apply { setMargins(0,0,dp(16),0) })
            item.addView(text(label,16f,ink),LinearLayout.LayoutParams(0,-2,1f))
            items.addView(item,LinearLayout.LayoutParams(-1,-2))
        }
        addMenu("search","Search") {
            if (current() != null && ::search.isInitialized) { search.visibility=View.VISIBLE; search.requestFocus(); (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(search,InputMethodManager.SHOW_IMPLICIT) }
        }
        addMenu("selected","Select all") { selectAll() }
        addMenu("sort","Sort") { sortMenu() }
        addMenu("eye","Show hidden files") { showHidden=!showHidden; renderItems() }
        addMenu("grid","Switch view") { gridMode=!gridMode; renderItems() }
        addMenu("folder","Create new") { mainFab?.performClick() }
        addMenu("settings","Settings") { settings() }
        addMenu("info","About MArchix") {
            GlassPrompt.message(this, "MArchix", "Native Android file manager • Powerful inside. Clean outside.")
        }
        addMenu("exit","Exit") { finish() }
        decor.addView(overlay,FrameLayout.LayoutParams(-1,-1))
        panel.translationX=panelWidth.toFloat()
        overlay.animate().alpha(1f).setDuration(180).start()
        panel.animate().translationX(0f).setDuration(if(animationsEnabled)260 else 0)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun closeMenu(overlay:View) {
        val panel=(overlay as? ViewGroup)?.getChildAt(0)
        val remove: () -> Unit = { (overlay.parent as? ViewGroup)?.removeView(overlay); Unit }
        if(!animationsEnabled || panel==null) { remove(); return }
        panel.animate().translationX(panel.width.toFloat()).setDuration(190).withEndAction(remove).start()
        overlay.animate().alpha(0f).setDuration(170).start()
    }

    private fun sortMenu() {
        GlassPrompt.options(this, "Sort files", listOf("Folders first, name", "Name A–Z", "Modified (newest)", "Size (largest)", "Size (smallest)")) { which ->
            sortMode = which
            renderItems()
        }
    }
    private fun settings() {
        val screen=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(244,248,253)); alpha=0f }
        val top=row().apply {
            gravity=Gravity.CENTER_VERTICAL; setPadding(dp(16),dp(14),dp(16),dp(14))
            background=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,intArrayOf(Color.rgb(218,237,252),Color.rgb(239,247,255)))
        }
        top.addView(iconButton("back") { render() })
        top.addView(text("Settings",23f,ink,true).apply { setPadding(dp(12),0,0,0) })
        screen.addView(top,LinearLayout.LayoutParams(-1,dp(64)))
        val scroll=ScrollView(this)
        val content=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(0,dp(8),0,dp(28)) }
        scroll.addView(content); screen.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        fun section(title:String) { content.addView(text(title,15f,accent,true).apply { setPadding(dp(20),dp(22),dp(20),dp(10)) }) }
        fun setting(title:String,subtitle:String?=null,checked:Boolean?=null,onClick:(()->Unit)?=null,onToggle:((Boolean)->Unit)?=null) {
            val item=row().apply {
                gravity=Gravity.CENTER_VERTICAL; setPadding(dp(20),dp(13),dp(20),dp(13)); setBackgroundColor(Color.argb(190,255,255,255))
                if(onClick!=null) { isClickable=true; setOnClickListener { onClick() } }
            }
            val labels=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
            labels.addView(text(title,16f,ink))
            if(subtitle!=null) labels.addView(text(subtitle,12f,muted))
            item.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
            if(checked!=null) item.addView(Switch(this).apply { isChecked=checked; setOnCheckedChangeListener { _,v -> onToggle?.invoke(v) } })
            else if(onClick!=null) item.addView(text("›",25f,muted))
            content.addView(item,LinearLayout.LayoutParams(-1,-2))
            content.addView(View(this).apply { setBackgroundColor(Color.rgb(226,233,241)) },LinearLayout.LayoutParams(-1,dp(1)))
        }
        section("GENERAL")
        setting("Storage access",if(hasAllFilesAccess())"All files access is enabled" else "Grant access to shared storage",onClick={requestAllFilesAccess()})
        setting("Choose storage folder","Use Android's folder picker",onClick={chooseFolder()})
        section("ANDROID FOLDERS")
        val dataGranted = hasPersistedFolderPermission(PREF_ANDROID_DATA_URI)
        val obbGranted = hasPersistedFolderPermission(PREF_ANDROID_OBB_URI)
        setting(
            "Android/data",
            if (dataGranted) "Permission saved • Tap to browse or change access" else "Grant access using Android's folder picker",
            onClick = { openAndroidPrivateFolder("data") }
        )
        setting(
            "Android/obb",
            if (obbGranted) "Permission saved • Tap to browse or change access" else "Grant access using Android's folder picker",
            onClick = { openAndroidPrivateFolder("obb") }
        )
        val sorts=arrayOf("Folders first, name","Name A–Z","Modified (newest)","Size (largest)","Size (smallest)")
        setting("Default sorting",sorts[sortMode],onClick={sortMenu()})
        section("FILE BROWSER")
        setting("Show hidden files","Display dot-prefixed files and folders",showHidden,onToggle={v->showHidden=v;renderItems()})
        setting("Grid view","Use tiles instead of a list",gridMode,onToggle={v->gridMode=v;renderItems()})
        section("APPEARANCE")
        setting("Fluid animations","Smooth menu and screen transitions",animationsEnabled,onToggle={v->animationsEnabled=v;prefs.edit().putBoolean("animations",v).apply()})
        section("ABOUT")
        setting("MArchix","Powerful inside. Clean outside. • Version 0.2")
        setContentView(screen)
        screen.translationX=if(animationsEnabled)dp(32).toFloat() else 0f
        screen.animate().alpha(1f).translationX(0f).setDuration(if(animationsEnabled)250 else 0)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    // The plus button expands into an in-place action card. This is deliberately
    // not a Dialog, PopupWindow, or dimmed modal: the browser remains visible.
    private fun showCreateMenu(frame: FrameLayout, fab: TextView) {
        if (createMenuOverlay != null) {
            closeCreateMenu()
            return
        }
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            setOnClickListener { closeCreateMenu() }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.rgb(218, 224, 231))
            }
            elevation = dp(8).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener { /* Keep taps inside the expanded card. */ }
        }
        card.addView(text("Create new", 13f, muted, true).apply {
            setPadding(dp(10), dp(7), dp(10), dp(9))
        })
        fun actionRow(label: String, detail: String, action: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                minimumHeight = dp(52)
                isClickable = true
                isFocusable = true
                background = android.util.TypedValue().let {
                    val out = android.util.TypedValue()
                    theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)
                    getDrawable(out.resourceId)
                }
                setOnClickListener {
                    closeCreateMenu()
                    action()
                }
            }
            item.addView(text(label, 14f, ink, true))
            item.addView(text(detail, 11f, muted))
            card.addView(item, LinearLayout.LayoutParams(-1, -2))
        }
        actionRow("New folder", "Create a folder here") { createFolder() }
        actionRow("New text file", "Create an empty text file") { createTextFile() }
        actionRow("Create ZIP archive", "Compress selected files and folders") { createZipSelected() }
        actionRow("Wi-Fi share", "Share this location over your network") {
            startActivity(Intent(this, WirelessShareActivity::class.java))
        }
        overlay.addView(card, FrameLayout.LayoutParams(dp(248), -2, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(18), dp(112))
        })
        frame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        createMenuOverlay = overlay
        createMenuFab = fab
        fab.visibility = View.INVISIBLE
        card.alpha = 0f
        card.scaleX = 0.86f
        card.scaleY = 0.86f
        card.translationY = dp(18).toFloat()
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
            .setDuration(if (animationsEnabled) 180 else 0)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun closeCreateMenu() {
        val overlay = createMenuOverlay ?: return
        val fab = createMenuFab
        createMenuOverlay = null
        createMenuFab = null
        val parent = overlay.parent as? ViewGroup
        if (animationsEnabled) {
            overlay.animate().alpha(0f).setDuration(120).withEndAction {
                parent?.removeView(overlay)
                fab?.visibility = View.VISIBLE
            }.start()
        } else {
            parent?.removeView(overlay)
            fab?.visibility = View.VISIBLE
        }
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
        GlassPrompt.input(this, title, actionLabel = "Create", onSubmit = done)
    }

    private fun launchApkToolkit(file: DocumentFile?) {
        apkToolkitOpen = true
        apkToolkitScreen = ApkToolkitScreen(this, {
            apkToolkitOpen = false
            apkToolkitScreen = null
            render()
        }, file?.uri)
        setContentView(apkToolkitScreen!!.createView())
    }

    private fun openWithMenu(file: DocumentFile) {
        val actions = listOf(
            SpringGlassMenu.Entry("Editors & File Tools • open selected file") {
                startActivity(Intent(this, ToolsActivity::class.java).putExtra("marchix_open_uri", file.uri.toString()))
            },
            SpringGlassMenu.Entry("Wireless & USB OTG") {
                startActivity(Intent(this, WirelessShareActivity::class.java))
            },
            SpringGlassMenu.Entry("Media tools • open selected file") {
                startActivity(Intent(this, Module4Activity::class.java).putExtra("marchix_open_uri", file.uri.toString()))
            },
            SpringGlassMenu.Entry("APK Toolkit • open selected APK") {
                launchApkToolkit(file)
            },
            SpringGlassMenu.Entry("Installed apps") {
                if (file.isDirectory) {
                    toast("Choose a file to open with an installed app")
                } else {
                    openWithExternalApp(file)
                }
            }
        )
        val point = IntArray(2)
        window.decorView.getLocationOnScreen(point)
        SpringGlassMenu(this, actions).show(
            point[0] + window.decorView.width / 2,
            point[1] + window.decorView.height / 2
        )
    }

    private fun fileContextEntries(file: DocumentFile): List<SpringGlassMenu.Entry> {
        val actions = mutableListOf<SpringGlassMenu.Entry>()
        actions += SpringGlassMenu.Entry("Open") { if (file.isDirectory) openDirectory(file) else openFile(file) }
        actions += SpringGlassMenu.Entry("Open with") { openWithMenu(file) }
        val pinned = prefs.getStringSet("pinned_quick_access", emptySet()).orEmpty().contains(file.uri.toString())
        actions += SpringGlassMenu.Entry(if (pinned) "Unpin from Quick access" else "Pin to Quick access") {
            val next = prefs.getStringSet("pinned_quick_access", emptySet()).orEmpty().toMutableSet()
            if (pinned) next.remove(file.uri.toString()) else next.add(file.uri.toString())
            prefs.edit().putStringSet("pinned_quick_access", next).apply()
            toast(if (pinned) "Unpinned" else "Pinned to Quick access")
        }
        val path = file.uri.takeIf { it.scheme == "file" }?.path.orEmpty()
        val readOnly = listOf("/system", "/system_ext", "/vendor", "/product", "/etc", "/proc", "/data/app", "/data")
            .any { path == it || path.startsWith("$it/") }
        actions += SpringGlassMenu.Entry("Select") { toggleSelection(file) }
        if (!readOnly) {
            actions += SpringGlassMenu.Entry("Rename") { rename(file) }
            actions += SpringGlassMenu.Entry("Cut") { clipboard = listOf(file); cutMode = true; updateFabForClipboard(); toast("Ready to move. Tap Paste in the floating button.") }
            actions += SpringGlassMenu.Entry("Delete") { confirmDelete(listOf(file)) }
        }
        actions += SpringGlassMenu.Entry("Copy") { clipboard = listOf(file); cutMode = false; updateFabForClipboard(); toast("Copied. Tap Paste in the floating button.") }
        actions += SpringGlassMenu.Entry("Share") { share(file) }
        actions += SpringGlassMenu.Entry("Details") { details(file) }
        if (!file.isDirectory && UniversalArchive(contentResolver, cacheDir).detect(file.uri) != UniversalArchive.Format.UNKNOWN) {
            actions += SpringGlassMenu.Entry("Extract here • detect archive format") {
                try {
                    val format = UniversalArchive(contentResolver, cacheDir).detect(file.uri)
                    val extracted = UniversalArchive(contentResolver, cacheDir).extract(file.uri)
                    activeStack().add(DocumentFile.fromFile(extracted))
                    query = ""
                    render()
                    toast("Extracted ${format.name.replace('_', ' ')} archive")
                } catch (e: Exception) {
                    toast("Extraction failed: ${e.message ?: "unsupported or damaged archive"}")
                }
            }
        }
        return actions
    }

    private fun fileMenu(file: DocumentFile, anchor: View? = null) {
        val point = IntArray(2)
        (anchor ?: window.decorView).getLocationOnScreen(point)
        val view = anchor ?: window.decorView
        SpringGlassMenu(this, fileContextEntries(file)).show(
            point[0] + view.width / 2,
            point[1] + view.height / 2
        )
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
        updateFabForClipboard()
        toast(if (cut) "Selected items ready to move" else "Selected items copied")
        clearSelection()
    }
    private fun updateFabForClipboard() {
        val fab = mainFab ?: return
        val hasClipboard = clipboard.isNotEmpty()
        fab.text = if (hasClipboard) "Paste" else "+"
        fab.textSize = if (hasClipboard) 12f else 30f
        fab.contentDescription = if (hasClipboard) "Paste copied or cut items here" else "Create"
        fab.layoutParams = fab.layoutParams?.apply { width = dp(if (hasClipboard) 76 else 58) }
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
        clipboard = emptyList(); cutMode = false; updateFabForClipboard(); renderItems(); toast("$ok item(s) pasted")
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
        GlassPrompt.input(this, "Rename", file.name ?: "", "Rename") { name ->
            if (name.isNotBlank() && file.renameTo(name)) renderItems() else toast("Rename failed")
        }
    }
    private fun confirmDelete(files: List<DocumentFile>) {
        GlassPrompt.confirm(this, "Delete ${files.size} item(s)?", "This permanently deletes the selected items.", "Delete") {
            files.forEach { deleteTree(it) }
            selected.clear()
            renderItems()
        }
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
        GlassPrompt.message(this, "Details", message)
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
            else -> { val format = UniversalArchive(contentResolver, cacheDir).detect(file.uri); if (format != UniversalArchive.Format.UNKNOWN) browseUniversalArchive(file, format) else openWithExternalApp(file) }
        }
    }

    private fun previewText(file: DocumentFile) {
        try {
            val content = openInput(file)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: throw Exception("Cannot read this file")
            viewerOpen = true
            val rootView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(248, 251, 255)) }
            val toolbar = row().apply { setPadding(dp(8), dp(6), dp(8), dp(6)); setBackgroundColor(Color.rgb(211, 231, 244)) }
            toolbar.addView(iconButton("back") { viewerOpen = false; render() })
            toolbar.addView(text(file.name ?: "Text editor", 17f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
            val editor = EditText(this).apply {
                setText(content); textSize = 14f; setTextColor(ink); setPadding(dp(16), dp(14), dp(16), dp(20))
                typeface = Typeface.MONOSPACE; gravity = Gravity.TOP or Gravity.START; setHorizontallyScrolling(false)
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setBackgroundColor(Color.TRANSPARENT)
            }
            toolbar.addView(button("Save") {
                try {
                    val output = if (file.uri.scheme == "file") FileOutputStream(File(file.uri.path!!), false) else contentResolver.openOutputStream(file.uri, "wt")
                    (output ?: throw Exception("No write access")).bufferedWriter(Charsets.UTF_8).use { it.write(editor.text.toString()) }
                    toast("Saved changes")
                } catch (e: Exception) { toast("Save failed: ${e.message}") }
            })
            rootView.addView(toolbar)
            rootView.addView(ScrollView(this).apply { addView(editor) }, LinearLayout.LayoutParams(-1, 0, 1f))
            val actions = row().apply { setPadding(dp(8), dp(5), dp(8), dp(5)); setBackgroundColor(Color.WHITE) }
            actions.addView(button("Open with") { openWithExternalApp(file) }, LinearLayout.LayoutParams(0, -2, 1f))
            actions.addView(button("Share") { share(file) }, LinearLayout.LayoutParams(0, -2, 1f))
            actions.addView(button("Close") { viewerOpen = false; render() }, LinearLayout.LayoutParams(0, -2, 1f))
            rootView.addView(actions)
            setContentView(rootView)
            window.statusBarColor = Color.rgb(211, 231, 244); window.navigationBarColor = Color.WHITE
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        } catch (e: Exception) { viewerOpen = false; toast("Cannot open text file: ${e.message}") }
    }

    private fun previewImage(file: DocumentFile) {
        try {
            val bitmap = openInput(file)?.use { BitmapFactory.decodeStream(it) } ?: throw Exception("Unsupported or damaged image")
            viewerOpen = true
            val rootView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
            val toolbar = row().apply { setPadding(dp(8), dp(6), dp(8), dp(6)); setBackgroundColor(Color.rgb(211, 231, 244)) }
            toolbar.addView(iconButton("back") { viewerOpen = false; render() })
            toolbar.addView(text(file.name ?: "Image viewer", 17f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
            toolbar.addView(button("Open with") { openWithExternalApp(file) })
            rootView.addView(toolbar)
            val image = ImageView(this).apply { setImageBitmap(bitmap); scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = true; setBackgroundColor(Color.BLACK) }
            rootView.addView(image, LinearLayout.LayoutParams(-1, 0, 1f))
            val actions = row().apply { gravity = Gravity.CENTER; setPadding(dp(8), dp(5), dp(8), dp(5)); setBackgroundColor(Color.rgb(18, 27, 39)) }
            actions.addView(button("Share") { share(file) }.apply { setTextColor(Color.WHITE) })
            actions.addView(button("Close") { viewerOpen = false; render() }.apply { setTextColor(Color.WHITE) })
            rootView.addView(actions)
            setContentView(rootView)
            window.statusBarColor = Color.BLACK; window.navigationBarColor = Color.BLACK; window.decorView.systemUiVisibility = 0
        } catch (e: Exception) { viewerOpen = false; toast("Cannot display image: ${e.message}") }
    }

    private fun browseUniversalArchive(file: DocumentFile, format: UniversalArchive.Format) {
        try {
            val extracted = UniversalArchive(contentResolver, cacheDir).extract(file.uri)
            activeStack().add(DocumentFile.fromFile(extracted))
            query = ""
            render()
            toast("Opened ${format.name.replace('_',' ')} archive")
        } catch (e: Exception) {
            toast("Archive error: ${e.message ?: "unsupported or damaged archive"}")
        }
    }

    private fun isZipSignature(file: DocumentFile): Boolean = try {
        openInput(file)?.use { input ->
            val b = ByteArray(4); val n = input.read(b)
            n >= 4 && b[0] == 0x50.toByte() && b[1] == 0x4b.toByte() &&
                (b[2] == 0x03.toByte() || b[2] == 0x05.toByte() || b[2] == 0x07.toByte()) &&
                (b[3] == 0x04.toByte() || b[3] == 0x06.toByte() || b[3] == 0x08.toByte())
        } ?: false
    } catch (_: Exception) { false }

    private fun browseZip(file: DocumentFile) {
        try {
            val archiveRoot = File(cacheDir, "archive_" + System.currentTimeMillis())
            if (!archiveRoot.mkdirs()) throw Exception("Cannot create temporary archive folder")
            val canonicalRoot = archiveRoot.canonicalFile
            ZipInputStream(BufferedInputStream(openInput(file) ?: throw Exception("Cannot read archive"))).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val clean = entry.name.replace('\\', '/')
                    val parts = clean.split("/").filter { it.isNotBlank() && it != "." }
                    if (parts.isNotEmpty() && parts.none { it == ".." }) {
                        val target = File(canonicalRoot, parts.joinToString(File.separator)).canonicalFile
                        if (target.path.startsWith(canonicalRoot.path + File.separator)) {
                            if (entry.isDirectory || clean.endsWith("/")) target.mkdirs()
                            else { target.parentFile?.mkdirs(); FileOutputStream(target, false).use { output -> zip.copyTo(output) } }
                        }
                    }
                    zip.closeEntry(); entry = zip.nextEntry
                }
            }
            activeStack().add(DocumentFile.fromFile(archiveRoot)); query = ""; render(); toast("Opened archive as a folder")
        } catch (e: Exception) { toast("Cannot open ZIP: ${e.message}") }
    }
    private fun openWithExternalApp(file: DocumentFile) {
        try {
            // Stage SAF and shared-storage files in the app cache so external apps,
            // especially Android's package installer, can read them consistently.
            val ext = extension(file)
            val mime = file.type?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
                ?: mimeForExtension(ext).takeIf { it != "*/*" }
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: java.net.URLConnection.guessContentTypeFromName(file.name ?: "")
                ?: "application/octet-stream"
            val staged = File.createTempFile("marchix_open_", if (ext.isBlank()) ".bin" else ".$ext", cacheDir)
            openInput(file)?.use { input ->
                FileOutputStream(staged, false).use { output ->
                    if (input == null) throw Exception("Cannot read file")
                    input.copyTo(output)
                }
            } ?: throw Exception("Cannot read file")
            val contentUri = androidx.core.content.FileProvider.getUriForFile(
                this, "$packageName.fileprovider", staged
            )
            val viewIntent = Intent(if (ext == "apk") Intent.ACTION_INSTALL_PACKAGE else Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, mime)
                clipData = android.content.ClipData.newUri(contentResolver, file.name ?: "MArchix file", contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(viewIntent, "Open with").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) {
            toast(if (extension(file) == "apk")
                "Cannot start APK installer: ${e.message}"
            else "No compatible app found: ${e.message}")
        }
    }

    private fun mimeForExtension(ext: String): String {
        val known = mapOf(
            "pdf" to "application/pdf", "apk" to "application/vnd.android.package-archive",
            "txt" to "text/plain", "md" to "text/markdown", "log" to "text/plain",
            "csv" to "text/csv", "json" to "application/json", "xml" to "application/xml",
            "html" to "text/html", "htm" to "text/html", "css" to "text/css", "js" to "text/javascript",
            "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif",
            "webp" to "image/webp", "bmp" to "image/bmp", "svg" to "image/svg+xml",
            "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "wav" to "audio/wav", "ogg" to "audio/ogg",
            "flac" to "audio/flac", "mp4" to "video/mp4", "mkv" to "video/x-matroska",
            "webm" to "video/webm", "avi" to "video/x-msvideo", "mov" to "video/quicktime",
            "doc" to "application/msword", "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "xls" to "application/vnd.ms-excel", "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "ppt" to "application/vnd.ms-powerpoint", "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "odt" to "application/vnd.oasis.opendocument.text", "ods" to "application/vnd.oasis.opendocument.spreadsheet",
            "odp" to "application/vnd.oasis.opendocument.presentation", "rtf" to "application/rtf",
            "zip" to "application/zip", "7z" to "application/x-7z-compressed", "rar" to "application/vnd.rar",
            "tar" to "application/x-tar", "gz" to "application/gzip", "bz2" to "application/x-bzip2",
            "xz" to "application/x-xz", "apkx" to "application/octet-stream",
            "epub" to "application/epub+zip", "ics" to "text/calendar", "vcf" to "text/vcard"
        )
        return known[ext.lowercase(Locale.ROOT)]
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase(Locale.ROOT))
            ?: java.net.URLConnection.guessContentTypeFromName("file.$ext")
            ?: "*/*"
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
    private fun extractZipWithEngine(archive: DocumentFile, destination: DocumentFile) {
        val progress = android.app.ProgressDialog(this).apply {
            setTitle("Extracting archive"); setMessage("Preparing…"); setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL)
            isIndeterminate = true; setCancelable(true); setButton(android.app.ProgressDialog.BUTTON_NEGATIVE, "Cancel") { _, _ -> cancelled = true }
        }
        cancelled = false
        progress.show()
        Thread {
            try {
                ArchiveEngine(contentResolver, cacheDir).extractZip(archive.uri, destination, null,
                    progress = { p -> runOnUiThread { progress.isIndeterminate = false; progress.max = 100; progress.progress = ((p.bytes * 100L) / p.totalBytes.coerceAtLeast(1L)).toInt(); progress.setMessage(p.current + " • " + sizeText(p.bytes)) } },
                    cancelled = { cancelled })
                runOnUiThread { progress.dismiss(); renderItems(); toast("Archive extracted") }
            } catch (e: Exception) {
                runOnUiThread {
                    progress.dismiss()
                    GlassPrompt.input(this, "Extraction failed: ${e.message ?: "Encrypted or unsupported archive"}", actionLabel = "Try password") { password ->
                        val chars = password.toCharArray()
                        Thread {
                            try {
                                ArchiveEngine(contentResolver, cacheDir).extractZip(archive.uri, destination, chars,
                                    progress = { p -> runOnUiThread { progress.setMessage(p.current + " • " + sizeText(p.bytes)) } },
                                    cancelled = { cancelled })
                                runOnUiThread { renderItems(); toast("Archive extracted") }
                            } catch (failure: Exception) { runOnUiThread { toast("Extraction failed: " + (failure.message ?: "Wrong password or unsupported archive")) } }
                            finally { chars.fill('\u0000') }
                        }.start()
                    }
                }
            }
        }.start()
    }
    @Volatile private var cancelled = false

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
                            for (part in parts.dropLast(1)) {
                                parent = parent.findFile(part) ?: parent.createDirectory(part) ?: throw Exception("Cannot create folder: $part")
                            }
                            if (entry.isDirectory || clean.endsWith("/")) {
                                if (parent.findFile(parts.last()) == null) parent.createDirectory(parts.last())
                            } else {
                                val name = parts.last()
                                val existing = parent.findFile(name)
                                if (existing != null) existing.delete()
                                val outputFile = parent.createFile("application/octet-stream", name)
                                    ?: throw Exception("Cannot create file: $name")
                                contentResolver.openOutputStream(outputFile.uri, "w").use { output ->
                                    if (output == null) throw Exception("Cannot write file: $name")
                                    zip.copyTo(output)
                                }
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }
            renderItems()
            toast("Archive extracted")
        } catch (e: Exception) {
            toast("Extraction failed: ${e.message}")
        }
    }
}
