package de.dobloobd.core.obd

import de.dobloobd.core.elm.BusType
import de.dobloobd.core.elm.Elm327
import de.dobloobd.core.elm.EcuMessage
import kotlinx.coroutines.CancellationException

/**
 * Liest den Fiat-Herstellerfehlerspeicher des Motorsteuergeräts.
 *
 * Hintergrund: Generisches OBD2 (Mode 03) meldet nur abgasrelevante Fehler. Fiat-Multijet-
 * Steuergeräte legen z. B. Glühanlagen- oder Notlauf-Fehler (Glühwendel-Leuchte) oft nur im
 * Herstellerspeicher ab. Der ist per UDS (0x19) bzw. KWP2000 (0x18) über CAN erreichbar –
 * je nach Steuergerät über die OBD-IDs 7E0/7E8 oder die Fiat-IDs 18DA10F1/18DAF110.
 *
 * Es werden nacheinander mehrere Varianten probiert; die erste, die antwortet, wird gemerkt
 * und auch fürs Löschen verwendet.
 */
class ManufacturerDiagnostics(private val elm: Elm327, private val log: (String) -> Unit = {}) {

    enum class Service { UDS, KWP }

    data class Route(
        val name: String,
        val protocol: String,
        val header: String,
        val receive: String,
        val service: Service,
    ) {
        val readRequest get() = if (service == Service.UDS) "1902FF" else "1800FF00"
        val clearRequest get() = if (service == Service.UDS) "14FFFFFF" else "14FF00"
        val session get() = if (service == Service.UDS) "1003" else "1081"
    }

    data class ReadResult(val route: Route?, val dtcs: List<Dtc>, val tried: List<String>)

    private var workingRoute: Route? = null
    private var needsSession = false

    val routes = listOf(
        Route("UDS über 7E0 (CAN 11 Bit)", "6", "7E0", "7E8", Service.UDS),
        Route("KWP2000 über 7E0 (CAN 11 Bit)", "6", "7E0", "7E8", Service.KWP),
        Route("UDS Fiat-Adresse 10 (CAN 29 Bit)", "7", "DA10F1", "18DAF110", Service.UDS),
        Route("KWP2000 Fiat-Adresse 10 (CAN 29 Bit)", "7", "DA10F1", "18DAF110", Service.KWP),
    )

    suspend fun readEngineDtcs(): ReadResult {
        val tried = mutableListOf<String>()
        val byBus = routes.sortedBy { if (it.protocol == restoreProtocol) 0 else 1 }
        val order = workingRoute?.let { listOf(it) + (byBus - it) } ?: byBus
        try {
            for (route in order) {
                val outcome = try {
                    attempt(route)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    "Fehler: ${e.message}"
                }
                if (outcome is List<*>) {
                    workingRoute = route
                    @Suppress("UNCHECKED_CAST")
                    return ReadResult(route, outcome as List<Dtc>, tried + "${route.name}: OK")
                }
                tried += "${route.name}: $outcome"
            }
            return ReadResult(null, emptyList(), tried)
        } finally {
            restore()
        }
    }

    /** Löscht den Herstellerspeicher über die zuletzt erfolgreiche Route. */
    suspend fun clear(): ClearResult? {
        val route = workingRoute ?: return null
        try {
            select(route)
            if (needsSession) elm.obd(route.session)
            val reply = elm.obd(route.clearRequest, timeoutMs = 8_000).finalResponse()
            return when {
                reply == null -> ClearResult(route.name, false, "Keine Antwort")
                reply.payload.firstOrNull() == 0x54 -> ClearResult("Fiat-Speicher Motor", true, "Herstellerspeicher gelöscht")
                reply.payload.firstOrNull() == 0x7F ->
                    ClearResult("Fiat-Speicher Motor", false, ObdService.negativeResponse(reply.payload.getOrNull(2)))
                else -> ClearResult("Fiat-Speicher Motor", false, "Unerwartete Antwort")
            }
        } finally {
            restore()
        }
    }

    /** @return Liste der Fehler bei Erfolg, sonst Beschreibung des Misserfolgs. */
    private suspend fun attempt(route: Route): Any {
        select(route)
        var reply = elm.obd(route.readRequest, timeoutMs = 8_000).finalResponse()
            ?: return "keine Antwort"
        if (reply.isNegative() && reply.payload.getOrNull(2) in setOf(0x22, 0x7E, 0x7F, 0x80)) {
            val session = elm.obd(route.session).finalResponse()
            if (session != null && !session.isNegative()) {
                needsSession = true
                reply = elm.obd(route.readRequest, timeoutMs = 8_000).finalResponse() ?: return "keine Antwort"
            }
        }
        if (reply.isNegative()) return "abgelehnt (${ObdService.negativeResponse(reply.payload.getOrNull(2))})"
        val dtcs = when (route.service) {
            Service.UDS -> parseUds(reply.payload)
            Service.KWP -> parseKwp(reply.payload)
        } ?: return "unerwartete Antwort"
        return dtcs
    }

    private suspend fun select(route: Route) {
        elm.setProtocol(route.protocol)
        elm.setHeader(route.header)
        elm.setReceiveAddress(route.receive)
    }

    private var restoreProtocol: String = "6"

    /** Merkt sich das beim Verbinden ermittelte Protokoll für die Wiederherstellung. */
    fun rememberBaseProtocol(bus: BusType) {
        restoreProtocol = if (bus == BusType.CAN_29) "7" else "6"
    }

    private suspend fun restore() {
        runCatching {
            elm.setReceiveAddress(null)
            elm.setProtocol(restoreProtocol)
            elm.setHeader(if (restoreProtocol == "7") "DB33F1" else "7DF")
        }.onFailure { log("Wiederherstellen der OBD-Einstellungen fehlgeschlagen: ${it.message}") }
    }

    companion object {
        /** Letzte endgültige Antwort; „Antwort verzögert“ (7F xx 78) wird übersprungen. */
        internal fun List<EcuMessage>.finalResponse(): EcuMessage? =
            lastOrNull { !(it.payload.firstOrNull() == 0x7F && it.payload.getOrNull(2) == 0x78) }

        private fun EcuMessage.isNegative() = payload.firstOrNull() == 0x7F

        /** UDS 59 02 <Maske> [DTC-hi DTC-mid FTB Status]* */
        fun parseUds(payload: List<Int>): List<Dtc>? {
            if (payload.size < 3 || payload[0] != 0x59 || payload[1] != 0x02) return null
            return payload.drop(3).chunked(4).filter { it.size == 4 }.mapNotNull { (hi, mid, ftb, status) ->
                if (status and 0x0D == 0) return@mapNotNull null
                val base = Dtc.decode(hi, mid, DtcKind.MANUFACTURER) ?: return@mapNotNull null
                val parts = buildList {
                    if (status and 0x01 != 0) add("aktiv")
                    if (status and 0x08 != 0) add("gespeichert")
                    if (status and 0x04 != 0) add("ausstehend")
                    if (status and 0x80 != 0) add("Warnleuchte")
                    if (ftb != 0) add("Fehlerart %02X".format(ftb))
                }
                base.copy(detail = parts.joinToString(", "))
            }.distinctBy { it.code + it.detail }
        }

        /** KWP2000 58 <Anzahl> [DTC-hi DTC-lo Status]* */
        fun parseKwp(payload: List<Int>): List<Dtc>? {
            if (payload.size < 2 || payload[0] != 0x58) return null
            return payload.drop(2).chunked(3).filter { it.size == 3 }.mapNotNull { (hi, lo, status) ->
                val base = Dtc.decode(hi, lo, DtcKind.MANUFACTURER) ?: return@mapNotNull null
                val parts = buildList {
                    add(if (status and 0x60 == 0x60) "aktiv" else "gespeichert")
                    if (status and 0x80 != 0) add("Warnleuchte")
                    add("Status %02X".format(status))
                }
                base.copy(detail = parts.joinToString(", "))
            }.distinct()
        }
    }
}
