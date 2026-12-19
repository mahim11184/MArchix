package dev.mahim.marchix

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class TabClipboardItem(val uri: String, val name: String, val isDirectory: Boolean)
data class TabClipboardPayload(val items: List<TabClipboardItem>, val move: Boolean)

class ClipboardViewModel : ViewModel() {
    private val mutablePayload = MutableStateFlow<TabClipboardPayload?>(null)
    val payload: StateFlow<TabClipboardPayload?> = mutablePayload.asStateFlow()
    fun copy(items: List<TabClipboardItem>, move: Boolean) {
        mutablePayload.value = items.takeIf { it.isNotEmpty() }?.let { TabClipboardPayload(it, move) }
    }
    fun clear() { mutablePayload.value = null }
}
