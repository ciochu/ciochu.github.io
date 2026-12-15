package pl.ciochu.treadcoach.ui.diagnostics

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pl.ciochu.treadcoach.ble.BleLogEntry
import pl.ciochu.treadcoach.ble.gatt.GattCharacteristicInfo
import pl.ciochu.treadcoach.ble.gatt.GattServiceInfo
import pl.ciochu.treadcoach.domain.model.live.DiscoveredDevice
import pl.ciochu.treadcoach.domain.model.live.TreadmillCapabilities
import pl.ciochu.treadcoach.domain.model.live.TreadmillConnection
import pl.ciochu.treadcoach.domain.model.live.TreadmillLiveData
import pl.ciochu.treadcoach.domain.util.Pace
import pl.ciochu.treadcoach.protocol.shortName
import pl.ciochu.treadcoach.ui.theme.StatusColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SPEED_PRESETS = listOf(3.0, 5.0, 6.0, 8.0, 10.0)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(onBack: () -> Unit, vm: DiagnosticsViewModel = hiltViewModel()) {
    val scan by vm.scan.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val live by vm.liveData.collectAsStateWithLifecycle()
    val caps by vm.capabilities.collectAsStateWithLifecycle()
    val services by vm.services.collectAsStateWithLifecycle()
    val target by vm.targetSpeed.collectAsStateWithLifecycle()
    val log by vm.log.collectAsStateWithLifecycle()
    val last by vm.lastTreadmill.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(scan.message) {
        scan.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }
    var writeTarget by remember { mutableStateOf<GattCharacteristicInfo?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Diagnostyka BLE") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Wstecz")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        ) {
            item { ConnectionCard(connection, onDisconnect = vm::disconnect) }

            when (connection) {
                is TreadmillConnection.Connected -> {
                    item { LiveCard(live, target) }
                    item {
                        ControlsCard(
                            caps = caps,
                            live = live,
                            onStart = vm::start,
                            onPause = vm::pause,
                            onStop = vm::stopNow,
                            onStopGently = vm::stopGently,
                            onDelta = vm::changeSpeed,
                            onSpeed = vm::setSpeed,
                            onIncline = vm::setIncline,
                        )
                    }
                    caps?.let { c -> item { CapabilitiesCard(c) } }
                    gattSection(services, onRead = vm::read, onSubscribe = vm::subscribe, onWrite = { writeTarget = it })
                }
                is TreadmillConnection.Connecting -> Unit
                else -> scanSection(
                    scan = scan,
                    last = last?.let { it.address to it.name },
                    onToggleScan = vm::toggleScan,
                    onShowAll = vm::setShowAll,
                    onConnect = vm::connect,
                )
            }
            logSection(log, onClear = vm::clearLog)
        }
    }

    writeTarget?.let { c ->
        WriteDialog(
            characteristic = c,
            onDismiss = { writeTarget = null },
            onSend = { hex ->
                vm.write(c, hex)
                writeTarget = null
            },
        )
    }
}

@Composable
private fun ConnectionCard(connection: TreadmillConnection, onDisconnect: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val (label, color) = when (connection) {
                TreadmillConnection.Disconnected -> "Rozłączono" to MaterialTheme.colorScheme.onSurfaceVariant
                TreadmillConnection.Scanning -> "Skanowanie…" to MaterialTheme.colorScheme.onSurfaceVariant
                is TreadmillConnection.Connecting -> "Łączenie z ${connection.address}…" to StatusColors.warning
                is TreadmillConnection.Connected ->
                    "Połączono: ${connection.name ?: connection.address} · ${connection.protocol}" +
                        (if (connection.hasControl) "" else " · tylko odczyt") to StatusColors.ok
                is TreadmillConnection.Failed -> connection.reason to StatusColors.critical
            }
            Text(label, color = color, style = MaterialTheme.typography.titleMedium)
            if (connection is TreadmillConnection.Connecting) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (connection is TreadmillConnection.Connected || connection is TreadmillConnection.Connecting) {
                OutlinedButton(onClick = onDisconnect) { Text("Rozłącz") }
            }
        }
    }
}

private fun LazyListScope.scanSection(
    scan: ScanUiState,
    last: Pair<String, String?>?,
    onToggleScan: () -> Unit,
    onShowAll: (Boolean) -> Unit,
    onConnect: (String, String?) -> Unit,
) {
    last?.let { (address, name) ->
        item {
            Card(Modifier.fillMaxWidth().clickable { onConnect(address, name) }) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Ostatnia bieżnia", style = MaterialTheme.typography.labelMedium)
                        Text(name ?: address, style = MaterialTheme.typography.titleMedium)
                    }
                    Button(onClick = { onConnect(address, name) }) { Text("Połącz") }
                }
            }
        }
    }
    item {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onToggleScan) { Text(if (scan.scanning) "Zatrzymaj skan" else "Skanuj") }
            Spacer(Modifier.weight(1f))
            Text("Wszystkie urządzenia", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.width(8.dp))
            Switch(checked = scan.showAll, onCheckedChange = onShowAll)
        }
        if (scan.scanning) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
    }
    items(scan.visibleDevices, key = { it.address }) { d -> DeviceRow(d) { onConnect(d.address, d.name) } }
    if (!scan.scanning && scan.visibleDevices.isEmpty()) {
        item {
            Text(
                "Włącz bieżnię i naciśnij Skanuj. Moduł Corciano Giro widoczny jest jako „LJJ-sports”.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceRow(d: DiscoveredDevice, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(d.name ?: "(bez nazwy)", style = MaterialTheme.typography.titleSmall)
                Text("${d.address} · ${d.rssi} dBm", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    d.protocols.forEach { AssistChip(onClick = onClick, label = { Text(it.name) }) }
                    if (d.isLikelyTreadmill && d.protocols.isEmpty()) {
                        AssistChip(onClick = onClick, label = { Text("bieżnia?") })
                    }
                }
            }
            TextButton(onClick = onClick) { Text("Połącz") }
        }
    }
}

@Composable
private fun LiveCard(live: TreadmillLiveData, target: Double?) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("%.1f".format(live.speedKmh), style = MaterialTheme.typography.displayLarge)
            Text(
                "km/h · tempo ${Pace.formatFromSpeed(live.speedKmh)} /km" + (target?.let { " · cel %.1f".format(it) } ?: ""),
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.padding(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Metric("Dystans", live.distanceKm?.let { "%.2f km".format(it) })
                Metric("Czas", live.elapsedSec?.let(Pace::formatDuration))
                Metric("Nachyl.", live.inclinePercent?.let { "%.1f %%".format(it) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Metric("kcal", live.caloriesKcal?.toString())
                Metric("Tętno", live.heartRate?.toString())
            }
        }
    }
}

@Composable
private fun Metric(label: String, value: String?) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value ?: "—", style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlsCard(
    caps: TreadmillCapabilities?,
    live: TreadmillLiveData,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onStop: () -> Unit,
    onStopGently: () -> Unit,
    onDelta: (Double) -> Unit,
    onSpeed: (Double) -> Unit,
    onIncline: (Double) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Przy pierwszych testach stań obok pasa i trzymaj klucz bezpieczeństwa pod ręką.",
                style = MaterialTheme.typography.bodySmall,
                color = StatusColors.warning,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onStart) { Text("Start") }
                FilledTonalButton(onClick = onPause) { Text("Pauza") }
                Button(
                    onClick = onStopGently,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusColors.warning, contentColor = Color.Black),
                ) { Text("Stop płynny") }
                Button(
                    onClick = onStop,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusColors.critical),
                ) { Text("Stop") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(-0.5, -0.1, 0.1, 0.5).forEach { d ->
                    OutlinedButton(onClick = { onDelta(d) }) { Text(if (d > 0) "+$d" else "$d") }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SPEED_PRESETS.forEach { p ->
                    FilledTonalButton(onClick = { onSpeed(p) }) { Text("%.0f".format(p)) }
                }
            }
            var text by remember { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("km/h") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { text.replace(',', '.').toDoubleOrNull()?.let(onSpeed) }) { Text("Ustaw") }
            }
            caps?.speedRange?.let {
                Text(
                    "Zakres %.1f–%.1f km/h, krok %.1f (wartości spoza zakresu są przycinane)".format(it.minKmh, it.maxKmh, caps.speedIncrementKmh),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            caps?.inclineRange?.let { range ->
                val current = live.inclinePercent ?: 0.0
                val step = caps.inclineIncrementPercent
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Nachylenie (%.0f–%.0f %%)".format(range.start, range.endInclusive), Modifier.weight(1f))
                    OutlinedButton(onClick = { onIncline(current - step) }) { Text("−") }
                    OutlinedButton(onClick = { onIncline(current + step) }) { Text("+") }
                }
            }
        }
    }
}

@Composable
private fun CapabilitiesCard(c: TreadmillCapabilities) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Możliwości (${c.protocol})", style = MaterialTheme.typography.titleSmall)
            Text(if (c.canControl) "Sterowanie: przyznane" else "Sterowanie: odmówione", style = MaterialTheme.typography.bodySmall)
            c.features.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
        }
    }
}

private fun LazyListScope.gattSection(
    services: List<GattServiceInfo>,
    onRead: (GattCharacteristicInfo) -> Unit,
    onSubscribe: (GattCharacteristicInfo) -> Unit,
    onWrite: (GattCharacteristicInfo) -> Unit,
) {
    item { Text("Usługi GATT", style = MaterialTheme.typography.titleMedium) }
    items(services, key = { it.uuid.toString() }) { s ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Usługa ${s.uuid.shortName()}", style = MaterialTheme.typography.titleSmall)
                s.characteristics.forEach { c ->
                    Column {
                        Text(c.uuid.shortName(), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                        Text(c.propertyNames.joinToString(" "), style = MaterialTheme.typography.labelSmall)
                        Row {
                            if (c.canRead) TextButton(onClick = { onRead(c) }) { Text("Czytaj") }
                            if (c.canNotify || c.canIndicate) TextButton(onClick = { onSubscribe(c) }) { Text("Subskrybuj") }
                            if (c.canWrite || c.canWriteNoResponse) TextButton(onClick = { onWrite(c) }) { Text("Wyślij HEX") }
                        }
                    }
                }
            }
        }
    }
}

private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)

private fun LazyListScope.logSection(log: List<BleLogEntry>, onClear: () -> Unit) {
    item {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Log BLE", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onClear) { Text("Wyczyść") }
        }
    }
    items(log.takeLast(150).asReversed()) { e ->
        val color = when (e.direction) {
            BleLogEntry.Direction.TX -> StatusColors.warning
            BleLogEntry.Direction.RX -> StatusColors.ok
            BleLogEntry.Direction.ERROR -> StatusColors.critical
            BleLogEntry.Direction.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Text(
            "${timeFormat.format(Date(e.timeMs))} ${e.direction.name.padEnd(5)} ${e.source}  ${e.message}",
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = color,
        )
    }
}

@Composable
private fun WriteDialog(characteristic: GattCharacteristicInfo, onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var hex by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Zapis do ${characteristic.uuid.shortName()}") },
        text = {
            OutlinedTextField(
                value = hex,
                onValueChange = { hex = it },
                label = { Text("HEX, np. 02 F4 01") },
                singleLine = true,
            )
        },
        confirmButton = { TextButton(onClick = { onSend(hex) }) { Text("Wyślij") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } },
    )
}
