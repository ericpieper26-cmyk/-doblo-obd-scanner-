package de.dobloobd.core.transport

/**
 * Protokolliert jeden Befehl und die Rohantwort des Adapters (für Fehlersuche).
 */
class LoggingTransport(
    private val inner: ObdTransport,
    private val log: (String) -> Unit,
) : ObdTransport {

    override val isOpen: Boolean get() = inner.isOpen

    override suspend fun open() {
        log("… Verbindung wird geöffnet")
        try {
            inner.open()
            log("… verbunden")
        } catch (e: Exception) {
            log("!! ${e.message}")
            throw e
        }
    }

    override suspend fun send(command: String, timeoutMs: Long): String {
        log("> $command")
        val started = System.currentTimeMillis()
        try {
            val reply = inner.send(command, timeoutMs)
            val visible = reply.replace("\r", "⏎").replace("\n", "⏎").trim('⏎', ' ')
            log("< $visible  (${System.currentTimeMillis() - started} ms)")
            return reply
        } catch (e: Exception) {
            log("!! ${e.message}")
            throw e
        }
    }

    override fun close() {
        log("… getrennt")
        inner.close()
    }
}
