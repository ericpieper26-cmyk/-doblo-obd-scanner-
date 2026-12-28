package de.dobloobd.core.transport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.net.SocketFactory

/**
 * TCP-Transport für WLAN-ELM327-Adapter (Standard: 192.168.0.10:35000).
 *
 * Auf Android muss [socketFactory] die Factory des WLAN-Netzwerks sein
 * (`Network.socketFactory`), sonst routet das System den Socket ggf. über Mobilfunk,
 * weil das Adapter-WLAN kein Internet hat. Sie wird bei jedem Verbindungsaufbau neu geholt:
 * Nach einem WLAN-Abbruch ist das alte Netzwerk ungültig (EPERM beim Binden).
 */
class TcpTransport(
    private val host: String,
    private val port: Int,
    private val connectTimeoutMs: Int = 5_000,
    private val socketFactory: suspend () -> SocketFactory = { SocketFactory.getDefault() },
) : ObdTransport {

    private val mutex = Mutex()
    private var socket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    override val isOpen: Boolean
        get() = socket?.let { it.isConnected && !it.isClosed } ?: false

    override suspend fun open() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (isOpen) return@withLock
            try {
                val s = socketFactory().createSocket()
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(host, port), connectTimeoutMs)
                socket = s
                input = java.io.BufferedInputStream(s.getInputStream())
                output = s.getOutputStream()
            } catch (e: IOException) {
                closeQuietly()
                throw TransportException("Keine Verbindung zu $host:$port (${e.message})", e)
            }
        }
    }

    override suspend fun send(command: String, timeoutMs: Long): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val s = socket ?: throw TransportException("Nicht verbunden")
            val inp = input!!
            val out = output!!
            try {
                // Reste einer vorherigen, abgebrochenen Antwort verwerfen.
                while (inp.available() > 0) inp.read()

                out.write((command + "\r").toByteArray(Charsets.US_ASCII))
                out.flush()

                val sb = StringBuilder()
                val deadline = System.currentTimeMillis() + timeoutMs
                while (true) {
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0) throw TransportException("Zeitüberschreitung bei '$command'")
                    s.soTimeout = remaining.toInt().coerceAtLeast(1)
                    val b = try {
                        inp.read()
                    } catch (e: SocketTimeoutException) {
                        throw TransportException("Zeitüberschreitung bei '$command'", e)
                    }
                    if (b == -1) {
                        closeQuietly()
                        throw TransportException("Adapter hat die Verbindung getrennt")
                    }
                    val c = b.toChar()
                    if (c == '>') break
                    if (b != 0) sb.append(c)
                }
                sb.toString()
            } catch (e: IOException) {
                closeQuietly()
                throw TransportException("Verbindungsfehler: ${e.message}", e)
            }
        }
    }

    override fun close() = closeQuietly()

    private fun closeQuietly() {
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }
}
