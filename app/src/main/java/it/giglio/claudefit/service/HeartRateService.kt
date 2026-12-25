package it.giglio.claudefit.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import it.giglio.claudefit.ClaudeFitApp
import it.giglio.claudefit.MainActivity
import it.giglio.claudefit.R
import it.giglio.claudefit.ble.LinkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Tiene attiva la sessione di battito anche a schermo spento. */
class HeartRateService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as ClaudeFitApp
    private var wakeLock: PowerManager.WakeLock? = null
    private var observing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            scope.launch {
                app.recorder.stop()
                ServiceCompat.stopForeground(this@HeartRateService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        createChannel()
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification("Avvio della misura…"),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
            )
        } catch (e: RuntimeException) {
            // Permesso revocato o avvio negato da Android.
            app.client.log.event("Sessione non avviata: ${e.javaClass.simpleName}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ClaudeFit:battito")
                .apply { acquire(MAX_WAKE_MILLIS) }
        }
        scope.launch { app.recorder.start() }
        observe()
        return START_NOT_STICKY
    }

    private fun observe() {
        if (observing) return
        observing = true
        scope.launch {
            combine(app.recorder.live, app.client.state) { live, state ->
                val last = live?.samples?.lastOrNull()
                when {
                    state != LinkState.Connected -> "Orologio non connesso: nuovo tentativo in corso"
                    last == null -> "In attesa del battito…"
                    !last.isValid -> "Contatto assente: sistema l'orologio al polso"
                    else -> "${last.bpm} bpm"
                }
            }.distinctUntilChanged().collect { text ->
                // Senza permesso notifiche Android la ignora; la sessione continua.
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
            }
        }
    }

    private fun notification(text: String): Notification {
        val immutable = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), immutable)
        val stop = PendingIntent.getService(this, 1, intent(this, ACTION_STOP), immutable)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_pulse)
            .setContentTitle("Sessione di battito in corso")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Termina", stop)
            .build()
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Sessione di battito", NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_START = "it.giglio.claudefit.START"
        private const val ACTION_STOP = "it.giglio.claudefit.STOP"
        private const val CHANNEL = "session"
        private const val NOTIFICATION_ID = 1
        private const val MAX_WAKE_MILLIS = 12 * 60 * 60 * 1000L

        private fun intent(context: Context, action: String) = Intent(context, HeartRateService::class.java).setAction(action)

        fun start(context: Context) = ContextCompat.startForegroundService(context, intent(context, ACTION_START))

        fun stop(context: Context) {
            context.startService(intent(context, ACTION_STOP))
        }
    }
}
