package de.dobloobd.core.elm

/** Vom ELM327 gemeldete Fehlerzustände. */
enum class ElmError(val token: String, val germanText: String) {
    NO_DATA("NO DATA", "Keine Antwort vom Fahrzeug"),
    UNABLE_TO_CONNECT("UNABLE TO CONNECT", "Keine Verbindung zum Fahrzeugbus (Zündung an?)"),
    CAN_ERROR("CAN ERROR", "CAN-Busfehler"),
    BUS_ERROR("BUS ERROR", "Busfehler"),
    BUS_BUSY("BUS BUSY", "Bus belegt"),
    FB_ERROR("FB ERROR", "Feedback-Fehler am Bus"),
    DATA_ERROR("DATA ERROR", "Fehlerhafte Daten"),
    BUFFER_FULL("BUFFER FULL", "Adapterpuffer voll"),
    RX_ERROR("<RX ERROR", "Empfangsfehler"),
    STOPPED("STOPPED", "Abgebrochen"),
    UNKNOWN_COMMAND("?", "Befehl vom Adapter nicht unterstützt"),
    GENERIC("ERROR", "Adapterfehler"),
}

class ElmException(val error: ElmError, val command: String) :
    Exception("${error.germanText} ('$command')")

/** Bereinigt die rohe ELM-Antwort und erkennt Fehlerzustände. */
object ElmResponse {

    private val noiseLines = listOf("SEARCHING", "BUS INIT")

    /**
     * Liefert die Nutzzeilen der Antwort (ohne Echo, ohne "SEARCHING..." usw.).
     * Fehlerzustände werden als [ElmError] in [Cleaned.error] gemeldet.
     */
    fun clean(raw: String, command: String): Cleaned {
        val lines = raw.split('\r', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filterNot { it.equals(command, ignoreCase = true) }
            .filterNot { line -> noiseLines.any { line.uppercase().startsWith(it) } }

        val error = lines.firstNotNullOfOrNull { matchError(it) }
        return Cleaned(lines.filter { matchError(it) == null }, error)
    }

    private fun matchError(line: String): ElmError? {
        val u = line.uppercase()
        if (u == "?") return ElmError.UNKNOWN_COMMAND
        return ElmError.entries
            .filter { it != ElmError.UNKNOWN_COMMAND }
            .firstOrNull { u.contains(it.token) }
    }

    data class Cleaned(val lines: List<String>, val error: ElmError?)
}
