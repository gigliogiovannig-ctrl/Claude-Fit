package it.giglio.claudefit.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.StringReader
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Properties
import kotlin.coroutines.coroutineContext

/** Versione pubblicata, letta dal file version.properties che la CI allega a ogni release. */
data class AppVersion(val code: Int, val name: String, val sha256: String) {
    val label get() = "$name ($code)"

    companion object {
        private val SHA256 = Regex("[0-9a-f]{64}")

        fun parse(text: String): AppVersion? {
            val values = try {
                Properties().apply { load(StringReader(text)) }
            } catch (e: IllegalArgumentException) {
                return null
            }
            val code = values.getProperty("versionCode")?.trim()?.toIntOrNull() ?: return null
            val name = values.getProperty("versionName")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val hash = values.getProperty("sha256")?.trim()?.lowercase()?.takeIf(SHA256::matches) ?: return null
            return AppVersion(code, name, hash)
        }
    }
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Downloading(val version: AppVersion, val percent: Int) : UpdateState
    data class Ready(val version: AppVersion) : UpdateState
    data class Failed(val reason: String) : UpdateState
}

/**
 * Unico punto dell'app che usa Internet, e solo quando l'utente preme "Aggiorna app".
 * Scarica dalle release GitHub; l'installazione resta ad Android, che accetta solo APK con la stessa firma.
 */
class AppUpdater(
    private val folder: File,
    private val currentCode: Int,
    private val releases: String = "https://github.com/gigliogiovannig-ctrl/Claude-Fit/releases",
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** Restituisce l'APK verificato da installare, o null se non c'è nulla da installare. */
    suspend fun prepare(): File? {
        if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading) return null
        _state.value = UpdateState.Checking
        return try {
            withContext(Dispatchers.IO) { fetch() }
        } catch (e: CancellationException) {
            _state.value = UpdateState.Idle
            throw e
        } catch (e: IOException) {
            _state.value = UpdateState.Failed(reason(e))
            null
        }
    }

    private suspend fun fetch(): File? {
        val text = open("$releases/latest/download/version.properties") { it.inputStream.bufferedReader().readText() }
        val version = AppVersion.parse(text) ?: throw InvalidUpdateException()
        if (version.code <= currentCode) {
            folder.deleteRecursively()
            _state.value = UpdateState.UpToDate
            return null
        }
        val apk = File(folder, "claude-fit-${version.code}.apk")
        if (!apk.exists() || sha256(apk) != version.sha256) {
            folder.deleteRecursively()
            folder.mkdirs()
            // L'indirizzo contiene il numero di build: resta coerente anche se intanto esce un'altra versione.
            download("$releases/download/build-${version.code}/claude-fit.apk", apk, version)
            if (sha256(apk) != version.sha256) {
                apk.delete()
                throw InvalidUpdateException()
            }
        }
        _state.value = UpdateState.Ready(version)
        return apk
    }

    private suspend fun download(url: String, target: File, version: AppVersion) {
        _state.value = UpdateState.Downloading(version, 0)
        open(url) { connection ->
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        done += count
                        if (total > 0) _state.value = UpdateState.Downloading(version, (done * 100 / total).toInt())
                    }
                }
            }
        }
    }

    private inline fun <T> open(url: String, read: (HttpURLConnection) -> T): T {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MILLIS
        connection.readTimeout = TIMEOUT_MILLIS
        connection.useCaches = false
        try {
            return when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> read(connection)
                HttpURLConnection.HTTP_NOT_FOUND -> throw FileNotFoundException(url)
                else -> throw IOException("HTTP $code")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun reason(e: IOException) = when (e) {
        is InvalidUpdateException -> "File di aggiornamento non valido: riprova più tardi."
        is FileNotFoundException -> "Nessuna versione pubblicata, oppure il repo GitHub non è pubblico."
        is UnknownHostException, is ConnectException -> "Nessuna connessione a Internet."
        is SocketTimeoutException -> "GitHub non risponde: riprova."
        else -> "Aggiornamento non riuscito: ${e.message ?: e.javaClass.simpleName}"
    }

    private class InvalidUpdateException : IOException()

    private companion object {
        const val TIMEOUT_MILLIS = 20_000
    }
}
