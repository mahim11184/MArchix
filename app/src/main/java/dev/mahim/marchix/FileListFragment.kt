package dev.mahim.marchix

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.text.InputType
import android.app.AlertDialog
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.net.URLConnection

private data class TabFileNode(
    val uri: String,
    val name: String,
    val directory: Boolean,
    val size: Long,
    val modified: Long
)

class FileListFragment : Fragment() {
    private var sessionId: Long = -1L
    private lateinit var recycler: RecyclerView
    private lateinit var pathLabel: TextView
    private lateinit var adapter: NodeAdapter

    companion object {
        private const val ARG_SESSION_ID = "session_id"
        fun newInstance(sessionId: Long) = FileListFragment().apply {
            arguments = Bundle().apply { putLong(ARG_SESSION_ID, sessionId) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessionId = arguments?.getLong(ARG_SESSION_ID, -1L) ?: -1L
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(248, 251, 255))
        }
        pathLabel = TextView(context).apply {
            textSize = 12f
            setTextColor(Color.rgb(75, 105, 135))
            setPadding(14, 9, 14, 9)
            maxLines = 2
        }
        root.addView(pathLabel, LinearLayout.LayoutParams(-1, -2))
        val actions = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 2, 8, 6)
        }
        actions.addView(actionButton("Copy") { copySelection(false) }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(actionButton("Cut") { copySelection(true) }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(actionButton("Select all") { selectAll() }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(actionButton("Refresh") { refresh() }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(actionButton("Extract →") { extractSelectedToOtherTab() }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(actions)
        recycler = RecyclerView(context).apply { layoutManager = LinearLayoutManager(context) }
        adapter = NodeAdapter(
            onClick = { node -> onNodeClick(node) },
            onLongClick = { node -> toggleSelection(node.uri); true },
            isSelected = { uri -> session()?.selectedPaths?.contains(uri) == true }
        )
        recycler.adapter = adapter
        root.addView(recycler, LinearLayout.LayoutParams(-1, 0, 1f))
        loadDirectory()
        return root
    }

    override fun onPause() {
        saveScroll()
        super.onPause()
    }

    fun navigateUp(): Boolean {
        val state = session() ?: return false
        if (state.selectedPaths.isNotEmpty()) {
            state.selectedPaths.clear()
            adapter.notifyDataSetChanged()
            return true
        }
        if (state.paths.size > 1) {
            state.paths.removeAt(state.paths.lastIndex)
            state.selectedPaths.clear()
            state.firstVisiblePosition = 0
            (activity as? TabbedBrowserActivity)?.onPanelSessionChanged(state)
            loadDirectory()
            return true
        }
        return false
    }

    fun reload() = loadDirectory()

    fun pasteClipboard() {
        val host = activity as? TabbedBrowserActivity ?: return
        val state = session() ?: return
        val payload = host.clipboardPayload() ?: return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val results = withContext(Dispatchers.IO) {
                payload.items.map { item ->
                    TabFileOperations.copyInto(appContext, item.uri, state.currentPath, payload.move)
                }
            }
            host.clipboardViewModel.clear()
            state.selectedPaths.clear()
            refresh()
            Toast.makeText(requireContext(), if (results.all { it }) "Paste completed" else "Some items could not be copied", Toast.LENGTH_LONG).show()
        }
    }

    private fun session(): TabSession? = (activity as? TabbedBrowserActivity)?.session(sessionId)

    private fun loadDirectory() {
        if (!isAdded || !::recycler.isInitialized) return
        val state = session() ?: return
        pathLabel.text = state.currentPath
        val savedPosition = state.firstVisiblePosition
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val nodes = withContext(Dispatchers.IO) { listNodes(appContext, state.currentPath) }
            if (!isAdded || !::adapter.isInitialized) return@launch
            adapter.submit(nodes)
            if (savedPosition > 0) recycler.scrollToPosition(savedPosition)
            (activity as? TabbedBrowserActivity)?.onPanelSessionChanged(state)
        }
    }

    private fun listNodes(context: android.content.Context, value: String): List<TabFileNode> {
        return try {
            val uri = normalize(value)
            if (uri.scheme == "file") {
                val folder = File(uri.path ?: return emptyList())
                val direct = try { folder.listFiles() } catch (_: Exception) { null }
                val entries = if (direct != null) direct.map {
                    TabFileNode(Uri.fromFile(it).toString(), it.name, it.isDirectory, it.length(), it.lastModified())
                } else {
                    SmartDirectoryResolver(context).list(folder.path).map {
                        TabFileNode(Uri.fromFile(File(it.path)).toString(), it.name, it.isDirectory, it.size, it.lastModified)
                    }
                }
                entries.sortedWith(compareByDescending<TabFileNode> { it.directory }.thenBy { it.name.lowercase() })
            } else {
                val doc = documentFor(context, uri) ?: return emptyList()
                doc.listFiles().map {
                    TabFileNode(it.uri.toString(), it.name ?: "Unnamed", it.isDirectory, it.length(), it.lastModified())
                }.sortedWith(compareByDescending<TabFileNode> { it.directory }.thenBy { it.name.lowercase() })
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun normalize(value: String): Uri =
        if (value.startsWith("content://") || value.startsWith("file://")) Uri.parse(value) else Uri.fromFile(File(value))

    private fun documentFor(context: android.content.Context, uri: Uri): DocumentFile? = try {
        if (android.provider.DocumentsContract.isTreeUri(uri)) DocumentFile.fromTreeUri(context, uri)
        else DocumentFile.fromSingleUri(context, uri)
    } catch (_: Exception) { null }

    private fun onNodeClick(node: TabFileNode) {
        val state = session() ?: return
        if (state.selectedPaths.isNotEmpty()) {
            toggleSelection(node.uri)
            return
        }
        if (node.directory) {
            state.paths.add(node.uri)
            state.selectedPaths.clear()
            state.firstVisiblePosition = 0
            (activity as? TabbedBrowserActivity)?.onPanelSessionChanged(state)
            loadDirectory()
        } else openFile(node)
    }

    private fun openFile(node: TabFileNode) {
        val context = requireContext()
        try {
            val raw = Uri.parse(node.uri)
            val ext = node.name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
            val resolverType = runCatching { context.contentResolver.getType(raw) }.getOrNull()
            val mime = resolverType?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
                ?: tabMimeForExtension(ext)
            val staged = File.createTempFile("marchix_tab_open_", if (ext.isBlank()) ".bin" else ".$ext", context.cacheDir)
            val input = if (raw.scheme == "file") FileInputStream(File(raw.path ?: error("Invalid file path")))
                else context.contentResolver.openInputStream(raw)
            input?.use { source -> staged.outputStream().use { target -> source.copyTo(target) } }
                ?: error("MArchix cannot read this file")
            val contentUri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", staged)
            val viewIntent = Intent(if (ext == "apk") Intent.ACTION_INSTALL_PACKAGE else Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, mime)
                clipData = android.content.ClipData.newUri(context.contentResolver, node.name, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                startActivity(Intent.createChooser(viewIntent, "Open with"))
            } catch (notFound: android.content.ActivityNotFoundException) {
                if (mime != "*/*") {
                    viewIntent.setDataAndType(contentUri, "*/*")
                    startActivity(Intent.createChooser(viewIntent, "Open with"))
                } else throw notFound
            }
        } catch (e: Exception) {
            Toast.makeText(context, "Cannot open ${node.name}: ${e.message ?: "no compatible app installed"}", Toast.LENGTH_LONG).show()
        }
    }

    private fun tabMimeForExtension(ext: String): String {
        val known = mapOf(
            "pdf" to "application/pdf", "apk" to "application/vnd.android.package-archive",
            "txt" to "text/plain", "md" to "text/markdown", "csv" to "text/csv", "json" to "application/json",
            "xml" to "application/xml", "html" to "text/html", "htm" to "text/html",
            "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif",
            "webp" to "image/webp", "svg" to "image/svg+xml", "mp3" to "audio/mpeg",
            "wav" to "audio/wav", "ogg" to "audio/ogg", "mp4" to "video/mp4",
            "mkv" to "video/x-matroska", "webm" to "video/webm", "mov" to "video/quicktime",
            "doc" to "application/msword", "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "xls" to "application/vnd.ms-excel", "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "ppt" to "application/vnd.ms-powerpoint", "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "zip" to "application/zip", "rar" to "application/vnd.rar", "7z" to "application/x-7z-compressed",
            "tar" to "application/x-tar", "gz" to "application/gzip"
        )
        return known[ext] ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
    }

    private fun toggleSelection(uri: String) {
        val state = session() ?: return
        if (!state.selectedPaths.add(uri)) state.selectedPaths.remove(uri)
        adapter.notifyDataSetChanged()
    }

    private fun selectAll() {
        val state = session() ?: return
        adapter.items.forEach { state.selectedPaths.add(it.uri) }
        adapter.notifyDataSetChanged()
    }

    private fun copySelection(move: Boolean) {
        val state = session() ?: return
        val chosen = adapter.items.filter { state.selectedPaths.contains(it.uri) }
        if (chosen.isEmpty()) {
            Toast.makeText(requireContext(), "Select files first", Toast.LENGTH_SHORT).show()
            return
        }
        (activity as? TabbedBrowserActivity)?.clipboardViewModel?.copy(
            chosen.map { TabClipboardItem(it.uri, it.name, it.directory) }, move
        )
        Toast.makeText(requireContext(), if (move) "Ready to move in another tab" else "Ready to paste in another tab", Toast.LENGTH_SHORT).show()
    }

    private fun extractSelectedToOtherTab() {
        val host = activity as? TabbedBrowserActivity ?: return
        val state = session() ?: return
        val chosen = adapter.items.filter { state.selectedPaths.contains(it.uri) && !it.directory && it.name.lowercase().endsWith(".zip") }
        if (chosen.size != 1) {
            Toast.makeText(requireContext(), "Select one ZIP archive", Toast.LENGTH_SHORT).show()
            return
        }
        val target = host.otherTabTarget(sessionId)
        if (target == null) {
            Toast.makeText(requireContext(), "Open a second tab first", Toast.LENGTH_SHORT).show()
            return
        }
        val archive = chosen.first()
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val failure = withContext(Dispatchers.IO) {
                runCatching { ArchiveExtractToTab.extractZip(appContext, archive.uri, target.second) }.exceptionOrNull()
            }
            if (failure == null) {
                host.refreshTab(target.first)
                Toast.makeText(requireContext(), "Extracted to the other tab", Toast.LENGTH_LONG).show()
            } else {
                promptZipPassword(archive, target.first, target.second, failure)
            }
        }
    }

    private fun promptZipPassword(archive: TabFileNode, targetId: Long, destination: String, cause: Throwable) {
        val input = EditText(requireContext()).apply {
            hint = "Password (leave blank if not encrypted)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(requireContext())
            .setTitle("ZIP extraction failed")
            .setMessage("The archive may be password-protected. Try its password.")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Retry") { _, _ ->
                val password = input.text?.toString().orEmpty()
                val appContext = requireContext().applicationContext
                viewLifecycleOwner.lifecycleScope.launch {
                    val error = withContext(Dispatchers.IO) {
                        runCatching { ArchiveExtractToTab.extractZip(appContext, archive.uri, destination, password) }.exceptionOrNull()
                    }
                    if (error == null) {
                        (activity as? TabbedBrowserActivity)?.refreshTab(targetId)
                        Toast.makeText(requireContext(), "Extracted to the other tab", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(requireContext(), error.message ?: "Could not extract ZIP", Toast.LENGTH_LONG).show()
                    }
                }
            }.show()
    }

    private fun refresh() {
        session()?.firstVisiblePosition = 0
        loadDirectory()
    }

    private fun saveScroll() {
        val state = session() ?: return
        state.firstVisiblePosition = (recycler.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition()?.coerceAtLeast(0) ?: 0
        (activity as? TabbedBrowserActivity)?.onPanelSessionChanged(state)
    }

    private fun actionButton(label: String, action: () -> Unit) = TextView(requireContext()).apply {
        text = label
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(Color.rgb(32, 111, 177))
        setPadding(8, 12, 8, 12)
        setOnClickListener { action() }
    }

    private class NodeAdapter(
        private val onClick: (TabFileNode) -> Unit,
        private val onLongClick: (TabFileNode) -> Boolean,
        private val isSelected: (String) -> Boolean
    ) : RecyclerView.Adapter<NodeAdapter.Holder>() {
        var items: List<TabFileNode> = emptyList()
            private set

        fun submit(value: List<TabFileNode>) {
            items = value
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val context = parent.context
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(12, 8, 12, 8)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.rgb(17, 29, 44))
                    cornerRadius = 16f
                    setStroke(1, Color.rgb(42, 62, 83))
                }
            }
            val iconColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            val icon = FileTypeIconView(context)
            val extension = TextView(context).apply {
                textSize = 8f
                setTextColor(Color.rgb(155, 184, 211))
                gravity = Gravity.CENTER
                maxLines = 1
            }
            iconColumn.addView(icon, LinearLayout.LayoutParams(38, 38))
            iconColumn.addView(extension)
            row.addView(iconColumn, LinearLayout.LayoutParams(52, 52))
            val details = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(8, 0, 4, 0)
            }
            val title = TextView(context).apply {
                textSize = 14f
                setTextColor(Color.rgb(236, 245, 255))
                maxLines = 1
            }
            val detail = TextView(context).apply {
                textSize = 10f
                setTextColor(Color.rgb(151, 174, 198))
                maxLines = 1
            }
            details.addView(title)
            details.addView(detail)
            row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            return Holder(row, icon, extension, title, detail)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            val ext = item.name.substringAfterLast('.', "").lowercase()
            holder.icon.setFileType(ext, item.directory)
            holder.extension.text = if (item.directory) "FOLDER" else ".${ext.ifBlank { "FILE" }.uppercase()}"
            holder.title.text = item.name
            holder.detail.text = if (item.directory) "Folder" else "${item.size} bytes"
            holder.itemView.alpha = if (isSelected(item.uri)) 0.68f else 1f
            holder.itemView.setOnClickListener { onClick(item) }
            holder.itemView.setOnLongClickListener { onLongClick(item) }
        }

        override fun getItemCount(): Int = items.size

        class Holder(
            view: View,
            val icon: FileTypeIconView,
            val extension: TextView,
            val title: TextView,
            val detail: TextView
        ) : RecyclerView.ViewHolder(view)
    }
}
