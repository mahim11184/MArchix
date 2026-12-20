package dev.mahim.marchix

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.viewpager2.widget.ViewPager2
import androidx.viewpager2.adapter.FragmentStateAdapter
import kotlinx.coroutines.launch

/**
 * Two independent file panels. Swipe horizontally to switch between them.
 * Each panel retains its own current directory, navigation history and scroll.
 */
class TabbedBrowserActivity : FragmentActivity() {
    internal val clipboardViewModel: ClipboardViewModel by viewModels()
    private lateinit var sessions: MutableList<TabSession>
    private lateinit var pager: ViewPager2
    private lateinit var panelIndicator: TextView
    private lateinit var pasteBar: LinearLayout
    private lateinit var adapter: PanelsAdapter
    private var pendingSafFolder: String? = null

    private val folderPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val expected = pendingSafFolder
        pendingSafFolder = null
        if (result.resultCode != RESULT_OK || expected == null) return@registerForActivityResult
        val tree = result.data?.data ?: return@registerForActivityResult
        try {
            val folderName = if (expected == "data") "data" else "obb"
            val expectedId = "primary:Android/$folderName"
            val selectedId = DocumentsContract.getTreeDocumentId(tree)
            if (!selectedId.equals(expectedId, true)) {
                toast("Select the Android/$folderName folder itself")
                return@registerForActivityResult
            }
            val flags = result.data?.flags ?: 0
            val grants = flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            if ((grants and Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
                toast("Android did not grant read access")
                return@registerForActivityResult
            }
            contentResolver.takePersistableUriPermission(tree, grants)
            activeSession()?.let { state ->
                state.paths.clear()
                state.paths.add(tree.toString())
                state.selectedPaths.clear()
                state.firstVisiblePosition = 0
                onPanelSessionChanged(state)
                adapter.fragmentAt(pager.currentItem)?.reload()
            }
        } catch (_: Exception) {
            toast("Could not save folder permission")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val storageRoot = Environment.getExternalStorageDirectory().absolutePath
        sessions = TabSessionStore.load(this, storageRoot).take(2).toMutableList()
        while (sessions.size < 2) {
            val nextId = (sessions.maxOfOrNull { it.id } ?: 0L) + 1L
            sessions.add(TabSession(nextId, mutableListOf(storageRoot)))
        }
        intent.getStringExtra(EXTRA_START_PATH)?.takeIf { it.isNotBlank() }?.let { start ->
            val hasSavedPanels = getSharedPreferences("marchix_tab_browser", MODE_PRIVATE).contains("open_tabs")
            if (!hasSavedPanels) sessions[0].paths.apply { clear(); add(start) }
        }

        buildLayout()
        adapter = PanelsAdapter()
        pager.adapter = adapter
        pager.offscreenPageLimit = 1
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updatePanelIndicator()
                savePanels()
            }
        })

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                clipboardViewModel.payload.collect { payload ->
                    pasteBar.visibility = if (payload == null) View.GONE else View.VISIBLE
                    if (payload != null) {
                        (pasteBar.getChildAt(0) as TextView).text =
                            "${payload.items.size} item(s) ready • ${if (payload.move) "Move" else "Copy"}"
                    }
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (adapter.fragmentAt(pager.currentItem)?.navigateUp() == true) return
                if (pager.currentItem == 1) pager.setCurrentItem(0, true) else finish()
            }
        })
        updatePanelIndicator()
        savePanels()
    }

    private fun buildLayout() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_ambient_backdrop)
        }
        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(10, 8, 10, 4)
            background = getDrawable(R.drawable.bg_glass_panel)
        }
        toolbar.addView(TextView(this).apply {
            text = "MArchix • Dual panel"
            textSize = 17f
            setTextColor(Color.WHITE)
            setPadding(8, 8, 8, 8)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        toolbar.addView(toolbarButton("Data") { pickSafFolder("data") })
        toolbar.addView(toolbarButton("OBB") { pickSafFolder("obb") })
        root.addView(toolbar)

        panelIndicator = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.rgb(180, 211, 237))
            gravity = Gravity.CENTER
            setPadding(12, 8, 12, 8)
            background = getDrawable(R.drawable.bg_glass_panel)
        }
        root.addView(panelIndicator, LinearLayout.LayoutParams(-1, -2))

        pager = ViewPager2(this).apply {
            isUserInputEnabled = true
            offscreenPageLimit = 1
            setPageTransformer { page, position ->
                page.alpha = 1f - (kotlin.math.abs(position) * 0.12f).coerceAtMost(0.12f)
            }
        }
        root.addView(pager, LinearLayout.LayoutParams(-1, 0, 1f))

        pasteBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14, 7, 14, 7)
            background = getDrawable(R.drawable.bg_glass_panel)
            visibility = View.GONE
        }
        pasteBar.addView(TextView(this).apply {
            text = "Clipboard ready"
            textSize = 13f
            setTextColor(Color.rgb(205, 218, 233))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        pasteBar.addView(toolbarButton("Paste here") {
            adapter.fragmentAt(pager.currentItem)?.pasteClipboard()
        })
        root.addView(pasteBar)
        setContentView(root)
    }

    private fun updatePanelIndicator() {
        if (!::panelIndicator.isInitialized || !::pager.isInitialized) return
        panelIndicator.text = if (pager.currentItem == 0) {
            "LEFT PANEL   •   Swipe left to open the right panel  →"
        } else {
            "←   Swipe right to return to the left panel   •   RIGHT PANEL"
        }
    }

    private fun toolbarButton(label: String, action: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(Color.rgb(133, 204, 255))
        setPadding(10, 12, 10, 12)
        installGlassPressScale()
        setOnClickListener { action() }
    }

    private fun pickSafFolder(folder: String) {
        pendingSafFolder = folder
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                putExtra(
                    DocumentsContract.EXTRA_INITIAL_URI,
                    DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Android/$folder")
                )
            }
        }
        folderPicker.launch(intent)
    }

    internal fun session(id: Long): TabSession? = sessions.firstOrNull { it.id == id }
    internal fun activeSession(): TabSession? = sessions.getOrNull(pager.currentItem)
    internal fun clipboardPayload(): TabClipboardPayload? = clipboardViewModel.payload.value

    internal fun otherTabTarget(sourceSessionId: Long): Pair<Long, String>? {
        val targetIndex = if (sourceSessionId == sessions[0].id) 1 else 0
        val target = sessions.getOrNull(targetIndex) ?: return null
        return target.id to target.currentPath
    }

    internal fun refreshTab(sessionId: Long) {
        val index = sessions.indexOfFirst { it.id == sessionId }
        if (index >= 0) adapter.fragmentAt(index)?.reload()
    }

    internal fun onPanelSessionChanged(session: TabSession) {
        savePanels()
        updatePanelIndicator()
    }

    private fun savePanels() = TabSessionStore.save(this, sessions)
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onPause() {
        savePanels()
        super.onPause()
    }

    companion object {
        const val EXTRA_START_PATH = "dev.mahim.marchix.extra.START_PATH"
    }

    private inner class PanelsAdapter : FragmentStateAdapter(this@TabbedBrowserActivity) {
        private val activeFragments = mutableMapOf<Long, FileListFragment>()
        override fun getItemCount(): Int = 2
        override fun getItemId(position: Int): Long = sessions[position].id
        override fun containsItem(itemId: Long): Boolean = sessions.any { it.id == itemId }

        override fun createFragment(position: Int): Fragment {
            val session = sessions[position]
            return FileListFragment.newInstance(session.id).also { activeFragments[session.id] = it }
        }

        fun fragmentAt(position: Int): FileListFragment? {
            val session = sessions.getOrNull(position) ?: return null
            return activeFragments[session.id]
                ?: supportFragmentManager.findFragmentByTag("f${session.id}") as? FileListFragment
        }
    }
}
