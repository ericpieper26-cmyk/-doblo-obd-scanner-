package de.dobloobd.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import de.dobloobd.app.BuildConfig
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.dobloobd.app.ConnectionState
import de.dobloobd.app.ScannerViewModel
import de.dobloobd.app.UiState

private enum class Tab(val title: String, val icon: ImageVector) {
    FAULTS("Fehler", Icons.Filled.Warning),
    LIVE("Live", Icons.Filled.Speed),
    VEHICLE("Fahrzeug", Icons.Filled.DirectionsCar),
    TERMINAL("Terminal", Icons.Filled.Terminal),
    LOG("Log", Icons.Filled.BugReport),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScannerApp(vm: ScannerViewModel, onShare: (String) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Doblo OBD v${BuildConfig.VERSION_NAME}") },
                actions = {
                    if (state.isConnected) {
                        IconButton(onClick = { onShare(vm.buildReport()) }) {
                            Icon(Icons.Filled.Share, contentDescription = "Bericht teilen")
                        }
                        IconButton(onClick = vm::disconnect) {
                            Icon(Icons.Filled.LinkOff, contentDescription = "Trennen")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (state.isConnected) {
                NavigationBar {
                    Tab.entries.forEachIndexed { i, t ->
                        NavigationBarItem(
                            selected = tab == i,
                            onClick = { tab = i },
                            icon = { Icon(t.icon, contentDescription = null) },
                            label = { Text(t.title) },
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!state.isConnected) {
                ConnectScreen(state, vm, onShare)
            } else {
                when (Tab.entries[tab]) {
                    Tab.FAULTS -> FaultsScreen(state, vm)
                    Tab.LIVE -> LiveScreen(state, vm, onShare)
                    Tab.VEHICLE -> VehicleScreen(state, vm)
                    Tab.TERMINAL -> TerminalScreen(state, vm)
                    Tab.LOG -> LogScreen(state, vm, onShare)
                }
            }
        }
    }
}

@Composable
private fun ConnectScreen(state: UiState, vm: ScannerViewModel, onShare: (String) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Adapter verbinden", style = MaterialTheme.typography.headlineSmall)
        Text(
            "1. Adapter in die OBD-Buchse stecken (unter dem Lenkrad, links).\n" +
                "2. Zündung einschalten.\n" +
                "3. Im Handy mit dem WLAN des Adapters verbinden (z. B. „WiFi_OBDII“). " +
                "Die Meldung „Kein Internet“ mit „Verbunden bleiben“ bestätigen.\n" +
                "4. Auf „Verbinden“ tippen.",
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            value = state.host, onValueChange = vm::setHost, label = { Text("IP-Adresse") },
            singleLine = true, enabled = !state.demoMode, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        OutlinedTextField(
            value = state.port, onValueChange = vm::setPort, label = { Text("Port") },
            singleLine = true, enabled = !state.demoMode, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = state.demoMode, onCheckedChange = vm::setDemo)
            Spacer(Modifier.width(8.dp))
            Text("Demo-Modus (ohne Auto ausprobieren)")
        }
        val connecting = state.connection is ConnectionState.Connecting
        Button(onClick = vm::connect, enabled = !connecting, modifier = Modifier.fillMaxWidth()) {
            if (connecting) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Verbinde …")
            } else {
                Text("Verbinden")
            }
        }
        (state.connection as? ConnectionState.Failed)?.let {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(
                    "Verbindung fehlgeschlagen: ${it.message}\n\n" +
                        "Tipps: Ist das Handy im Adapter-WLAN? Zündung an? " +
                        "Manche Adapter nutzen 192.168.4.1 oder Port 23.",
                    Modifier.padding(12.dp),
                )
            }
            if (state.log.isNotEmpty()) {
                OutlinedButton(onClick = { onShare(vm.buildLogReport()) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Rohdaten-Log teilen")
                }
            }
        }
        Text(
            "Gelesen werden die OBD2-Speicher und die Fiat-Fehlerspeicher von Motor, Getriebe, ABS, " +
                "Lenkung, Body Computer, Airbag, Kombiinstrument, Einparkhilfe und Radio – soweit sie über " +
                "den Adapter erreichbar sind.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FaultsScreen(state: UiState, vm: ScannerViewModel) {
    var confirmClear by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::readDtcs, enabled = !state.busy, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Refresh, null); Spacer(Modifier.width(6.dp)); Text("Auslesen")
                }
                Button(
                    onClick = { confirmClear = true },
                    enabled = !state.busy,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(Icons.Filled.DeleteForever, null); Spacer(Modifier.width(6.dp)); Text("Löschen")
                }
            }
        }
        state.monitor?.let { m ->
            item {
                val contradiction = m.milOn && state.dtcs != null && state.dtcCount == 0
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (m.milOn) MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                    ),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "Motorkontrollleuchte laut Steuergerät: ${if (m.milOn) "AN" else "aus"}" +
                                " · gemeldete OBD-Fehler: ${m.dtcCount}",
                            fontWeight = FontWeight.Medium,
                        )
                        if (contradiction) {
                            Text(
                                "Widerspruch: Leuchte an, aber kein Code lesbar. Bitte im Tab „Log“ " +
                                    "den Rohdaten-Log teilen, damit die Antworten des Adapters geprüft werden können.",
                            )
                        }
                    }
                }
            }
        }
        if (state.readProblems.isNotEmpty()) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Hinweise beim Auslesen", style = MaterialTheme.typography.titleSmall)
                        state.readProblems.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
        state.scanStatus?.let {
            item { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
        }
        state.ecuSummary?.let {
            item {
                Text(
                    "Steuergeräte-Scan\n$it",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val dtcs = state.dtcs
        when {
            dtcs == null -> item { Text("Noch nicht ausgelesen.") }
            dtcs.isEmpty() -> item {
                Card(Modifier.fillMaxWidth()) {
                    Text("Keine Fehlercodes gefunden.", Modifier.padding(16.dp))
                }
            }
            else -> dtcs.forEach { ecu ->
                item { Text(ecu.ecu, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
                items(ecu.dtcs) { d ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(d.code, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                Spacer(Modifier.width(12.dp))
                                Text(d.kind.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            Text(vm.dtcDb.describe(d.code))
                            d.detail?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                            Text(
                                "${d.system}${if (d.isManufacturerSpecific) " · Fiat-spezifisch" else ""}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        state.clearResults?.let { results ->
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Ergebnis Löschen", style = MaterialTheme.typography.titleSmall)
                        results.forEach { Text("${if (it.success) "✓" else "✗"} ${it.ecu}: ${it.message}") }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Fehlerspeicher löschen?") },
            text = {
                Text(
                    "• Zündung AN, Motor AUS.\n" +
                        "• Gelöscht werden Fehlercodes, Freeze-Frame-Daten und der Readiness-Status. " +
                        "Bis alle Prüfungen neu durchlaufen sind (einige Fahrten), besteht das Auto die AU/HU-Abfrage ggf. nicht.\n" +
                        "• Die Ursache wird dadurch nicht behoben – kehrt der Fehler zurück, liegt ein echter Defekt vor.",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; vm.clearDtcs() }) { Text("Löschen") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Abbrechen") }
            },
        )
    }
}

@Composable
private fun LiveScreen(state: UiState, vm: ScannerViewModel, onShare: (String) -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = vm::toggleLive, modifier = Modifier.fillMaxWidth(), enabled = !state.busy) {
            Text(if (state.liveRunning) "Stopp" else "Live-Daten starten")
        }
        if (state.recording.isNotEmpty()) {
            OutlinedButton(onClick = { onShare(vm.buildRecording()) }, modifier = Modifier.fillMaxWidth()) {
                Text("Messwerte teilen")
            }
        }
        state.startResult?.let {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (it.pressureTooLow) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("Startversuch", style = MaterialTheme.typography.titleSmall)
                    Text(it.text)
                }
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(state.live, key = { it.def.pid }) { v ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(v.def.name, Modifier.weight(1f))
                        Text(v.formatted, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

@Composable
private fun VehicleScreen(state: UiState, vm: ScannerViewModel) {
    val conn = state.connection as? ConnectionState.Connected
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(onClick = vm::refreshVehicle, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            Text("Aktualisieren")
        }
        InfoCard("Fahrzeug") {
            InfoRow("FIN", state.vin ?: "–")
            InfoRow("Bordspannung", state.voltage ?: "–")
        }
        state.monitor?.let { m ->
            InfoCard("Status") {
                InfoRow("Motorkontrollleuchte", if (m.milOn) "AN" else "aus")
                InfoRow("Gemeldete Fehler", m.dtcCount.toString())
                InfoRow("Zündungsart (OBD-Meldung)", if (m.isDiesel) "Selbstzünder (Diesel)" else "nicht als Diesel gemeldet")
                m.ecu?.let { InfoRow("Antwort von", it) }
            }
            InfoCard("Readiness (AU-Prüfungen)") {
                m.monitors.forEach { InfoRow(it.name, if (it.complete) "✓ fertig" else "… offen") }
            }
        }
        conn?.let {
            InfoCard("Adapter") {
                InfoRow("Version", it.info.version)
                InfoRow("Protokoll", it.info.protocol)
                if (it.demo) InfoRow("Modus", "Demo (simuliert)")
            }
        }
    }
}

@Composable
private fun TerminalScreen(state: UiState, vm: ScannerViewModel) {
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(state.terminal.size) {
        if (state.terminal.isNotEmpty()) listState.animateScrollToItem(state.terminal.size - 1)
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            "Rohbefehle an den ELM327, z. B. ATRV, ATDP, 0100, 03. Nur verwenden, wenn du weißt, was der Befehl tut.",
            style = MaterialTheme.typography.bodySmall,
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), state = listState) {
            items(state.terminal) { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input, onValueChange = { input = it }, singleLine = true,
                modifier = Modifier.weight(1f), label = { Text("Befehl") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (!state.busy) { vm.sendTerminal(input); input = "" } }),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { vm.sendTerminal(input); input = "" }, enabled = !state.busy) { Text("Senden") }
        }
    }
}

@Composable
private fun LogScreen(state: UiState, vm: ScannerViewModel, onShare: (String) -> Unit) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.log.size) {
        if (state.log.isNotEmpty()) listState.scrollToItem(state.log.size - 1)
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            "Alle Befehle an den Adapter und seine Rohantworten. Bei Problemen: auslesen, dann teilen.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onShare(vm.buildLogReport()) }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Share, null); Spacer(Modifier.width(6.dp)); Text("Log teilen")
            }
            OutlinedButton(onClick = vm::clearLog, modifier = Modifier.weight(1f)) { Text("Leeren") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState) {
            items(state.log) { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun InfoCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(0.45f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(0.55f), fontWeight = FontWeight.Medium, textAlign = TextAlign.End)
    }
}
