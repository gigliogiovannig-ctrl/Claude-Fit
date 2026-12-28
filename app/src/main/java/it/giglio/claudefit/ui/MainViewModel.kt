package it.giglio.claudefit.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import it.giglio.claudefit.ClaudeFitApp
import it.giglio.claudefit.ble.BlePermissions
import it.giglio.claudefit.data.SessionEntity
import it.giglio.claudefit.data.toNights
import it.giglio.claudefit.domain.DaySummary
import it.giglio.claudefit.domain.HealthKind
import it.giglio.claudefit.domain.HeartSample
import it.giglio.claudefit.domain.LinkGroup
import it.giglio.claudefit.domain.LinkItem
import it.giglio.claudefit.domain.Measurement
import it.giglio.claudefit.domain.SessionCsv
import it.giglio.claudefit.domain.SleepNight
import it.giglio.claudefit.protocol.WatchCommand
import it.giglio.claudefit.service.AutoOxygenService
import it.giglio.claudefit.service.HeartRateService
import it.giglio.claudefit.service.WatchNotificationService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDate

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ClaudeFitApp
    val client = app.client
    val scanner = app.scanner
    val live = app.recorder.live
    val update = app.updater.state
    val historySync = app.history.sync
    val links = app.links.enabled
    val audio = app.audio.state
    val measuring = app.measurer.state
    val sessions: StateFlow<List<SessionEntity>?> =
        app.dao.observeFinished().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Notti salvate, dalla più recente. */
    val nights: StateFlow<List<SleepNight>?> =
        app.sleep.observeAll().map { it.toNights() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Si aggiorna da solo a mezzanotte. */
    val today: StateFlow<LocalDate> = flow {
        while (true) {
            emit(LocalDate.now())
            delay(30_000)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), LocalDate.now())

    private val _permissions = MutableStateFlow(BlePermissions.granted(app))
    val permissions: StateFlow<Boolean> = _permissions.asStateFlow()
    private val _hasDevice = MutableStateFlow(app.prefs.address != null)
    val hasDevice: StateFlow<Boolean> = _hasDevice.asStateFlow()
    private val _notificationAccess = MutableStateFlow(WatchNotificationService.isAllowed(app))
    val notificationAccess: StateFlow<Boolean> = _notificationAccess.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Chiamato quando l'app torna in primo piano o cambiano i permessi. */
    fun onResume() {
        _permissions.value = BlePermissions.granted(app)
        _notificationAccess.value = WatchNotificationService.isAllowed(app)
        app.connectIfNeeded()
        AutoOxygenService.update(app)
        app.history.refreshIfOld()
        app.audio.check()
    }

    fun setLink(item: LinkItem, on: Boolean) {
        if (item == LinkItem.LIVE_HEART && !on && live.value != null) {
            _message.value = "Termina prima la sessione in corso."
            return
        }
        // Un'altra lettura o uno spegnimento a metà rovinerebbero la misura.
        if (item.group == LinkGroup.MEASURES && measureBlocks()) return
        app.links.set(item, on)
        AutoOxygenService.update(app)
    }

    fun choose(address: String) {
        scanner.stop()
        app.prefs.address = address
        AutoOxygenService.update(app)
        _hasDevice.value = true
        client.connect(address)
        app.audio.check()
    }

    fun forget() {
        if (live.value != null) {
            _message.value = "Termina prima la sessione in corso."
            return
        }
        app.prefs.address = null
        AutoOxygenService.update(app)
        _hasDevice.value = false
        client.disconnect()
    }

    fun startSession() {
        if (!measureBlocks()) HeartRateService.start(app)
    }

    fun measure(kind: HealthKind) {
        if (live.value != null) {
            _message.value = "Termina prima la sessione in corso."
            return
        }
        app.measurer.start(kind)
    }

    fun cancelMeasure() = app.measurer.cancel()

    private fun measureBlocks(): Boolean {
        if (!app.measurer.running) return false
        _message.value = "Attendi la fine della misura in corso."
        return true
    }

    fun stopSession() = HeartRateService.stop(app)

    fun findWatch() {
        viewModelScope.launch {
            _message.value = client.send(WatchCommand.FIND_WATCH) ?: "Inviato: l'orologio dovrebbe vibrare."
        }
    }

    fun healthDays(kind: HealthKind): Flow<List<DaySummary>> =
        app.measurements.observeDays(kind).map { days -> days.map { it.toDomain() } }

    fun healthDay(kind: HealthKind, date: LocalDate): Flow<List<Measurement>> =
        app.measurements.observeDay(kind, date.toEpochDay()).map { values -> values.map { it.toDomain() } }

    fun refreshHistory() {
        if (live.value != null) {
            _message.value = "Termina prima la sessione in corso."
            return
        }
        if (!measureBlocks()) app.history.refresh()
    }

    /** Cerca, scarica e propone ad Android l'installazione dell'ultima versione. */
    fun updateApp() {
        viewModelScope.launch {
            if (sessionBlocksUpdate()) return@launch
            val apk = app.updater.prepare() ?: return@launch
            // La sessione può essere partita durante il download.
            if (sessionBlocksUpdate()) return@launch
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", apk)
            try {
                app.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (e: ActivityNotFoundException) {
                _message.value = "Android non ha aperto l'installazione."
            }
        }
    }

    /** L'installazione chiude l'app e interromperebbe la misura. */
    private fun sessionBlocksUpdate(): Boolean {
        if (live.value == null) return false
        _message.value = "Termina prima la sessione in corso."
        return true
    }

    suspend fun samples(id: Long): List<HeartSample> = app.dao.samples(id).map { it.toDomain() }

    fun delete(id: Long) {
        viewModelScope.launch { app.dao.delete(id) }
    }

    /** Crea il CSV nella cache e restituisce l'intent di condivisione, o null se non riesce. */
    suspend fun exportCsv(session: SessionEntity): Intent? = try {
        val file = withContext(Dispatchers.IO) {
            val folder = File(app.cacheDir, "export").apply { deleteRecursively(); mkdirs() }
            File(folder, "battito_${fileDate(session.startedAt)}.csv")
                .apply { writeText(SessionCsv.build(session.startedAt, samples(session.id))) }
        }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        Intent(Intent.ACTION_SEND)
            .setType("text/csv")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .apply { clipData = android.content.ClipData.newRawUri(file.name, uri) }
    } catch (e: IOException) {
        _message.value = "Esportazione non riuscita: spazio insufficiente?"
        null
    }

    fun messageShown() { _message.value = null }
}
