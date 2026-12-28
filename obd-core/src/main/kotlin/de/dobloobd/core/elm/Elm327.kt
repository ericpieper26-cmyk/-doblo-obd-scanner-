package de.dobloobd.core.elm

import de.dobloobd.core.transport.ObdTransport
import kotlinx.coroutines.delay

data class AdapterInfo(
    val version: String,
    val protocol: String,
    val bus: BusType,
    val batteryVoltage: String?,
)

/**
 * Steuerung eines ELM327 (auch Klone v1.5/v2.1) über einen [ObdTransport].
 */
class Elm327(private val transport: ObdTransport) {

    var bus: BusType = BusType.CAN_11
        private set

    /** `true`, wenn die letzte OBD-Antwort wegen „BUFFER FULL“ abgeschnitten wurde. */
    var lastResponseTruncated: Boolean = false
        private set

    /** Leerzeichen in der Adapterausgabe an/aus (aus = ein Drittel weniger Daten bei langen Antworten). */
    suspend fun setSpaces(on: Boolean) {
        runCatching { at(if (on) "ATS1" else "ATS0") }
    }

    /** Initialisiert Adapter und Fahrzeugbus. Zündung muss an sein. */
    suspend fun initialize(): AdapterInfo {
        transport.open()

        // Reset; Klone antworten teils erst nach einer Pause.
        val version = runCatching { at("ATZ", timeoutMs = 4_000) }
            .getOrElse { delay(500); at("ATZ", timeoutMs = 4_000) }
            .lines().lastOrNull { it.contains("ELM", ignoreCase = true) } ?: "unbekannt"

        at("ATE0")              // Echo aus
        at("ATL0")              // keine Linefeeds
        at("ATS1")              // Leerzeichen zwischen Bytes
        at("ATH1")              // Header anzeigen (für Zuordnung zum Steuergerät)
        optionalAt("ATCAF1")    // CAN-Autoformatierung (PCI-Byte bleibt mit ATH1 sichtbar)
        optionalAt("ATAT1")     // adaptives Timing

        // Doblo 263: je nach Steuergerät CAN 11 Bit (ATSP6) oder 29 Bit (ATSP7), je 500 kbit/s.
        val found = listOf("6" to 6_000L, "7" to 6_000L, "0" to 20_000L).any { (sp, timeout) ->
            at("ATSP$sp")
            probe(timeoutMs = timeout)
        }
        if (!found) throw ElmException(ElmError.UNABLE_TO_CONNECT, "0100")

        val dpn = optionalAt("ATDPN") ?: "6"
        // ATDPN liefert z. B. "A7" (automatisch gefunden) oder "7".
        bus = BusType.fromDpn(dpn)
        val protocolName = optionalAt("ATDP") ?: dpn
        val voltage = optionalAt("ATRV")

        return AdapterInfo(version.trim(), protocolName.trim(), bus, voltage?.trim())
    }

    /** AT-Befehl; liefert die bereinigten Zeilen als Text. */
    suspend fun at(command: String, timeoutMs: Long = 2_000): String {
        val raw = transport.send(command, timeoutMs)
        val cleaned = ElmResponse.clean(raw, command)
        cleaned.error?.let { throw ElmException(it, command) }
        return cleaned.lines.joinToString("\n")
    }

    /** Prüft, ob irgendein Steuergerät auf `0100` positiv antwortet (protokollunabhängig). */
    private suspend fun probe(timeoutMs: Long): Boolean {
        val raw = runCatching { transport.send("0100", timeoutMs) }.getOrElse { return false }
        val cleaned = ElmResponse.clean(raw, "0100")
        return cleaned.lines.any { it.replace(" ", "").uppercase().contains("4100") }
    }

    private suspend fun optionalAt(command: String): String? =
        runCatching { at(command) }.getOrNull()?.takeIf { it.isNotBlank() }

    /**
     * OBD-Anfrage (z. B. `03`, `0105`). Liefert eine Nachricht pro antwortendem Steuergerät.
     * `NO DATA` ergibt eine leere Liste.
     */
    suspend fun obd(command: String, timeoutMs: Long = 4_000): List<EcuMessage> {
        val raw = transport.send(command, timeoutMs)
        val cleaned = ElmResponse.clean(raw, command)
        lastResponseTruncated = false
        when (cleaned.error) {
            null -> Unit
            ElmError.NO_DATA -> return emptyList()
            // Klone mit kleinem Puffer: bis dahin empfangene Zeilen trotzdem auswerten.
            ElmError.BUFFER_FULL -> lastResponseTruncated = true
            else -> throw ElmException(cleaned.error, command)
        }
        return FrameAssembler.assemble(cleaned.lines, bus)
    }

    /** Protokoll fest einstellen (`6` = CAN 11 Bit 500k, `7` = CAN 29 Bit 500k). */
    suspend fun setProtocol(number: String) {
        at("ATSP$number")
        bus = BusType.fromDpn(number)
    }

    /** Sende-Header setzen (z. B. `7E0` oder `DA10F1`). */
    suspend fun setHeader(header: String) {
        at("ATSH$header")
    }

    /** Nur Antworten von dieser CAN-ID annehmen; `null` = automatisch. */
    suspend fun setReceiveAddress(address: String?) {
        if (address == null) optionalAt("ATAR") else at("ATCRA$address")
    }

    /** Freie Eingabe für das Terminal: Rohantwort ohne Interpretation. */
    suspend fun raw(command: String, timeoutMs: Long = 5_000): String =
        transport.send(command, timeoutMs).trim()

    fun close() = transport.close()
}
