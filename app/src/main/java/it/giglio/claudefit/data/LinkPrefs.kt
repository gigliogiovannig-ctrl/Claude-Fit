package it.giglio.claudefit.data

import android.content.Context
import it.giglio.claudefit.domain.LinkItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Le scelte di "Cosa collegare". */
class LinkPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("links", Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(LinkItem.entries.filter { prefs.getBoolean(it.name, it.defaultOn) }.toSet())
    val enabled: StateFlow<Set<LinkItem>> = _enabled.asStateFlow()

    fun isOn(item: LinkItem): Boolean = item in enabled.value

    fun set(item: LinkItem, on: Boolean) {
        prefs.edit().putBoolean(item.name, on).apply()
        _enabled.update { if (on) it + item else it - item }
    }
}
