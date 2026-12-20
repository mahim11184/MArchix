package dev.mahim.marchix

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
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
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import kotlinx.coroutines.launch

class TabbedBrowserActivity : FragmentActivity() {
    internal val clipboardViewModel: ClipboardViewModel by viewModels()
    private lateinit var sessions: MutableList<TabSession>
    private lateinit var pager: ViewPager2
    private lateinit var tabs: TabLayout
    private lateinit var pasteBar: LinearLayout
    private lateinit var adapter: TabsAdapter
    private var nextId = 3L
    private var pendingSafFolder: String? = null

    private val folderPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val expected = pendingSafFolder
        pendingSafFolder = null
        if (result.resultCode != Activity.RESULT_OK || expected == null) return@registerForActivityResult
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
            if (grants == 0) {
                toast("Android did not grant folder access")
                return@registerForActivityResult
            }
            contentResolver.takePersistableUriPermission(tree, grants)
            activeSession()?.let { state ->
                state.paths.clear()
                state.paths.add(tree.toString())
                state.selectedPaths.clear()
                state.firstVisiblePosition = 0
                onTabSessionChanged(state)
                adapter.fragmentAt(pager.currentItem)?.reload()
            }
        } catch (_: Exception) {
            toast("Could not save folder permission")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val storageRoot = Environment.getExternalStorageDirectory().absolutePath
        sessions = TabSessionStore.load(this, storageRoot)
        val hasSavedTabs = getSharedPreferences("marchix_tab_browser", MODE_PRIVATE).contains("open_tabs")
        if (!hasSavedTabs) intent.getStringExtra(EXTRA_START_PATH)?.takeIf { it.isNotBlank() }?.let { start ->
            sessions[0].paths.clear()
            sessions[0].paths.add(start)
        }
        nextId = (sessions.maxOfOrNull { it.id } ?: 2L) + 1L
        buildLayout()
        adapter = TabsAdapter()
        pager.adapter = adapter
        TabLayoutMediator(tabs, pager) { tab, position ->
            tab.text = tabLabel(sessions[position], position)
        }.attach()
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) = saveTabs()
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
                if (adapter.fragmentAt(pager.currentItem)?.navigateUp() != true) finish()
            }
        })
        saveTabs()
    }

    private fun buildLayout() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_ambient_backdrop)
        }
        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 8, 8, 4)
            background = getDrawable(R.drawable.bg_glass_panel)
        }
        toolbar.addView(TextView(this).apply {
            text = "MArchix • Tabs"
            textSize = 18f
            setTextColor(Color.WHITE)
            setPadding(8, 8, 8, 8)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        toolbar.addView(toolbarButton("+") { addTab() })
        toolbar.addView(toolbarButton("Close") { closeTab() })
        toolbar.addView(toolbarButton("Data") { pickSafFolder("data") })
        toolbar.addView(toolbarButton("OBB") { pickSafFolder("obb") })
        root.addView(toolbar)
        tabs = TabLayout(this).apply {
            setTabTextColors(Color.rgb(169, 190, 211), Color.WHITE)
            setSelectedTabIndicator(getDrawable(R.drawable.bg_glass_pill))
            setSelectedTabIndicatorGravity(TabLayout.INDICATOR_GRAVITY_STRETCH)
            setBackground(getDrawable(R.drawable.bg_glass_panel))
            elevation = 0f
        }
        root.addView(tabs, LinearLayout.LayoutParams(-1, -2))
        pager = ViewPager2(this).apply { offscreenPageLimit = 1 }
        root.addView(pager, LinearLayout.LayoutParams(-1, 0, 1f))
        pasteBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(14, 7, 14, 7)
            setBackground(getDrawable(R.drawable.bg_glass_panel))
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

    private fun toolbarButton(label: String, action: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(Color.rgb(133, 204, 255))
        setPadding(10, 12, 10, 12)
        installGlassPressScale()\n        setOnClickListener { action() }
    }

    private fun addTab() {
        if (sessions.size >= 5) {
            toast("Maximum of five tabs")
            return
        }
        val path = activeSession()?.currentPath ?: Environment.getExternalStorageDirectory().absolutePath
        sessions.add(TabSession(nextId++, mutableListOf(path)))
        adapter.notifyItemInserted(sessions.lastIndex)
        pager.setCurrentItem(sessions.lastIndex, true)
        saveTabs()
    }

    private fun closeTab() {
        if (sessions.size <= 1) {
            toast("Keep at least one tab open")
            return
        }
        val position = pager.currentItem
        sessions.removeAt(position)
        adapter.notifyItemRemoved(position)
        pager.setCurrentItem((position - 1).coerceAtLeast(0), false)
        saveTabs()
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
        if (sessions.size < 2) return null
        val index = sessions.indexOfFirst { it.id == sourceSessionId }
        if (index < 0) return null
        val target = sessions[(index + 1) % sessions.size]
        return target.id to target.currentPath
    }

    internal fun refreshTab(sessionId: Long) {
        val index = sessions.indexOfFirst { it.id == sessionId }
        if (index >= 0) adapter.fragmentAt(index)?.reload()
    }

    internal fun onTabSessionChanged(session: TabSession) {
        saveTabs()
        val position = sessions.indexOfFirst { it.id == session.id }
        if (position >= 0) tabs.getTabAt(position)?.text = tabLabel(session, position)
    }

    private fun tabLabel(session: TabSession, position: Int): String {
        val raw = session.currentPath
        val name = if (raw.startsWith("content://")) raw.substringAfterLast('/').takeLast(12)
        else Uri.parse(if (raw.startsWith("file://")) raw else "file://$raw").lastPathSegment ?: "Storage"
        return "${position + 1}: ${name.ifBlank { "Storage" }}"
    }

    private fun saveTabs() = TabSessionStore.save(this, sessions)
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onPause() {
        saveTabs()
        super.onPause()
    }

    companion object {
        const val EXTRA_START_PATH = "dev.mahim.marchix.extra.START_PATH"
    }

    private inner class TabsAdapter : FragmentStateAdapter(this@TabbedBrowserActivity) {
        private val activeFragments = mutableMapOf<Long, FileListFragment>()
        override fun getItemCount(): Int = sessions.size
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
