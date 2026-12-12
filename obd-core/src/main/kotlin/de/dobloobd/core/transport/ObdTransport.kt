package de.dobloobd.core.transport

import java.io.Closeable

/**
 * Bidirektionaler Textkanal zu einem ELM327-kompatiblen Adapter.
 *
 * Eine Implementierung sendet einen Befehl (ohne abschließendes CR) und liefert die rohe
 * Antwort bis ausschließlich zum ELM-Prompt `>`.
 */
interface ObdTransport : Closeable {
    val isOpen: Boolean

    suspend fun open()

    /**
     * @param command z. B. `ATZ` oder `0100`
     * @param timeoutMs maximale Wartezeit auf den Prompt `>`
     * @return Rohtext der Antwort ohne Prompt
     * @throws TransportException bei Timeout oder Verbindungsabbruch
     */
    suspend fun send(command: String, timeoutMs: Long): String
}

class TransportException(message: String, cause: Throwable? = null) : Exception(message, cause)
