package de.dobloobd.core.obd

import de.dobloobd.core.elm.AdapterInfo
import de.dobloobd.core.elm.EcuMessage
import de.dobloobd.core.elm.Elm327
import de.dobloobd.core.transport.ObdTransport

/** Fehlercodes eines einzelnen Steuergeräts. */
data class EcuDtcs(val ecu: String, val dtcs: List<Dtc>)

/** Ergebnis einer Fehlerspeicher-Abfrage inkl. aufgetretener Probleme. */
data class DtcReadResult(val ecus: List<EcuDtcs>, val problems: List<String>)

internal fun merge(list: List<EcuDtcs>): List<EcuDtcs> =
    list.groupBy { it.ecu }.map { (ecu, l) -> EcuDtcs(ecu, l.flatMap { it.dtcs }.distinct()) }

/** Ergebnis des Löschbefehls (Mode 04) je Steuergerät. */
data class ClearResult(val ecu: String, val success: Boolean, val message: String)

/**
 * Fachliche OBD2-Funktionen (SAE J1979) auf Basis eines [Elm327].
 */
class ObdService(private val transport: ObdTransport, private val log: (String) -> Unit = {}) {

    private val elm = Elm327(transport)
    private val fiat = ManufacturerDiagnostics(elm, log)
    private var supportedCache: Set<Int>? = null

    suspend fun connect(): AdapterInfo {
        supportedCache = null
        val info = elm.initialize()
        fiat.rememberBaseProtocol(info.bus)
        return info
    }

    /**
     * Manche WLAN-Klone trennen die Verbindung nach langen Antworten oder Pausen.
     * Stellt sie bei Bedarf wieder her (inkl. Adapter-Initialisierung).
     */
    suspend fun ensureConnected() {
        if (transport.isOpen) return
        log("Verbindung zum Adapter verloren – verbinde neu")
        connect()
    }

    /** Führt [block] aus und versucht es nach einem Verbindungsabbruch einmal erneut. */
    suspend fun <T> withReconnect(block: suspend ObdService.() -> T): T {
        ensureConnected()
        return try {
            block()
        } catch (e: de.dobloobd.core.transport.TransportException) {
            log("Verbindungsfehler: ${e.message} – neuer Versuch")
            transport.close()
            ensureConnected()
            block()
        }
    }

    /** Liest den Fiat-Herstellerspeicher des Motorsteuergeräts (siehe [ManufacturerDiagnostics]). */
    suspend fun readManufacturerDtcs(): ManufacturerDiagnostics.ReadResult {
        val result = fiat.readEngineDtcs()
        result.tried.forEach { log("${result.ecu}: $it") }
        return result
    }

    /** Liest die Fiat-Herstellerspeicher aller bekannten Steuergeräte. */
    suspend fun readAllEcus(onProgress: (String) -> Unit = {}): List<ManufacturerDiagnostics.ReadResult> {
        val results = fiat.readAll(onProgress)
        results.forEach { r -> r.tried.forEach { log("${r.ecu}: $it") } }
        return results
    }

    fun disconnect() = elm.close()

    suspend fun readDtcs(kind: DtcKind): List<EcuDtcs> =
        elm.obd(kind.mode, timeoutMs = 6_000)
            .map { msg -> EcuDtcs(ecuName(msg.header), Dtc.parseResponse(msg.payload, kind, elm.bus.isCan)) }
            .filter { it.dtcs.isNotEmpty() }

    /**
     * Liest alle drei genormten Fehlerspeicher. Fehler einzelner Speicher werden nicht
     * verschluckt, sondern in [DtcReadResult.problems] gemeldet.
     */
    suspend fun readAllDtcs(): DtcReadResult {
        val problems = mutableListOf<String>()
        val found = DtcKind.generic.flatMap { kind ->
            try {
                readDtcs(kind)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                problems += "${kind.label} (Mode ${kind.mode}): ${e.message}"
                emptyList()
            }
        }
        return DtcReadResult(merge(found), problems)
    }

    /**
     * Mode 04: löscht Fehlerspeicher, Freeze-Frame und Readiness-Status.
     * Voraussetzung laut Norm: Zündung an, Motor aus.
     */
    suspend fun clearDtcs(): List<ClearResult> {
        val generic = clearGeneric()
        val manufacturer = runCatching { fiat.clearAll() }
            .getOrElse { listOf(ClearResult("Fiat-Speicher", false, it.message ?: "Fehler")) }
        return generic + manufacturer
    }

    private suspend fun clearGeneric(): List<ClearResult> {
        val responses = elm.obd("04", timeoutMs = 8_000)
        if (responses.isEmpty()) {
            return listOf(ClearResult("OBD2 (Mode 04)", false, "Keine Antwort – Zündung an und Motor aus?"))
        }
        return responses.map { msg ->
            val p = msg.payload
            when {
                p.firstOrNull() == 0x44 -> ClearResult(ecuName(msg.header), true, "Fehlerspeicher gelöscht")
                p.firstOrNull() == 0x7F -> ClearResult(ecuName(msg.header), false, negativeResponse(p.getOrNull(2)))
                else -> ClearResult(ecuName(msg.header), false, "Unerwartete Antwort")
            }
        }
    }

    suspend fun readVin(): String? {
        val msg = elm.obd("0902", timeoutMs = 5_000).firstOrNull() ?: return null
        val p = msg.payload
        if (p.size < 3 || p[0] != 0x49 || p[1] != 0x02) return null
        // CAN: 49 02 01 + 17 Zeichen; K-Line: ggf. ohne Zählerbyte.
        return p.drop(2)
            .filter { it in 0x30..0x5A }
            .map { it.toChar() }
            .joinToString("")
            .takeLast(17)
            .takeIf { it.length == 17 }
    }

    suspend fun readMonitorStatus(): MonitorStatus? =
        elm.obd("0101").engineFirst().firstNotNullOfOrNull { msg ->
            MonitorStatus.parse(msg.payload)?.copy(ecu = ecuName(msg.header))
        }

    suspend fun supportedPids(): Set<Int> {
        supportedCache?.let { return it }
        val result = mutableSetOf<Int>()
        var base = 0x00
        while (base <= 0xA0) {
            val cmd = "01%02X".format(base)
            val msgs = runCatching { elm.obd(cmd) }
                .onFailure { log("PID-Liste $cmd: ${it.message}") }
                .getOrDefault(emptyList())
            val pids = msgs.flatMap { Pids.parseSupported(it.payload) }.toSet()
            if (pids.isEmpty()) break
            result += pids
            if (base + 0x20 !in pids) break
            base += 0x20
        }
        if (result.isNotEmpty()) supportedCache = result
        return result
    }

    suspend fun readPid(pid: Int): PidValue? =
        elm.obd("01%02X".format(pid)).engineFirst().firstNotNullOfOrNull { Pids.decode(it.payload) }

    /**
     * Messwerte für die Live-Anzeige. Meldet das Fahrzeug keine (bekannten) unterstützten PIDs,
     * werden alle bekannten PIDs einmal direkt abgefragt und die antwortenden verwendet.
     */
    suspend fun livePids(): List<PidDef> {
        val supported = supportedPids()
        val listed = Pids.all.filter { it.pid in supported }
        if (listed.isNotEmpty()) return listed
        log("Keine unterstützten PIDs gemeldet – frage alle bekannten PIDs direkt ab")
        return Pids.all.filter { def -> runCatching { readPid(def.pid) }.getOrNull() != null }
    }

    suspend fun batteryVoltage(): String? = runCatching { elm.at("ATRV") }.getOrNull()

    suspend fun terminal(command: String): String = elm.raw(command.trim().uppercase())

    companion object {
        private val engineHeaders = setOf("7E8", "18DAF110")

        /** Antworten des Motorsteuergeräts zuerst (bei mehreren antwortenden Steuergeräten). */
        internal fun List<EcuMessage>.engineFirst(): List<EcuMessage> =
            sortedBy { if (it.header.uppercase() in engineHeaders) 0 else 1 }

        fun ecuName(header: String): String = when (header.uppercase()) {
            "7E8", "18DAF110" -> "Motorsteuergerät ($header)"
            "7E9", "18DAF118" -> "Getriebe ($header)"
            "7EA", "18DAF128" -> "Steuergerät 3 ($header)"
            else -> "Steuergerät $header"
        }

        /** UDS/KWP Negative Response Codes (ISO 14229). */
        fun negativeResponse(nrc: Int?): String = when (nrc) {
            0x11 -> "Dienst nicht unterstützt"
            0x12 -> "Unterfunktion nicht unterstützt"
            0x21 -> "Steuergerät beschäftigt – erneut versuchen"
            0x22 -> "Bedingungen nicht erfüllt (Motor aus, Zündung an?)"
            0x31 -> "Anfrage außerhalb des gültigen Bereichs"
            0x33 -> "Sicherheitszugang verweigert"
            0x78 -> "Antwort verzögert"
            null -> "Abgelehnt"
            else -> "Abgelehnt (NRC 0x%02X)".format(nrc)
        }
    }
}
