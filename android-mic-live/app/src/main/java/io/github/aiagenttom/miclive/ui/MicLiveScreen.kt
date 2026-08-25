package io.github.aiagenttom.miclive.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.aiagenttom.miclive.audio.EngineStatus
import io.github.aiagenttom.miclive.audio.LatencyPreset
import io.github.aiagenttom.miclive.audio.LoopbackSettings
import io.github.aiagenttom.miclive.audio.LoopbackState
import io.github.aiagenttom.miclive.audio.OutputDevice
import io.github.aiagenttom.miclive.audio.RouteInfo
import io.github.aiagenttom.miclive.audio.RouteMode
import kotlin.math.log10
import kotlin.math.roundToInt

data class MicLiveUiState(
    val status: EngineStatus = EngineStatus.STOPPED,
    val settings: LoopbackSettings = LoopbackSettings(),
    val levelDb: Float = LoopbackState.SILENCE_DB,
    val clipping: Boolean = false,
    val route: RouteInfo? = null,
    val outputs: List<OutputDevice> = emptyList(),
    val message: String? = null
) {
    val isLive: Boolean get() = status != EngineStatus.STOPPED
    val bluetoothOutputs: List<OutputDevice> get() = outputs.filter { it.isBluetooth }
}

@Composable
fun MicLiveScreen(
    state: MicLiveUiState,
    onToggleLive: () -> Unit,
    onSettingsChange: ((LoopbackSettings) -> LoopbackSettings) -> Unit,
    onRefreshDevices: () -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "MicLive",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Handy als Mikrofon – live auf den Bluetooth-Lautsprecher.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        state.message?.let { message ->
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    TextButton(onClick = onDismissMessage, modifier = Modifier.align(Alignment.End)) {
                        Text("OK")
                    }
                }
            }
        }

        LiveCard(state = state, onToggleLive = onToggleLive)

        SectionCard(title = "Ausgabegerät") {
            DeviceSelector(
                outputs = state.outputs,
                selectedId = state.settings.preferredDeviceId,
                enabled = true,
                onSelect = { id -> onSettingsChange { it.copy(preferredDeviceId = id) } },
                onRefresh = onRefreshDevices
            )
            if (state.bluetoothOutputs.isEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Kein Bluetooth-Ausgang gefunden. Koppele den Lautsprecher zuerst in den " +
                        "Android-Bluetooth-Einstellungen und verbinde ihn.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(Modifier.height(12.dp))
            ToggleRow(
                title = "Nur mit Bluetooth starten",
                subtitle = "Schutz gegen Rückkopplung: ohne verbundenes Bluetooth-Gerät wird nicht " +
                    "über den Telefonlautsprecher ausgegeben.",
                checked = state.settings.requireBluetooth,
                onCheckedChange = { value -> onSettingsChange { it.copy(requireBluetooth = value) } }
            )
        }

        SectionCard(title = "Übertragungsmodus") {
            ChipRow(
                options = RouteMode.entries.map { mode ->
                    ChipOption(
                        label = if (mode == RouteMode.MEDIA) "A2DP (Lautsprecher)" else "SCO (Headset)",
                        selected = state.settings.routeMode == mode,
                        onClick = { onSettingsChange { it.copy(routeMode = mode) } }
                    )
                }
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = when (state.settings.routeMode) {
                    RouteMode.MEDIA -> "Volle Bandbreite über den Medienpfad. Passt für jede Bluetooth-Box, " +
                        "bringt aber bauartbedingt rund 150–250 ms Verzögerung mit."
                    RouteMode.HEADSET -> "Telefonie-Verbindung (SCO/HFP): deutlich geringere Verzögerung, " +
                        "dafür Schmalband-Mono. Funktioniert nur mit Bluetooth-Headsets, nicht mit reinen Boxen."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SectionCard(title = "Pegel") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Verstärkung", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.weight(1f))
                Text(
                    text = formatGain(state.settings.gain),
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace
                )
            }
            Slider(
                value = state.settings.gain,
                onValueChange = { value -> onSettingsChange { it.copy(gain = value) } },
                valueRange = 0.2f..6f
            )
            ToggleRow(
                title = "Stumm",
                subtitle = "Die Verbindung bleibt offen, es wird nur Stille übertragen.",
                checked = state.settings.muted,
                onCheckedChange = { value -> onSettingsChange { it.copy(muted = value) } }
            )
        }

        SectionCard(title = "Latenz") {
            ChipRow(
                options = LatencyPreset.entries.map { preset ->
                    ChipOption(
                        label = when (preset) {
                            LatencyPreset.LOW -> "Niedrig"
                            LatencyPreset.BALANCED -> "Ausgewogen"
                            LatencyPreset.STABLE -> "Stabil"
                        },
                        selected = state.settings.latency == preset,
                        onClick = { onSettingsChange { it.copy(latency = preset) } }
                    )
                }
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Kleinere Puffer klingen direkter, können auf schwachen Geräten aber knacken. " +
                    "Bei Aussetzern eine Stufe stabiler wählen.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SectionCard(title = "Signalverarbeitung") {
            ToggleRow(
                title = "Rauschunterdrückung",
                subtitle = "Dämpft konstante Störgeräusche.",
                checked = state.settings.noiseSuppressor,
                onCheckedChange = { value -> onSettingsChange { it.copy(noiseSuppressor = value) } }
            )
            ToggleRow(
                title = "Echounterdrückung",
                subtitle = "Hilft gegen Rückkopplung, wenn Handy und Box im selben Raum stehen.",
                checked = state.settings.echoCanceler,
                onCheckedChange = { value -> onSettingsChange { it.copy(echoCanceler = value) } }
            )
            ToggleRow(
                title = "Automatische Aussteuerung",
                subtitle = "Gleicht laute und leise Sprecher an.",
                checked = state.settings.autoGainControl,
                onCheckedChange = { value -> onSettingsChange { it.copy(autoGainControl = value) } }
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Nicht jedes Gerät bietet alle drei Effekte an – nicht verfügbare werden " +
                    "stillschweigend übersprungen.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Text(
            text = "Tipp: Halte mindestens ein paar Meter Abstand zwischen Handy und Lautsprecher und " +
                "drehe die Verstärkung nur so weit auf, wie es nötig ist – sonst pfeift es.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun LiveCard(state: MicLiveUiState, onToggleLive: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (state.isLive) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = when (state.status) {
                    EngineStatus.STOPPED -> "Bereit"
                    EngineStatus.STARTING -> "Wird gestartet …"
                    EngineStatus.RUNNING -> if (state.settings.muted) "Live – stumm" else "Live"
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )

            LevelMeter(levelDb = state.levelDb, clipping = state.clipping, active = state.isLive)

            Text(
                text = if (state.isLive) formatDb(state.levelDb) else "–",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )

            Button(
                onClick = onToggleLive,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                colors = if (state.isLive) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                } else {
                    ButtonDefaults.buttonColors()
                }
            ) {
                Icon(
                    imageVector = if (state.isLive) Icons.Filled.Stop else Icons.Filled.Mic,
                    contentDescription = null
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (state.isLive) "Übertragung stoppen" else "Übertragung starten",
                    style = MaterialTheme.typography.titleMedium
                )
            }

            state.route?.let { route ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.Bluetooth,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "${route.outputName} · ${route.sampleRate / 1000} kHz · ~${route.bufferMs} ms",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

@Composable
private fun LevelMeter(levelDb: Float, clipping: Boolean, active: Boolean) {
    val fraction = if (!active) 0f else ((levelDb + 60f) / 60f).coerceIn(0f, 1f)
    val trackColor = MaterialTheme.colorScheme.surface
    val fillColor = when {
        clipping -> MaterialTheme.colorScheme.error
        fraction > 0.85f -> Color(0xFFE8A33D)
        else -> MaterialTheme.colorScheme.primary
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(16.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(trackColor)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction)
                .height(16.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(fillColor)
        )
    }
}

@Composable
private fun DeviceSelector(
    outputs: List<OutputDevice>,
    selectedId: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    onRefresh: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = outputs.firstOrNull { it.id == selectedId }?.name
        ?: "Automatisch (Systemausgabe)"

    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.weight(1f)) {
            OutlinedButton(
                onClick = { expanded = true },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = selectedLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1
                )
                Spacer(Modifier.weight(1f))
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    text = { Text("Automatisch (Systemausgabe)") },
                    onClick = {
                        onSelect(0)
                        expanded = false
                    }
                )
                outputs.forEach { device ->
                    DropdownMenuItem(
                        text = { Text(device.name) },
                        leadingIcon = {
                            if (device.isBluetooth) {
                                Icon(Icons.Filled.Bluetooth, contentDescription = null)
                            } else {
                                Icon(Icons.Filled.MicOff, contentDescription = null)
                            }
                        },
                        onClick = {
                            onSelect(device.id)
                            expanded = false
                        }
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = onRefresh, contentPadding = PaddingValues(12.dp)) {
            Icon(Icons.Filled.Refresh, contentDescription = "Geräte aktualisieren")
        }
    }
}

private data class ChipOption(val label: String, val selected: Boolean, val onClick: () -> Unit)

@Composable
private fun ChipRow(options: List<ChipOption>) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            FilterChip(
                selected = option.selected,
                onClick = option.onClick,
                label = { Text(option.label) }
            )
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

private fun formatDb(db: Float): String =
    if (db <= LoopbackState.SILENCE_DB) "still" else "${db.roundToInt()} dBFS"

private fun formatGain(gain: Float): String {
    val db = 20.0 * log10(gain.toDouble())
    val sign = if (db >= 0) "+" else ""
    return "${"%.1f".format(gain)}x ($sign${"%.1f".format(db)} dB)"
}
