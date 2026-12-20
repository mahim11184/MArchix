package dev.mahim.marchix

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class TabSession(
    val id: Long,
    val paths: MutableList<String>,
    val selectedPaths: MutableSet<String> = linkedSetOf(),
    var firstVisiblePosition: Int = 0
) {
    val currentPath: String get() = paths.lastOrNull().orEmpty()
}

object TabSessionStore {
    private const val PREFS = "marchix_tab_browser"
    private const val KEY_TABS = "open_tabs"

    fun load(context: Context, defaultPath: String): MutableList<TabSession> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TABS, null)
        if (raw.isNullOrBlank()) return defaults(defaultPath)
        return try {
            val array = JSONArray(raw)
            val result = mutableListOf<TabSession>()
            for (i in 0 until minOf(array.length(), 5)) {
                val item = array.getJSONObject(i)
                val pathsJson = item.optJSONArray("paths") ?: JSONArray()
                val paths = mutableListOf<String>()
                for (j in 0 until pathsJson.length()) pathsJson.optString(j).takeIf { it.isNotBlank() }?.let(paths::add)
                if (paths.isEmpty()) paths.add(defaultPath)
                val selected = linkedSetOf<String>()
                val selectedJson = item.optJSONArray("selected") ?: JSONArray()
                for (j in 0 until selectedJson.length()) selectedJson.optString(j).takeIf { it.isNotBlank() }?.let(selected::add)
                result += TabSession(item.optLong("id", i + 1L), paths, selected, item.optInt("scroll", 0).coerceAtLeast(0))
            }
            when {
                result.isEmpty() -> defaults(defaultPath)
                result.size == 1 -> result.apply {
                    add(TabSession((first().id + 1L), mutableListOf(defaultPath)))
                }
                else -> result.take(2).toMutableList()
            }
        } catch (_: Exception) { defaults(defaultPath) }
    }

    private fun defaults(path: String) = mutableListOf(
        TabSession(1L, mutableListOf(path)),
        TabSession(2L, mutableListOf(path))
    )

    fun save(context: Context, sessions: List<TabSession>) {
        val array = JSONArray()
        sessions.take(2).forEach { session ->
            val item = JSONObject()
            item.put("id", session.id)
            item.put("paths", JSONArray(session.paths))
            item.put("selected", JSONArray(session.selectedPaths.toList()))
            item.put("scroll", session.firstVisiblePosition)
            array.put(item)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TABS, array.toString()).apply()
    }
}
