package de.dobloobd.core.transport

import kotlinx.coroutines.delay
import kotlin.random.Random

/**
 * Simuliert einen ELM327 an einem Doblo 1.3 Multijet (CAN 11 Bit, Motorsteuergerät 7E8).
 * Für den Demo-Modus der App und für Tests.
 */
class SimulatedTransport(
    private val latencyMs: Long = 60,
    initialDtcs: List<String> = listOf("P0401", "P2463"),
    pendingDtcs: List<String> = listOf("P0299"),
    manufacturerDtcs: List<String> = listOf("P0380", "P0670"),
    /** Fahrzeug spricht OBD nur mit 29-Bit-IDs (wie Erics Doblo: ISO 15765-4 CAN 29/500). */
    private val canId29: Boolean = false,
    /**
     * Motorsteuergerät verhält sich wie Erics Doblo: UDS statt KWP2000, und `1902FF` liefert
     * so viele Datensätze, dass der Adapter mit „BUFFER FULL“ abbricht.
     */
    private val engineUdsLikeDoblo: Boolean = false,
) : ObdTransport {

    private var open = false
    private var headers = true
    private val stored = initialDtcs.toMutableList()
    private val pending = pendingDtcs.toMutableList()
    private val fiat = manufacturerDtcs.toMutableList()
    private val airbag = mutableListOf("B1A00")
    private var protocol = "6"
    private var header = "7DF"
    private var engineRunning = false
    private val rnd = Random(42)

    override val isOpen: Boolean get() = open

    override suspend fun open() {
        open = true
    }

    override fun close() {
        open = false
    }

    /** Simuliert laufenden Motor; Mode 04 wird dann mit NRC 0x22 abgelehnt. */
    fun setEngineRunning(running: Boolean) {
        engineRunning = running
    }

    override suspend fun send(command: String, timeoutMs: Long): String {
        if (!open) throw TransportException("Nicht verbunden")
        delay(latencyMs)
        val cmd = command.uppercase().replace(" ", "")
        return respond(cmd) + "\r\r"
    }

    private fun respond(cmd: String): String {
        when {
            cmd.startsWith("ATSP") -> { protocol = cmd.removePrefix("ATSP").ifEmpty { "0" }; return "OK" }
            cmd.startsWith("ATSH") -> { header = cmd.removePrefix("ATSH"); return "OK" }
        }
        if (cmd.startsWith("AT")) return respondGeneric(cmd)
        if (canId29 && protocol == "6") return "NO DATA"
        if (!canId29 && protocol == "7" && header != "DA10F1") return "NO DATA"
        // Fiat-Diagnose: Motorsteuergerät nur über 29-Bit-Adresse DA10F1 mit KWP2000.
        // Airbag (Adresse 58) spricht UDS.
        if (protocol == "7" && header == "DA58F1") {
            return when (cmd) {
                "19020D", "190209", "1902FF" -> fiatFrames(listOf(0x59, 0x02, 0xFF) + airbag.flatMap { encode(it) + listOf(0x00, 0x09) }, "58")
                "14FFFFFF" -> { airbag.clear(); fiatFrames(listOf(0x54), "58") }
                else -> fiatFrames(listOf(0x7F, cmd.take(2).toInt(16), 0x11), "58")
            }
        }
        if (protocol == "7" && header.startsWith("DA") && header != "DA10F1" && header != "DB33F1") return "NO DATA"
        if (protocol == "7" && header == "DA10F1" && engineUdsLikeDoblo) {
            return when (cmd) {
                "19020D", "190209" -> fiatFrames(listOf(0x59, 0x02, 0xFF) + fiat.flatMap { encode(it) + listOf(0x13, 0x09) })
                "1902FF" -> {
                    // ~60 Datensätze (alle bekannten Codes, Status 0) → Puffer läuft über.
                    val all = listOf(0x59, 0x02, 0xFF) + (1..60).flatMap { listOf(0x01, it, 0x00, 0x00) }
                    fiatFrames(all).lines().take(12).joinToString("\r") + "\rBUFFER FULL"
                }
                "14FFFFFF" -> { fiat.clear(); fiatFrames(listOf(0x54)) }
                else -> fiatFrames(listOf(0x7F, cmd.take(2).toInt(16), 0x11))
            }
        }
        if (protocol == "7" && header == "DA10F1") {
            return when (cmd) {
                "1800FF00" -> fiatFrames(listOf(0x58, fiat.size) + fiat.flatMap { encode(it) + 0xE0 })
                "1081" -> fiatFrames(listOf(0x50, 0x81))
                "14FF00" -> { fiat.clear(); fiatFrames(listOf(0x54, 0xFF, 0x00)) }
                else -> fiatFrames(listOf(0x7F, cmd.take(2).toInt(16), 0x11))
            }
        }
        if (header == "7E0" && (cmd.startsWith("19") || cmd.startsWith("18"))) {
            return frame("7F %s 11".format(cmd.take(2)))
        }
        return respondGeneric(cmd)
    }

    private fun respondGeneric(cmd: String): String = when {
        cmd == "ATZ" -> "\r\rELM327 v1.5"
        cmd == "ATI" -> "ELM327 v1.5"
        cmd == "ATH0" -> { headers = false; "OK" }
        cmd == "ATH1" -> { headers = true; "OK" }
        cmd == "ATDPN" -> if (canId29) "A7" else "A6"
        cmd == "ATDP" -> if (canId29) "AUTO, ISO 15765-4 (CAN 29/500)" else "AUTO, ISO 15765-4 (CAN 11/500)"
        cmd == "ATRV" -> "12.6V"
        cmd.startsWith("AT") -> "OK"
        cmd == "0100" -> frame("41 00 98 3B A0 13")
        cmd == "0120" -> frame("41 20 A0 07 B0 11")
        cmd == "0140" -> frame("41 40 4C D0 00 00")
        cmd == "0101" -> {
            val a = (if (stored.isNotEmpty() || fiat.isNotEmpty()) 0x80 else 0) or stored.size
            frame("41 01 %02X 0F E1 A1".format(a))
        }
        cmd == "0104" -> frame("41 04 %02X".format(40 + rnd.nextInt(20)))
        cmd == "0105" -> frame("41 05 7B")
        cmd == "010B" -> frame("41 0B %02X".format(100 + rnd.nextInt(30)))
        cmd == "010C" -> {
            val rpm = (820 + rnd.nextInt(60)) * 4
            frame("41 0C %02X %02X".format(rpm shr 8, rpm and 0xFF))
        }
        cmd == "010D" -> frame("41 0D 00")
        cmd == "010F" -> frame("41 0F 3A")
        cmd == "0110" -> frame("41 10 02 1C")
        cmd == "0123" -> frame("41 23 0F A0")
        cmd == "0133" -> frame("41 33 63")
        cmd == "0142" -> frame("41 42 31 9C")
        cmd == "0146" -> frame("41 46 30")
        cmd.startsWith("01") -> "NO DATA"
        cmd == "03" -> dtcFrames(0x43, stored)
        cmd == "07" -> dtcFrames(0x47, pending)
        cmd == "0A" -> "NO DATA"
        cmd == "04" -> if (engineRunning) frame("7F 04 22") else {
            stored.clear(); pending.clear(); fiat.clear(); frame("44")
        }
        cmd == "0902" -> listOf(
            "$hdr 10 14 49 02 01 5A 46 41",
            "$hdr 21 32 36 33 30 30 30 30",
            "$hdr 22 30 37 37 31 39 33 32",
        ).joinToString("\r") // VIN: ZFA26300000771932
        else -> "?"
    }

    private val hdr get() = if (canId29) "18 DA F1 10" else "7E8"

    private fun frame(data: String): String {
        val bytes = data.split(" ")
        return if (headers) "$hdr %02X %s".format(bytes.size, data) else data
    }

    private fun dtcFrames(sid: Int, codes: List<String>): String {
        val payload = mutableListOf(sid, codes.size)
        codes.forEach { payload += encode(it) }
        if (payload.size <= 7) {
            return frame(payload.joinToString(" ") { "%02X".format(it) })
        }
        val lines = mutableListOf<String>()
        val first = payload.take(6)
        lines += "$hdr 10 %02X %s".format(payload.size, first.joinToString(" ") { "%02X".format(it) })
        var seq = 1
        payload.drop(6).chunked(7).forEach { chunk ->
            lines += "$hdr %02X %s".format(0x20 or (seq and 0x0F), chunk.joinToString(" ") { "%02X".format(it) })
            seq++
        }
        return lines.joinToString("\r")
    }

    /** Antwort mit 29-Bit-Header des Motorsteuergeräts (ISO-TP). */
    private fun fiatFrames(payload: List<Int>, ecu: String = "10"): String {
        fun hex(l: List<Int>) = l.joinToString(" ") { "%02X".format(it) }
        val h = "18 DA F1 $ecu"
        if (payload.size <= 7) return "$h %02X %s".format(payload.size, hex(payload))
        val lines = mutableListOf("$h 1%01X %02X %s".format(payload.size shr 8, payload.size and 0xFF, hex(payload.take(6))))
        payload.drop(6).chunked(7).forEachIndexed { i, c -> lines += "$h %02X %s".format(0x20 or ((i + 1) and 0x0F), hex(c)) }
        return lines.joinToString("\r")
    }

    private fun encode(code: String): List<Int> {
        val letter = "PCBU".indexOf(code[0])
        val a = (letter shl 6) or (code[1].digitToInt() shl 4) or code[2].digitToInt(16)
        val b = code.substring(3, 5).toInt(16)
        return listOf(a, b)
    }
}
