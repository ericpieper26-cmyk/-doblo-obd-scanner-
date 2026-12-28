package de.dobloobd.app

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.dobloobd.core.dtc.DtcDatabase
import de.dobloobd.core.elm.AdapterInfo
import de.dobloobd.core.obd.ClearResult
import de.dobloobd.core.obd.EcuDtcs
import de.dobloobd.core.obd.MonitorStatus
import de.dobloobd.core.obd.ObdService
import de.dobloobd.core.obd.PidValue
import de.dobloobd.core.obd.StartDiagnosis
import de.dobloobd.core.transport.LoggingTransport
import de.dobloobd.core.transport.SimulatedTransport
import de.dobloobd.core.transport.TcpTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Connecting : ConnectionState
    data class Connected(val info: AdapterInfo, val demo: Boolean) : ConnectionState
    data class Failed(val message: String) : ConnectionState
}

data class UiState(
    val host: String = "192.168.0.10",
    val port: String = "35000",
    val demoMode: Boolean = false,
    val connection: ConnectionState = ConnectionState.Disconnected,
    val busy: Boolean = false,
    val dtcs: List<EcuDtcs>? = null,
    val clearResults: List<ClearResult>? = null,
    val vin: String? = null,
    val monitor: MonitorStatus? = null,
    val voltage: String? = null,
    val live: List<PidValue> = emptyList(),
    val liveRunning: Boolean = false,
    /** Aufgezeichnete Messwerte als CSV-Zeilen (Uhrzeit;Messwert;Wert;Einheit). */
    val recording: List<String> = emptyList(),
    val startResult: StartDiagnosis.Result? = null,
    val terminal: List<String> = emptyList(),
    val log: List<String> = emptyList(),
    /** Probleme beim letzten Auslesen (nicht lesbare Speicher, Fiat-Speicher nicht erreichbar). */
    val readProblems: List<String> = emptyList(),
    /** Welche Steuergeräte beim Scan geantwortet haben. */
    val ecuSummary: String? = null,
    /** Fortschritt des Steuergeräte-Scans, z. B. „Prüfe Airbag …“. */
    val scanStatus: String? = null,
    val message: String? = null,
) {
    val dtcCount get() = dtcs.orEmpty().sumOf { it.dtcs.size }

    val isConnected get() = connection is ConnectionState.Connected
}

class ScannerViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val wifi = WifiNetworkFinder(app)
    val dtcDb: DtcDatabase by lazy { DtcDatabase.loadDefault() }

    private val _state = MutableStateFlow(
        UiState(
            host = prefs.getString("host", "192.168.0.10")!!,
            port = prefs.getString("port", "35000")!!,
            demoMode = prefs.getBoolean("demo", false),
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var obd: ObdService? = null
    private var liveJob: Job? = null

    fun setHost(v: String) = _state.update { it.copy(host = v.trim()) }
    fun setPort(v: String) = _state.update { it.copy(port = v.filter(Char::isDigit).take(5)) }
    fun setDemo(v: Boolean) = _state.update { it.copy(demoMode = v) }
    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun connect() {
        val s = _state.value
        prefs.edit().putString("host", s.host).putString("port", s.port).putBoolean("demo", s.demoMode).apply()
        _state.update { it.copy(connection = ConnectionState.Connecting) }
        viewModelScope.launch {
            try {
                val transport = if (s.demoMode) {
                    SimulatedTransport()
                } else {
                    val port = s.port.toIntOrNull() ?: 35000
                    TcpTransport(s.host, port) { wifi.wifiSocketFactory() }
                }
                val service = ObdService(LoggingTransport(transport, ::appendLog), ::appendLog)
                val info = service.connect()
                obd = service
                _state.update { it.copy(connection = ConnectionState.Connected(info, s.demoMode), voltage = info.batteryVoltage, busy = true) }
                runCatching { loadVehicle(service) }
                runCatching { loadDtcs(service) }
            } catch (e: Exception) {
                obd?.disconnect()
                obd = null
                _state.update { it.copy(connection = ConnectionState.Failed(e.message ?: e.toString())) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun disconnect() {
        stopLive()
        obd?.disconnect()
        obd = null
        _state.update { UiState(host = it.host, port = it.port, demoMode = it.demoMode, log = it.log) }
    }

    fun readDtcs() = runObd { loadDtcs(it) }

    private suspend fun loadDtcs(svc: ObdService) {
        val generic = svc.readAllDtcs()
        val monitor = runCatching { svc.readMonitorStatus() }.getOrNull()
        val scan = runCatching {
            svc.readAllEcus { ecu -> _state.update { it.copy(scanStatus = "Prüfe $ecu …") } }
        }.getOrElse { e ->
            _state.update { it.copy(readProblems = listOf("Steuergeräte-Scan fehlgeschlagen: ${e.message}")) }
            emptyList()
        }

        val ecus = generic.ecus.map { it.copy(ecu = "${it.ecu} – OBD2") }.toMutableList()
        scan.filter { it.dtcs.isNotEmpty() }.forEach { ecus += EcuDtcs("${it.ecu} – Fiat-Fehlerspeicher", it.dtcs) }
        val truncated = scan.filter { it.truncated }.map { it.ecu }
        val problems = generic.problems.toMutableList()
        if (truncated.isNotEmpty()) {
            problems += "Antwort vom Adapter abgeschnitten bei: ${truncated.joinToString()} – evtl. nicht alle Codes sichtbar"
        }

        val reached = scan.filter { it.route != null }.map { it.ecu }
        val missing = scan.filter { it.route == null }.map { it.ecu }
        val summary = if (scan.isEmpty()) null else buildString {
            append("Erreicht: ").append(reached.ifEmpty { listOf("keines") }.joinToString())
            if (missing.isNotEmpty()) append("\nNicht erreicht: ").append(missing.joinToString())
        }
        _state.update {
            it.copy(
                dtcs = ecus, clearResults = null, readProblems = problems,
                ecuSummary = summary, scanStatus = null, monitor = monitor ?: it.monitor,
            )
        }
        val n = ecus.sumOf { it.dtcs.size }
        _state.update { it.copy(message = if (n == 0) "Keine Fehlercodes gefunden" else "$n Fehlercode(s) gefunden") }
    }

    fun clearDtcs() = runObd { svc ->
        val results = svc.clearDtcs()
        delay(1_000)
        loadDtcs(svc)
        _state.update { it.copy(clearResults = results) }
        _state.update {
            it.copy(message = if (results.all(ClearResult::success)) "Fehlerspeicher gelöscht" else results.joinToString { r -> r.message })
        }
    }

    fun refreshVehicle() = runObd { loadVehicle(it) }

    private suspend fun loadVehicle(svc: ObdService) {
        val vin = runCatching { svc.readVin() }.getOrNull()
        val monitor = runCatching { svc.readMonitorStatus() }.getOrNull()
        val voltage = svc.batteryVoltage()
        _state.update { it.copy(vin = vin, monitor = monitor, voltage = voltage ?: it.voltage) }
    }

    fun toggleLive() = if (liveJob?.isActive == true) stopLive() else startLive()

    private fun startLive() {
        val svc = obd ?: return
        if (_state.value.busy) return
        val start = StartDiagnosis()
        liveJob = viewModelScope.launch {
            _state.update { it.copy(liveRunning = true, recording = emptyList(), startResult = null) }
            try {
                val pids = svc.withReconnect { livePids() }
                if (pids.isEmpty()) {
                    _state.update { it.copy(message = "Keine Messwerte lesbar – bitte Log teilen") }
                    return@launch
                }
                while (isActive) {
                    try {
                        svc.ensureConnected()
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        _state.update { it.copy(live = emptyList(), message = "Verbindung weg: ${e.message}") }
                        delay(2_000)
                        continue
                    }
                    val rows = mutableListOf<String>()
                    val values = pids.mapNotNull { def ->
                        val value = try {
                            svc.readPid(def.pid)
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            null
                        }
                        value?.also { rows += "${now()};${def.name};${it.number};${def.unit}" }
                    }
                    start.add(values.find { it.def.pid == 0x0C }?.value, values.find { it.def.pid == 0x23 }?.value)
                    _state.update {
                        it.copy(live = values, startResult = start.result, recording = (it.recording + rows).takeLast(20_000))
                    }
                    delay(300)
                }
            } catch (e: Exception) {
                _state.update { it.copy(message = "Live-Daten: ${e.message}") }
            } finally {
                _state.update { it.copy(liveRunning = false) }
            }
        }
    }

    private fun stopLive() {
        liveJob?.cancel()
        liveJob = null
    }

    fun sendTerminal(cmd: String) {
        if (cmd.isBlank()) return
        val svc = obd ?: return
        viewModelScope.launch {
            val time = SimpleDateFormat("HH:mm:ss", Locale.GERMANY).format(Date())
            val reply = runCatching { svc.terminal(cmd) }.getOrElse { "Fehler: ${it.message}" }
            _state.update { it.copy(terminal = (it.terminal + "$time > ${cmd.uppercase()}" + reply).takeLast(200)) }
        }
    }

    private fun appendLog(line: String) {
        _state.update { it.copy(log = (it.log + "${now()} $line").takeLast(5_000)) }
    }

    private fun now(): String = SimpleDateFormat("HH:mm:ss.SSS", Locale.GERMANY).format(Date())

    /** Aufgezeichnete Live-Daten zum Teilen (öffnet auch in Excel/Tabellen). */
    fun buildRecording(): String = buildString {
        val s = _state.value
        appendLine("Doblo OBD – Messwerte ${SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(Date())}")
        s.startResult?.let { appendLine(it.text) }
        appendLine()
        appendLine("Uhrzeit;Messwert;Wert;Einheit")
        lastLinesForSharing(s.recording).forEach { appendLine(it) }
    }

    fun clearLog() = _state.update { it.copy(log = emptyList()) }

    /** Android bricht beim Teilen sehr großer Texte ab; deshalb nur die neuesten Zeilen. */
    private fun lastLinesForSharing(lines: List<String>, maxChars: Int = 150_000): List<String> {
        var used = 0
        return lines.takeLastWhile { used += it.length + 1; used <= maxChars }
    }

    /** Rohdaten-Log als Text zum Teilen. */
    fun buildLogReport(): String = buildString {
        val s = _state.value
        appendLine("Doblo OBD – Rohdaten-Log")
        (s.connection as? ConnectionState.Connected)?.let { appendLine("Adapter: ${it.info.version}, ${it.info.protocol}") }
        s.monitor?.let { appendLine("MIL: ${if (it.milOn) "AN" else "aus"}, gemeldet: ${it.dtcCount}") }
        appendLine()
        lastLinesForSharing(s.log).forEach { appendLine(it) }
    }

    /** Textbericht zum Teilen (WhatsApp, Mail, Werkstatt). */
    fun buildReport(): String = buildString {
        val s = _state.value
        appendLine("Doblo OBD – Fehlerbericht ${SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(Date())}")
        s.vin?.let { appendLine("FIN: $it") }
        s.voltage?.let { appendLine("Bordspannung: $it") }
        s.monitor?.let { appendLine("Motorkontrollleuchte: ${if (it.milOn) "AN" else "aus"}") }
        s.startResult?.let { appendLine("Startversuch: ${it.text}") }
        appendLine()
        val dtcs = s.dtcs.orEmpty()
        if (dtcs.isEmpty()) appendLine("Keine Fehlercodes.")
        dtcs.forEach { ecu ->
            appendLine(ecu.ecu)
            ecu.dtcs.forEach { d ->
                appendLine("  ${d.code} [${d.kind.label}${d.detail?.let { ", $it" } ?: ""}] ${dtcDb.describe(d.code)}")
            }
        }
        if (s.readProblems.isNotEmpty()) {
            appendLine()
            appendLine("Hinweise:")
            s.readProblems.forEach { appendLine("  - $it") }
        }
    }

    private fun runObd(block: suspend (ObdService) -> Unit) {
        val svc = obd ?: return
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            try {
                // Erst warten, bis die Live-Abfrage wirklich beendet ist, sonst mischen sich Antworten.
                liveJob?.cancelAndJoin()
                svc.withReconnect { block(this) }
            } catch (e: Exception) {
                _state.update { it.copy(message = e.message ?: e.toString()) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    override fun onCleared() {
        obd?.disconnect()
    }
}
