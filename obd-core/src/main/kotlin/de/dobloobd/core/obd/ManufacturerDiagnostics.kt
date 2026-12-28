package de.dobloobd.core.obd

import de.dobloobd.core.elm.BusType
import de.dobloobd.core.elm.Elm327
import de.dobloobd.core.elm.EcuMessage
import kotlinx.coroutines.CancellationException

/**
 * Liest und löscht die Fiat-Herstellerfehlerspeicher aller erreichbaren Steuergeräte.
 *
 * Hintergrund: Generisches OBD2 (Mode 03) meldet nur abgasrelevante Fehler des Motors.
 * Fiat legt z. B. Glühanlagen-, Notlauf-, Airbag- oder Body-Computer-Fehler nur in den
 * Herstellerspeichern ab. Diese sind per UDS (0x19) bzw. KWP2000 (0x18) über CAN erreichbar,
 * bei Fiat meist über 29-Bit-IDs `18DA<ziel>F1` / `18DAF1<ziel>`, beim Motor teils auch 7E0/7E8.
 *
 * Für jedes Steuergerät werden die Varianten nacheinander probiert (nur Lesedienste); die erste,
 * die antwortet, wird gemerkt und auch fürs Löschen verwendet. Nicht verbaute oder über diesen
 * Adapter nicht erreichbare Steuergeräte antworten einfach nicht.
 */
class ManufacturerDiagnostics(private val elm: Elm327, private val log: (String) -> Unit = {}) {

    enum class Service { UDS, KWP }

    /** Ein mögliches Steuergerät. [address] = Fiat-Diagnoseadresse (29 Bit). */
    data class Target(val name: String, val address: String, val obd11: Pair<String, String>? = null)

    data class Route(
        val name: String,
        val protocol: String,
        val header: String,
        val receive: String,
        val service: Service,
    ) {
        /**
         * UDS: zuerst aktive, vorgemerkte und bestätigte Fehler (Statusmaske 0D), dann ohne die
         * vorgemerkten (09). `1902FF` listet bei Fiat-
         * Motorsteuergeräten alle bekannten Codes und sprengt den Puffer billiger ELM327-Klone.
         */
        val readRequests get() = if (service == Service.UDS) listOf("19020D", "190209", "1902FF") else listOf("1800FF00")
        val readRequest get() = readRequests.first()
        val clearRequest get() = if (service == Service.UDS) "14FFFFFF" else "14FF00"
        val session get() = if (service == Service.UDS) "1003" else "1081"
    }

    data class ReadResult(
        val ecu: String,
        val route: Route?,
        val dtcs: List<Dtc>,
        val tried: List<String>,
        /** Antwort wurde vom Adapter abgeschnitten; es können weitere Codes existieren. */
        val truncated: Boolean = false,
    )

    private data class Working(val route: Route, val needsSession: Boolean, val request: String)

    private val working = linkedMapOf<String, Working>()

    val targets = listOf(
        Target("Motorsteuergerät", "10", "7E0" to "7E8"),
        Target("Getriebe", "18"),
        Target("ABS/ESP", "28"),
        Target("Servolenkung", "30"),
        Target("Body Computer", "40"),
        Target("Airbag", "58"),
        Target("Kombiinstrument", "60"),
        Target("Einparkhilfe", "6A"),
        Target("Radio/Uconnect", "87"),
    )

    fun routesFor(t: Target): List<Route> = buildList {
        add(Route("UDS 29 Bit (Adresse ${t.address})", "7", "DA${t.address}F1", "18DAF1${t.address}", Service.UDS))
        add(Route("KWP2000 29 Bit (Adresse ${t.address})", "7", "DA${t.address}F1", "18DAF1${t.address}", Service.KWP))
        t.obd11?.let { (tx, rx) ->
            add(Route("UDS 11 Bit ($tx)", "6", tx, rx, Service.UDS))
            add(Route("KWP2000 11 Bit ($tx)", "6", tx, rx, Service.KWP))
        }
    }.sortedBy { if (it.protocol == restoreProtocol) 0 else 1 }

    /** Nur das Motorsteuergerät. */
    suspend fun readEngineDtcs(): ReadResult = try {
        readTarget(targets.first())
    } finally {
        restore()
    }

    /** Alle Steuergeräte nacheinander; [onProgress] meldet das gerade geprüfte. */
    suspend fun readAll(onProgress: (String) -> Unit = {}): List<ReadResult> = try {
        targets.map { onProgress(it.name); readTarget(it) }
    } finally {
        restore()
    }

    private suspend fun readTarget(target: Target): ReadResult {
        val tried = mutableListOf<String>()
        val known = working[target.name]?.route
        val all = routesFor(target)
        val order = known?.let { listOf(it) + (all - it) } ?: all
        for (route in order) {
            val outcome = try {
                attempt(route)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Attempt.Failed("Fehler: ${e.message}")
            }
            when (outcome) {
                is Attempt.Ok -> {
                    working[target.name] = Working(route, outcome.needsSession, outcome.request)
                    val note = if (outcome.truncated) " (Antwort abgeschnitten)" else ""
                    return ReadResult(
                        target.name, route, outcome.dtcs,
                        tried + "${route.name} [${outcome.request}]: OK, ${outcome.dtcs.size} Code(s)$note",
                        outcome.truncated,
                    )
                }
                is Attempt.Failed -> tried += "${route.name}: ${outcome.reason}"
            }
        }
        working.remove(target.name)
        return ReadResult(target.name, null, emptyList(), tried)
    }

    /** Löscht die Herstellerspeicher aller Steuergeräte, die beim Lesen geantwortet haben. */
    suspend fun clearAll(): List<ClearResult> = try {
        working.map { (ecu, w) -> clearOne(ecu, w) }
    } finally {
        restore()
    }

    private suspend fun clearOne(ecu: String, w: Working): ClearResult = try {
        select(w.route)
        if (w.needsSession) elm.obd(w.route.session)
        val reply = elm.obd(w.route.clearRequest, timeoutMs = 8_000).finalResponse()
        when {
            reply == null -> ClearResult(ecu, false, "Keine Antwort")
            reply.payload.firstOrNull() == 0x54 -> ClearResult(ecu, true, "Fiat-Fehlerspeicher gelöscht")
            reply.payload.firstOrNull() == 0x7F -> ClearResult(ecu, false, ObdService.negativeResponse(reply.payload.getOrNull(2)))
            else -> ClearResult(ecu, false, "Unerwartete Antwort")
        }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        ClearResult(ecu, false, e.message ?: "Fehler")
    }

    private sealed interface Attempt {
        data class Ok(val dtcs: List<Dtc>, val needsSession: Boolean, val request: String, val truncated: Boolean) : Attempt
        data class Failed(val reason: String) : Attempt
    }

    private suspend fun attempt(route: Route): Attempt {
        select(route)
        var needsSession = false
        var lastFailure: Attempt.Failed = Attempt.Failed("keine Antwort")
        for (request in route.readRequests) {
            var reply = elm.obd(request, timeoutMs = 5_000).finalResponse()
            if (reply == null) {
                // Gar keine Antwort: dieses Steuergerät ist über diese Route nicht erreichbar.
                if (!elm.lastResponseTruncated) return lastFailure
                lastFailure = Attempt.Failed("Antwort zu lang für den Adapter")
                continue
            }
            if (reply.isNegative() && reply.payload.getOrNull(2) in setOf(0x22, 0x7E, 0x7F, 0x80) && !needsSession) {
                val session = elm.obd(route.session).finalResponse()
                if (session != null && !session.isNegative()) {
                    needsSession = true
                    reply = elm.obd(request, timeoutMs = 5_000).finalResponse() ?: continue
                }
            }
            if (reply.isNegative()) {
                lastFailure = Attempt.Failed("abgelehnt (${ObdService.negativeResponse(reply.payload.getOrNull(2))})")
                // Dienst gar nicht vorhanden: andere Statusmaske hilft nicht.
                if (reply.payload.getOrNull(2) == 0x11) return lastFailure
                continue
            }
            val truncated = elm.lastResponseTruncated
            val dtcs = when (route.service) {
                Service.UDS -> parseUds(reply.payload)
                Service.KWP -> parseKwp(reply.payload)
            }
            if (dtcs == null) {
                lastFailure = Attempt.Failed("unerwartete Antwort")
                continue
            }
            return Attempt.Ok(dtcs, needsSession, request, truncated)
        }
        return lastFailure
    }

    private suspend fun select(route: Route) {
        elm.setSpaces(false)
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
            elm.setSpaces(true)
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

        /** Bedeutung des Fehlerart-Bytes (ISO 15031-6 / SAE J2012), nur eindeutige Werte. */
        fun failureType(ftb: Int): String? = when (ftb) {
            0x11 -> "Kurzschluss nach Masse"
            0x12 -> "Kurzschluss nach Plus"
            0x13 -> "Unterbrechung"
            0x14 -> "Kurzschluss nach Masse oder Unterbrechung"
            0x15 -> "Kurzschluss nach Plus oder Unterbrechung"
            0x16 -> "Spannung zu niedrig"
            0x17 -> "Spannung zu hoch"
            else -> null
        }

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
                    if (ftb != 0) add("Fehlerart %02X".format(ftb) + (failureType(ftb)?.let { " = $it" } ?: ""))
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
