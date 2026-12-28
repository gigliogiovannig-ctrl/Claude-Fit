package it.giglio.claudefit.service

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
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
import it.giglio.claudefit.data.AutoOxygen
import kotlinx.coroutines.launch

/** Tiene viva l'app, e quindi il collegamento, tra una misura automatica e l'altra. Le misure partono da [AutoOxygenReceiver]. */
class AutoOxygenService : Service() {
    private val app get() = application as ClaudeFitApp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Saturazione automatica", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_oxygen)
            .setContentTitle("Saturazione automatica")
            .setContentText("Una misura ogni 30 minuti. Si spegne in Cosa collegare.")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0,
            )
        } catch (e: RuntimeException) {
            // Permesso revocato o avvio negato da Android.
            app.client.log.event("Saturazione automatica non avviata: ${e.javaClass.simpleName}")
            stopSelf()
            return START_NOT_STICKY
        }
        // Dopo un riavvio deciso da Android le impostazioni possono essere cambiate.
        if (!app.autoOxygenOn) {
            stopSelf()
            return START_NOT_STICKY
        }
        app.connectIfNeeded()
        schedule(this)
        return START_STICKY
    }

    companion object {
        private const val CHANNEL = "auto_oxygen"
        private const val NOTIFICATION_ID = 2

        /** Allinea servizio e sveglia alla scelta dell'utente. Da chiamare con l'app aperta. */
        fun update(app: ClaudeFitApp) {
            val service = Intent(app, AutoOxygenService::class.java)
            if (!app.autoOxygenOn) {
                app.getSystemService(AlarmManager::class.java).cancel(alarm(app))
                app.stopService(service)
                return
            }
            schedule(app)
            try {
                ContextCompat.startForegroundService(app, service)
            } catch (e: IllegalStateException) {
                // Android vieta l'avvio in secondo piano: la sveglia resta comunque attiva.
                app.client.log.event("Saturazione automatica: servizio non avviato")
            }
        }

        /** Sveglia non esatta: funziona a telefono fermo e non richiede permessi. */
        fun schedule(context: Context) {
            context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, AutoOxygen.next(System.currentTimeMillis()), alarm(context),
            )
        }

        private fun alarm(context: Context) = PendingIntent.getBroadcast(
            context, 0, Intent(context, AutoOxygenReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

class AutoOxygenReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as ClaudeFitApp
        if (!app.autoOxygenOn) return
        AutoOxygenService.schedule(app)
        app.connectIfNeeded()
        // Senza, il telefono si riaddormenta prima del risultato.
        val wakeLock = app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ClaudeFit:saturazione")
            .apply { acquire(AutoOxygen.MAX_MILLIS) }
        app.scope.launch {
            try {
                app.client.log.event("Saturazione automatica: ${app.autoOxygen.run()}")
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
            }
        }
    }
}
