package it.giglio.claudefit

import it.giglio.claudefit.update.AppUpdater
import it.giglio.claudefit.update.AppVersion
import it.giglio.claudefit.update.UpdateState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.concurrent.thread

/** Finto GitHub in locale: risponde solo ai percorsi in [pages] e reindirizza "latest" come quello vero. */
private class FakeReleases(val pages: MutableMap<String, ByteArray> = mutableMapOf()) {
    private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val url = "http://127.0.0.1:${socket.localPort}/releases"
    val requests = mutableListOf<String>()

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                try {
                    socket.accept().use { client ->
                        val reader = client.getInputStream().bufferedReader()
                        val path = reader.readLine().split(" ")[1].removePrefix("/releases/")
                        while (!reader.readLine().isNullOrEmpty()) Unit
                        synchronized(requests) { requests += path }
                        val body = pages[path]
                        val head = when {
                            path == LATEST && pages[MOVED] != null -> "302 Found\r\nLocation: $url/$MOVED\r\nContent-Length: 0"
                            body != null -> "200 OK\r\nContent-Length: ${body.size}"
                            else -> "404 Not Found\r\nContent-Length: 0"
                        }
                        client.getOutputStream().apply {
                            write("HTTP/1.1 $head\r\nConnection: close\r\n\r\n".toByteArray())
                            if (body != null) write(body)
                            flush()
                        }
                    }
                } catch (e: java.io.IOException) {
                    // Socket chiuso a fine test.
                }
            }
        }
    }

    fun publish(code: Int, apk: ByteArray, hash: String = sha256(apk)) {
        pages[MOVED] = "versionCode=$code\nversionName=1.1.0\nsha256=$hash\n".toByteArray()
        pages["download/build-$code/claude-fit.apk"] = apk
    }

    fun close() = socket.close()

    companion object {
        const val LATEST = "latest/download/version.properties"
        const val MOVED = "assets/version.properties"
        fun sha256(data: ByteArray) =
            MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
    }
}

class UpdaterTest {
    @get:Rule val temp = TemporaryFolder()
    private val server = FakeReleases()
    private val apk = ByteArray(300_000) { (it * 31).toByte() }
    private val folder by lazy { File(temp.root, "update") }

    @After fun close() = server.close()

    private fun updater(current: Int) = AppUpdater(folder, current, server.url)

    @Test fun `scarica e verifica la versione nuova`() = runBlocking {
        server.publish(7, apk)
        val updater = updater(current = 6)
        assertArrayEquals(apk, updater.prepare()!!.readBytes())
        assertEquals(7, (updater.state.value as UpdateState.Ready).version.code)
    }

    @Test fun `non riscarica un APK gia pronto`() = runBlocking {
        server.publish(7, apk)
        val updater = updater(current = 6)
        updater.prepare()
        assertNotNull(updater.prepare())
        assertEquals(1, server.requests.count { it.endsWith(".apk") })
    }

    @Test fun `stessa versione o precedente non scarica nulla`() = runBlocking {
        server.publish(7, apk)
        for (current in listOf(7, 8)) {
            val updater = updater(current)
            assertNull(updater.prepare())
            assertEquals(UpdateState.UpToDate, updater.state.value)
        }
        assertEquals(0, server.requests.count { it.endsWith(".apk") })
    }

    @Test fun `APK diverso da quello pubblicato viene scartato`() = runBlocking {
        server.publish(7, apk, hash = "0".repeat(64))
        val updater = updater(current = 6)
        assertNull(updater.prepare())
        assertTrue(updater.state.value is UpdateState.Failed)
        assertTrue(folder.listFiles().orEmpty().isEmpty())
    }

    @Test fun `senza release segnala il problema e si puo riprovare`() = runBlocking {
        val updater = updater(current = 6)
        assertNull(updater.prepare())
        assertTrue((updater.state.value as UpdateState.Failed).reason.contains("pubblic"))
        server.publish(7, apk)
        assertNotNull(updater.prepare())
    }

    @Test fun `senza connessione segnala il problema`() = runBlocking {
        // Porta chiusa e mai in ascolto: chiudere il server mentre attende può ancora accettare una connessione.
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        val updater = AppUpdater(folder, 6, "http://127.0.0.1:$port/releases")
        assertNull(updater.prepare())
        assertEquals(UpdateState.Failed("Nessuna connessione a Internet."), updater.state.value)
    }

    @Test fun `file versione incompleto viene rifiutato`() {
        val hash = "a".repeat(64)
        assertEquals(AppVersion(7, "1.1.0", hash), AppVersion.parse("versionCode=7\nversionName=1.1.0\nsha256=$hash"))
        assertNull(AppVersion.parse("versionName=1.1.0\nsha256=$hash"))
        assertNull(AppVersion.parse("versionCode=7\nversionName=1.1.0\nsha256=abc"))
        assertNull(AppVersion.parse("<html>Not found</html>"))
    }
}
