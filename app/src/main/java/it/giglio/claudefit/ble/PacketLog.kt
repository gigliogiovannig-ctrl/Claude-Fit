package it.giglio.claudefit.ble

import it.giglio.claudefit.protocol.toHex
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LogEntry(val id: Long, val timeMillis: Long, val source: String, val text: String)

/** Ultimi pacchetti grezzi ed eventi, solo in memoria. Non registra indirizzi o numeri di serie. */
class PacketLog(private val capacity: Int = 1_000) {
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    fun packet(source: String, data: ByteArray) = add(source, if (data.isEmpty()) "(vuoto)" else data.toHex())
    fun event(text: String) = add("evento", text)
    fun clear() { _entries.value = emptyList() }

    private fun add(source: String, text: String) {
        val now = System.currentTimeMillis()
        _entries.update { (it + LogEntry((it.lastOrNull()?.id ?: 0) + 1, now, source, text)).takeLast(capacity) }
    }
}
