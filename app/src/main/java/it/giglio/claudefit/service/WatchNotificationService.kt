package it.giglio.claudefit.service

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import it.giglio.claudefit.ClaudeFitApp
import it.giglio.claudefit.domain.LinkGroup
import it.giglio.claudefit.domain.LinkItem
import it.giglio.claudefit.domain.NotificationRules
import it.giglio.claudefit.protocol.WatchCommand
import it.giglio.claudefit.protocol.WatchMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Inoltra all'orologio solo le notifiche selezionate. Il testo non viene salvato né scritto nel log. */
class WatchNotificationService : NotificationListenerService() {
    private val app get() = application as ClaudeFitApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Una coda sola: mantiene l'ordine, per esempio tra inizio e fine di una chiamata. */
    private val outgoing = Channel<List<Int>>(capacity = 20, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Ultimo testo inoltrato per ogni notifica: molte app la ripubblicano identica. */
    private val sent = mutableMapOf<String, String>()
    private var ringing: String? = null

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            for (payload in outgoing) app.client.send(WatchCommand.SEND_MESSAGE, payload)
        }
    }

    override fun onListenerConnected() {
        // Dopo un riavvio del telefono l'orologio si ricollega senza aprire l'app.
        if (LinkItem.of(LinkGroup.NOTIFICATIONS).any(app.links::isOn)) app.connectIfNeeded()
        if (app.autoOxygenOn) AutoOxygenService.schedule(app)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap) {
        if (sbn.packageName == packageName) return
        val notification = sbn.notification
        val incoming = notification.category == Notification.CATEGORY_CALL && isIncoming(notification)
        if (sbn.key == ringing) {
            if (!incoming) endCall() // risposto dal telefono
            return
        }
        val item = NotificationRules.classify(sbn.packageName, notification.category, Telephony.Sms.getDefaultSmsPackage(this))
        if (!app.links.isOn(item)) return

        val ranking = Ranking()
        val ranked = rankingMap.getRanking(sbn.key, ranking)
        // Rispetta "Non disturbare".
        if (ranked && !ranking.matchesInterruptionFilter()) return
        val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        if (notification.category == Notification.CATEGORY_CALL) {
            if (!incoming) return
            ringing = sbn.key
            outgoing.trySend(WatchMessage.incomingCall(title))
            return
        }

        if (ranked && ranking.importance < NotificationManager.IMPORTANCE_DEFAULT) return
        if (notification.flags and SKIPPED_FLAGS != 0) return
        if (notification.extras.getInt(Notification.EXTRA_PROGRESS_MAX) > 0) return
        val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val content = "$title\n$text"
        if (sent.put(sbn.key, content) == content) return
        outgoing.trySend(WatchMessage.message(item, title, text))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        sent.remove(sbn.key)
        if (sbn.key == ringing) endCall()
    }

    private fun endCall() {
        ringing = null
        outgoing.trySend(WatchMessage.callEnded)
    }

    /** Una chiamata che squilla può aprirsi a schermo intero; una già in corso no. */
    private fun isIncoming(n: Notification): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && n.extras.containsKey(Notification.EXTRA_CALL_TYPE)) {
            n.extras.getInt(Notification.EXTRA_CALL_TYPE) == Notification.CallStyle.CALL_TYPE_INCOMING
        } else {
            n.fullScreenIntent != null
        }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val SKIPPED_FLAGS =
            Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_GROUP_SUMMARY

        fun component(context: Context) = ComponentName(context, WatchNotificationService::class.java)

        fun isAllowed(context: Context): Boolean =
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
    }
}
