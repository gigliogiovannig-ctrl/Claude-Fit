package it.giglio.claudefit

import android.app.Application
import androidx.room.Room
import it.giglio.claudefit.ble.AudioGuard
import it.giglio.claudefit.ble.BlePermissions
import it.giglio.claudefit.ble.DeviceScanner
import it.giglio.claudefit.ble.LinkState
import it.giglio.claudefit.ble.WatchClient
import it.giglio.claudefit.data.AppDatabase
import it.giglio.claudefit.data.AutoOxygen
import it.giglio.claudefit.data.DevicePrefs
import it.giglio.claudefit.data.HealthHistory
import it.giglio.claudefit.data.HealthMeasurer
import it.giglio.claudefit.data.LinkPrefs
import it.giglio.claudefit.data.MeasurementEntity
import it.giglio.claudefit.data.SessionRecorder
import it.giglio.claudefit.domain.LinkItem
import it.giglio.claudefit.update.AppUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/** Contiene gli oggetti condivisi tra interfaccia e servizio in primo piano. */
class ClaudeFitApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val prefs by lazy { DevicePrefs(this) }
    val links by lazy { LinkPrefs(this) }
    val client by lazy { WatchClient(this, scope, links) }
    val audio by lazy { AudioGuard(this, scope, prefs, links) }
    val scanner by lazy { DeviceScanner(this, scope) }
    private val database by lazy {
        Room.databaseBuilder(this, AppDatabase::class.java, "claudefit.db")
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3).build()
    }
    val dao by lazy { database.sessions() }
    val measurements by lazy { database.measurements() }
    val sleep by lazy { database.sleep() }
    val history by lazy { HealthHistory(client, measurements, sleep, links, scope) { measurer.running } }
    val measurer by lazy { HealthMeasurer(client, scope) { measurements.save(listOf(MeasurementEntity.of(it))) } }
    val recorder by lazy { SessionRecorder(client, dao, scope) }
    val autoOxygen by lazy {
        AutoOxygen(
            client, measurer, { autoOxygenOn },
            sessionRunning = { client.heartRateRequested }, historyRunning = { history.sync.value.running },
        )
    }

    /** Spegnere "Saturazione" ferma anche la misura automatica. */
    val autoOxygenOn: Boolean
        get() = links.isOn(LinkItem.OXYGEN_AUTO) && links.isOn(LinkItem.OXYGEN_HISTORY) &&
            prefs.address != null && BlePermissions.granted(this)
    val updater by lazy { AppUpdater(File(cacheDir, "update"), BuildConfig.VERSION_CODE) }

    /** Collega l'orologio scelto, se non c'è già un collegamento attivo o in corso. */
    fun connectIfNeeded() {
        val address = prefs.address ?: return
        val state = client.state.value
        if (!BlePermissions.granted(this) || (state !is LinkState.Idle && state !is LinkState.Failed)) return
        history // legge lo storico a ogni collegamento, anche ad app chiusa
        client.connect(address)
    }
}
