package de.dobloobd.core.obd

/** Art des Fehlerspeichers nach SAE J1979. */
enum class DtcKind(val mode: String, val responseSid: Int, val label: String) {
    STORED("03", 0x43, "Gespeichert"),
    PENDING("07", 0x47, "Sporadisch / ausstehend"),
    PERMANENT("0A", 0x4A, "Permanent"),

    /** Fiat-Herstellerspeicher des Motorsteuergeräts (UDS 0x19 / KWP2000 0x18). */
    MANUFACTURER("", 0, "Fiat-Fehlerspeicher"),
    ;

    companion object {
        /** Die genormten OBD2-Speicher (Mode 03/07/0A). */
        val generic = listOf(STORED, PENDING, PERMANENT)
    }
}

/**
 * Ein Diagnose-Fehlercode, z. B. `P0401`.
 * @param detail Zusatzinfo aus dem Herstellerspeicher (Fehlerart, Status), sonst `null`
 */
data class Dtc(val code: String, val kind: DtcKind, val detail: String? = null) {
    val system: String
        get() = when (code.first()) {
            'P' -> "Antrieb"
            'C' -> "Fahrwerk"
            'B' -> "Karosserie"
            'U' -> "Netzwerk"
            else -> "?"
        }

    /** Herstellerspezifisch (Fiat) nach SAE J2012: P1/P3, bei B/C/U die Gruppen 1 und 2. */
    val isManufacturerSpecific: Boolean
        get() = when (code.first()) {
            'P' -> code[1] == '1' || code[1] == '3'
            else -> code[1] == '1' || code[1] == '2'
        }

    companion object {
        private val letters = charArrayOf('P', 'C', 'B', 'U')

        /** Dekodiert zwei Rohbytes nach SAE J2012. `0000` (kein Fehler) ergibt `null`. */
        fun decode(a: Int, b: Int, kind: DtcKind): Dtc? {
            if (a == 0 && b == 0) return null
            val letter = letters[(a shr 6) and 0x03]
            val d1 = (a shr 4) and 0x03
            val d2 = a and 0x0F
            val code = "%c%d%X%02X".format(letter, d1, d2, b)
            return Dtc(code, kind)
        }

        /**
         * Parst die Nutzdaten einer Mode-03/07/0A-Antwort.
         * Bei CAN folgt auf das Service-Byte ein Anzahl-Byte, bei K-Line nicht.
         */
        fun parseResponse(payload: List<Int>, kind: DtcKind, hasCountByte: Boolean): List<Dtc> {
            if (payload.isEmpty() || payload[0] != kind.responseSid) return emptyList()
            val data = payload.drop(if (hasCountByte) 2 else 1)
            return data.chunked(2)
                .filter { it.size == 2 }
                .mapNotNull { (a, b) -> decode(a, b, kind) }
                .distinct()
        }
    }
}
