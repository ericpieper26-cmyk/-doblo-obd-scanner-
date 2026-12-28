package de.dobloobd.core.obd

/** Definition eines Mode-01-Messwerts. */
data class PidDef(
    val pid: Int,
    val name: String,
    val unit: String,
    val bytes: Int,
    val decimals: Int = 0,
    val formula: (List<Int>) -> Double,
) {
    val command: String get() = "01%02X".format(pid)
}

data class PidValue(val def: PidDef, val value: Double) {
    val number: String get() = "%.${def.decimals}f".format(value)

    val formatted: String
        get() = number + if (def.unit.isNotEmpty()) " ${def.unit}" else ""
}

/** Für einen Diesel wie den 1.3 Multijet relevante Standard-PIDs. */
object Pids {
    private fun ab(d: List<Int>) = (d[0] * 256 + d[1]).toDouble()

    val all: List<PidDef> = listOf(
        PidDef(0x0C, "Drehzahl", "1/min", 2) { ab(it) / 4 },
        PidDef(0x0D, "Geschwindigkeit", "km/h", 1) { it[0].toDouble() },
        PidDef(0x05, "Kühlmitteltemperatur", "°C", 1) { it[0] - 40.0 },
        PidDef(0x0F, "Ansauglufttemperatur", "°C", 1) { it[0] - 40.0 },
        PidDef(0x5C, "Öltemperatur", "°C", 1) { it[0] - 40.0 },
        PidDef(0x46, "Außentemperatur", "°C", 1) { it[0] - 40.0 },
        PidDef(0x04, "Motorlast", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x0B, "Saugrohrdruck (Ladedruck abs.)", "kPa", 1) { it[0].toDouble() },
        PidDef(0x33, "Luftdruck", "kPa", 1) { it[0].toDouble() },
        PidDef(0x10, "Luftmasse (MAF)", "g/s", 2, 2) { ab(it) / 100 },
        PidDef(0x23, "Raildruck", "bar", 2) { ab(it) * 10 / 100 },
        PidDef(0x11, "Drosselklappe", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x2F, "Tankfüllstand", "%", 1) { it[0] * 100.0 / 255 },
        PidDef(0x42, "Steuergerätspannung", "V", 2, 2) { ab(it) / 1000 },
        PidDef(0x1F, "Laufzeit seit Motorstart", "s", 2) { ab(it) },
        PidDef(0x21, "Strecke mit MIL an", "km", 2) { ab(it) },
        PidDef(0x31, "Strecke seit Fehlerlöschung", "km", 2) { ab(it) },
        PidDef(0x4D, "Zeit mit MIL an", "min", 2) { ab(it) },
        PidDef(0xA6, "Kilometerstand", "km", 4, 1) { d ->
            ((d[0].toLong() shl 24) or (d[1].toLong() shl 16) or (d[2].toLong() shl 8) or d[3].toLong()) / 10.0
        },
    )

    private val byPid = all.associateBy { it.pid }

    operator fun get(pid: Int): PidDef? = byPid[pid]

    /** Dekodiert eine Mode-01-Antwort (`41 pid data...`). */
    fun decode(payload: List<Int>): PidValue? {
        if (payload.size < 2 || payload[0] != 0x41) return null
        val def = byPid[payload[1]] ?: return null
        val data = payload.drop(2)
        if (data.size < def.bytes) return null
        return PidValue(def, def.formula(data))
    }

    /** Wertet eine Antwort auf `0100`, `0120`, … aus und liefert die unterstützten PIDs. */
    fun parseSupported(payload: List<Int>): Set<Int> {
        if (payload.size < 6 || payload[0] != 0x41) return emptySet()
        val base = payload[1]
        val result = mutableSetOf<Int>()
        for (i in 0 until 4) {
            val byte = payload[2 + i]
            for (bit in 0 until 8) {
                if (byte and (0x80 shr bit) != 0) result += base + i * 8 + bit + 1
            }
        }
        return result
    }
}
