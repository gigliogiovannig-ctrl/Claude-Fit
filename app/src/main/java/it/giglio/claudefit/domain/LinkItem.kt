package it.giglio.claudefit.domain

enum class LinkGroup(val label: String) {
    MEASURES("Misure"),
    NOTIFICATIONS("Notifiche"),
    AUDIO("Audio"),
}

/** Tutto ciò che si può collegare o scollegare tra telefono e orologio. I nomi sono salvati nelle preferenze. */
enum class LinkItem(val group: LinkGroup, val label: String, val note: String? = null, val defaultOn: Boolean = true) {
    BATTERY(LinkGroup.MEASURES, "Batteria"),
    ACTIVITY(LinkGroup.MEASURES, "Passi, distanza e calorie"),
    LIVE_HEART(LinkGroup.MEASURES, "Misura del battito", "Misura ora e sessioni"),
    HEART_HISTORY(LinkGroup.MEASURES, "Storico battito"),
    OXYGEN_HISTORY(LinkGroup.MEASURES, "Saturazione", "Storico e Misura ora"),
    OXYGEN_AUTO(LinkGroup.MEASURES, "Saturazione automatica", "Una misura ogni 30 minuti, anche di notte"),
    STRESS_HISTORY(LinkGroup.MEASURES, "Stress", "Storico e Misura ora"),
    SLEEP(LinkGroup.MEASURES, "Sonno"),

    CALLS(LinkGroup.NOTIFICATIONS, "Chiamate", "Avviso con il nome di chi chiama", defaultOn = false),
    SMS(LinkGroup.NOTIFICATIONS, "SMS", defaultOn = false),
    WHATSAPP(LinkGroup.NOTIFICATIONS, "WhatsApp", defaultOn = false),
    TELEGRAM(LinkGroup.NOTIFICATIONS, "Telegram", defaultOn = false),
    INSTAGRAM(LinkGroup.NOTIFICATIONS, "Instagram", defaultOn = false),
    FACEBOOK(LinkGroup.NOTIFICATIONS, "Facebook e Messenger", defaultOn = false),
    EMAIL(LinkGroup.NOTIFICATIONS, "Email", defaultOn = false),
    OTHER_APPS(LinkGroup.NOTIFICATIONS, "Tutte le altre app", defaultOn = false),

    MEDIA_AUDIO(LinkGroup.AUDIO, "Audio multimediale", "Musica, video e suoni delle app", defaultOn = false),
    CALL_AUDIO(LinkGroup.AUDIO, "Audio delle chiamate", "Voce e microfono dell'orologio", defaultOn = false);

    companion object {
        fun of(group: LinkGroup) = entries.filter { it.group == group }

        fun history(kind: HealthKind): LinkItem = when (kind) {
            HealthKind.HEART_RATE -> HEART_HISTORY
            HealthKind.OXYGEN -> OXYGEN_HISTORY
            HealthKind.STRESS -> STRESS_HISTORY
        }

        /** La voce che permette "Misura ora". */
        fun measure(kind: HealthKind): LinkItem = if (kind == HealthKind.HEART_RATE) LIVE_HEART else history(kind)

        val HISTORY: Set<LinkItem> = HealthKind.entries.map(::history).toSet() + SLEEP
    }
}
