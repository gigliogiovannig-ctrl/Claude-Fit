package it.giglio.claudefit.domain

object WatchAudio {
    private val SUFFIX = Regex("[ _-]+(audio|call|phone|bt|ble|le|edr)$")

    /**
     * La parte audio dell'orologio può comparire come secondo dispositivo, con un altro indirizzo e un nome
     * quasi uguale. Il confronto è stretto: non deve mai toccare cuffie o altoparlanti.
     */
    fun sameDevice(watchName: String, audioName: String): Boolean = core(watchName) == core(audioName)

    private fun core(name: String) = name.trim().lowercase().replace(SUFFIX, "")
}

/** Limita i tentativi ripetuti: al massimo [max] ogni [windowMillis]. */
class RetryLimit(private val max: Int, private val windowMillis: Long) {
    private val times = ArrayDeque<Long>()

    fun allow(now: Long): Boolean {
        while (times.isNotEmpty() && now - times.first() >= windowMillis) times.removeFirst()
        if (times.size >= max) return false
        times.addLast(now)
        return true
    }

    fun reset() = times.clear()
}
