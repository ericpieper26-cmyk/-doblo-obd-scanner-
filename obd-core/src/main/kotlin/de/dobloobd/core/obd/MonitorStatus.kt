package de.dobloobd.core.obd

/** Ergebnis von PID 0101: Motorkontrollleuchte, Fehleranzahl, Readiness (AU-relevant). */
data class MonitorStatus(
    val milOn: Boolean,
    val dtcCount: Int,
    val isDiesel: Boolean,
    val monitors: List<Monitor>,
    /** Antwortendes Steuergerät. */
    val ecu: String? = null,
) {
    data class Monitor(val name: String, val complete: Boolean)

    val allComplete: Boolean get() = monitors.all { it.complete }

    companion object {
        private val continuous = listOf("Verbrennungsaussetzer", "Kraftstoffsystem", "Komponenten")
        private val sparkMonitors = mapOf(
            0 to "Katalysator", 1 to "Kat.-Heizung", 2 to "Tankentlüftung", 3 to "Sekundärluft",
            5 to "Lambdasonde", 6 to "Lambdasondenheizung", 7 to "AGR/VVT",
        )
        private val dieselMonitors = mapOf(
            0 to "NMHC-Katalysator", 1 to "NOx/SCR", 3 to "Ladedruck",
            5 to "Abgassensor", 6 to "Partikelfilter (DPF)", 7 to "AGR/VVT",
        )

        fun parse(payload: List<Int>): MonitorStatus? {
            if (payload.size < 6 || payload[0] != 0x41 || payload[1] != 0x01) return null
            val (a, b, c, d) = payload.subList(2, 6)
            val diesel = b and 0x08 != 0
            val monitors = mutableListOf<Monitor>()
            continuous.forEachIndexed { i, name ->
                if (b and (1 shl i) != 0) monitors += Monitor(name, b and (1 shl (i + 4)) == 0)
            }
            (if (diesel) dieselMonitors else sparkMonitors).forEach { (bit, name) ->
                if (c and (1 shl bit) != 0) monitors += Monitor(name, d and (1 shl bit) == 0)
            }
            return MonitorStatus(a and 0x80 != 0, a and 0x7F, diesel, monitors)
        }
    }
}
