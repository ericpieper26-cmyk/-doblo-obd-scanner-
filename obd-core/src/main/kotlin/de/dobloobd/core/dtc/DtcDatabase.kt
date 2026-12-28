package de.dobloobd.core.dtc

/**
 * Offline-Fehlertextdatenbank (deutsch). Unbekannte Codes erhalten eine Gruppenbeschreibung.
 */
class DtcDatabase private constructor(private val entries: Map<String, String>) {

    val size: Int get() = entries.size

    fun describe(code: String): String {
        val c = code.uppercase()
        entries[c]?.let { return it }
        return fallback(c)
    }

    /** `true`, wenn für den Code ein eigener Text hinterlegt ist. */
    fun isKnown(code: String): Boolean = code.uppercase() in entries

    private fun fallback(code: String): String {
        if (code.length != 5) return "Unbekannter Code"
        val system = code[0]
        val group = code[1]
        val sub = code[2]
        val manufacturer = when (system) {
            'P' -> group == '1' || group == '3'
            else -> group == '1' || group == '2'
        }
        if (manufacturer) {
            val area = when (system) {
                'P' -> "Antrieb"
                'C' -> "Fahrwerk (z. B. ABS/ESP)"
                'B' -> "Karosserie (z. B. Body Computer, Airbag)"
                else -> "Netzwerk/Kommunikation"
            }
            return "Herstellerspezifischer Fiat-Code – $area. Bedeutung siehe Werkstattdaten."
        }
        return when (system) {
            'P' -> when (sub) {
                '0', '1', '2' -> "Kraftstoff-/Luftzumessung"
                '3' -> "Zündsystem bzw. Verbrennungsaussetzer/Glühanlage"
                '4' -> "Zusätzliche Abgasreinigung (AGR, DPF, Abgassensoren)"
                '5' -> "Geschwindigkeit, Leerlaufregelung, Hilfseingänge"
                '6' -> "Steuergerät und Ausgangssignale"
                '7', '8', '9' -> "Getriebe"
                'A' -> "Hybridantrieb"
                else -> "Antrieb (genormt)"
            }
            'C' -> "Fahrwerk (genormt)"
            'B' -> "Karosserie (genormt)"
            else -> "Netzwerkkommunikation (genormt)"
        }.let { "$it – kein Detailtext hinterlegt" }
    }

    companion object {
        private const val RESOURCE = "/dtc_de.tsv"

        fun parse(text: String): DtcDatabase = DtcDatabase(
            text.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .mapNotNull { line ->
                    val idx = line.indexOf('\t')
                    if (idx <= 0) null else line.substring(0, idx).uppercase() to line.substring(idx + 1).trim()
                }
                .toMap(),
        )

        /** Lädt die mitgelieferte Datenbank aus dem Klassenpfad. */
        fun loadDefault(): DtcDatabase {
            val stream = DtcDatabase::class.java.getResourceAsStream(RESOURCE)
                ?: error("Ressource $RESOURCE fehlt")
            return stream.bufferedReader(Charsets.UTF_8).use { parse(it.readText()) }
        }
    }
}
