package de.dobloobd.core.obd

/**
 * Bewertet Drehzahl und Raildruck während des Anlassens.
 *
 * Das Steuergerät kennt nur den Druck, nicht das defekte Bauteil. Deshalb nennt der Hinweis
 * mögliche Ursachen und kein einzelnes Teil. Die Schwelle ist ein Erfahrungswert für
 * Common-Rail-Diesel, kein Fiat-Sollwert.
 */
class StartDiagnosis {

    data class Result(val maxRailBar: Double, val maxRpm: Double, val samples: Int, val started: Boolean) {
        val pressureTooLow get() = !started && samples >= MIN_SAMPLES && maxRailBar < MIN_RAIL_BAR

        val text: String
            get() {
                val values = "Höchster Raildruck beim Anlassen: %.0f bar bei bis zu %.0f 1/min.".format(maxRailBar, maxRpm)
                return when {
                    started -> "$values Motor ist angesprungen."
                    samples < MIN_SAMPLES -> "$values Zu kurz für eine Bewertung."
                    pressureTooLow -> "$values Zu niedrig zum Anspringen (grob 200 bar nötig). Mögliche Ursachen: " +
                        "Luft im System, undichter Injektor, Druckregler oder Hochdruckpumpe. " +
                        "Welche es ist, zeigt eine Rücklaufmessung."
                    else -> "$values Druck reicht grob aus. Eher Injektoren, Ansteuerung oder Verdichtung prüfen."
                }
            }
    }

    var result: Result? = null
        private set

    private var cranking = false

    fun add(rpm: Double?, railBar: Double?) {
        if (rpm == null || railBar == null) return
        if (rpm < CRANK_MIN_RPM) {
            cranking = false
            return
        }
        val running = rpm >= RUNNING_RPM
        val previous = result
        if (!cranking) {
            // Läuft der Motor schon beim Einschalten der Anzeige, gibt es nichts zu bewerten.
            if (running) return
            cranking = true
            result = Result(railBar, rpm, 1, started = false)
            return
        }
        if (previous == null || previous.started) return
        result = if (running) previous.copy(started = true) else previous.copy(
            maxRailBar = maxOf(previous.maxRailBar, railBar),
            maxRpm = maxOf(previous.maxRpm, rpm),
            samples = previous.samples + 1,
        )
    }

    companion object {
        const val CRANK_MIN_RPM = 80.0
        const val RUNNING_RPM = 500.0
        const val MIN_RAIL_BAR = 200.0
        const val MIN_SAMPLES = 3
    }
}
