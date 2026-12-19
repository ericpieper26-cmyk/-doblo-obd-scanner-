package de.dobloobd.core.elm

/** Vom Adapter erkannte Protokollfamilie (aus `ATDPN`). */
enum class BusType {
    /** ISO 15765-4 CAN, 11-Bit-IDs (ATDPN 6/8) – Standard beim Doblo 263. */
    CAN_11,
    /** ISO 15765-4 CAN, 29-Bit-IDs (ATDPN 7/9). */
    CAN_29,
    /** K-Line / J1850 (ATDPN 1–5). */
    LEGACY;

    val isCan get() = this != LEGACY

    companion object {
        fun fromDpn(dpn: String): BusType {
            val digit = dpn.trim().uppercase().removePrefix("A").firstOrNull() ?: return CAN_11
            return when (digit) {
                '6', '8', 'B' -> CAN_11
                '7', '9', 'C' -> CAN_29
                else -> LEGACY
            }
        }
    }
}

/** Vollständige Antwortnachricht eines Steuergeräts (ISO-TP bereits zusammengesetzt). */
data class EcuMessage(val header: String, val payload: List<Int>)

/**
 * Setzt die Zeilen einer ELM-Antwort (mit `ATH1`, `ATS1`, `ATCAF1`) pro Steuergerät
 * zu vollständigen Nutzdaten zusammen.
 *
 * CAN 11 Bit: `7E8 06 41 00 BE 3F A8 13`
 * CAN 29 Bit: `18 DA F1 10 06 41 00 BE 3F A8 13`
 * Mehrteilig: `7E8 10 14 49 02 01 57 46 30` + `7E8 21 ...` (First/Consecutive Frames)
 */
object FrameAssembler {

    fun assemble(lines: List<String>, bus: BusType): List<EcuMessage> {
        val frames = lines.mapNotNull { parseLine(it, bus) }
        return if (bus.isCan) assembleCan(frames) else assembleLegacy(frames)
    }

    private data class Frame(val header: String, val bytes: List<Int>)

    private val hexLine = Regex("[0-9A-Fa-f ]+")

    /**
     * Robust gegenüber Adaptern, die `ATS1` ignorieren: Die Zeile wird ohne Leerzeichen
     * ausgewertet (Header fester Länge, danach Bytepaare).
     */
    private fun parseLine(line: String, bus: BusType): Frame? {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || !trimmed.matches(hexLine)) return null
        val compact = trimmed.replace(" ", "").uppercase()

        fun bytes(hex: String): List<Int>? =
            if (hex.length % 2 != 0) null else hex.chunked(2).map { it.toInt(16) }

        return when (bus) {
            BusType.CAN_11 -> {
                if (compact.length < 5) return null
                Frame(compact.substring(0, 3), bytes(compact.substring(3)) ?: return null)
            }
            BusType.CAN_29 -> {
                if (compact.length < 10) return null
                Frame(compact.substring(0, 8), bytes(compact.substring(8)) ?: return null)
            }
            BusType.LEGACY -> {
                // 3 Header-Bytes, Daten, 1 Prüfsumme. Absender = 3. Header-Byte.
                val all = bytes(compact) ?: return null
                if (all.size < 5) return null
                Frame("%02X".format(all[2]), all.subList(3, all.size - 1))
            }
        }
    }

    private fun assembleCan(frames: List<Frame>): List<EcuMessage> {
        val result = mutableListOf<EcuMessage>()
        val pending = linkedMapOf<String, Pair<Int, MutableList<Int>>>()

        for (f in frames) {
            if (f.bytes.isEmpty()) continue
            val pci = f.bytes[0]
            when (pci shr 4) {
                0x0 -> {
                    val len = pci and 0x0F
                    result += EcuMessage(f.header, f.bytes.drop(1).take(len))
                }
                0x1 -> {
                    if (f.bytes.size < 2) continue
                    val len = ((pci and 0x0F) shl 8) or f.bytes[1]
                    pending[f.header] = len to f.bytes.drop(2).toMutableList()
                }
                0x2 -> {
                    val (len, buf) = pending[f.header] ?: continue
                    buf += f.bytes.drop(1)
                    if (buf.size >= len) {
                        result += EcuMessage(f.header, buf.take(len))
                        pending.remove(f.header)
                    }
                }
                else -> Unit // Flow-Control o. Ä. ignorieren
            }
        }
        // Unvollständige Nachrichten trotzdem liefern (manche Klone kappen das Ende).
        pending.forEach { (h, p) -> result += EcuMessage(h, p.second) }
        return result
    }

    private fun assembleLegacy(frames: List<Frame>): List<EcuMessage> =
        frames.groupBy { it.header }.map { (header, fs) ->
            // Bei K-Line wiederholt jede Zeile das Service-Byte; nur für die erste behalten.
            val payload = fs.first().bytes.toMutableList()
            fs.drop(1).forEach { payload += it.bytes.drop(1) }
            EcuMessage(header, payload)
        }
}
