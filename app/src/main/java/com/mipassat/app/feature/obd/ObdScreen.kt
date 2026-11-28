package com.mipassat.app.feature.obd

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.core.ui.GlassCard
import com.mipassat.app.core.ui.HudLabel
import com.mipassat.app.core.ui.HudValue
import com.mipassat.app.core.util.Format
import com.mipassat.app.data.obd.ObdClient
import com.mipassat.app.data.obd.ObdParser
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.data.settings.SettingsRepository
import com.mipassat.app.feature.trip.BtDevice
import com.mipassat.app.feature.trip.CarBluetoothReceiver
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject
import kotlin.math.roundToInt

data class ObdLive(
    val rpm: Int? = null,
    val speed: Int? = null,
    val coolant: Int? = null,
    val intake: Int? = null,
    val load: Int? = null,
    val fuelPct: Double? = null,
    val volts: Double? = null,
    val odometer: Double? = null,
)

data class ObdUi(
    val status: String = "Desconectado",
    val connected: Boolean = false,
    val busy: Boolean = false,
    val protocol: String? = null,
    val live: ObdLive = ObdLive(),
    val stored: List<String>? = null,
    val pending: List<String>? = null,
    val message: Pair<String, Boolean>? = null,
)

@HiltViewModel
class ObdViewModel @Inject constructor(
    private val repo: GarageRepository,
    private val settings: SettingsRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val ui = MutableStateFlow(ObdUi())
    val adapter = settings.settings.map { it.obdAddress to it.obdName }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null to null)
    private var client: ObdClient? = null
    private var poll: Job? = null

    fun choose(d: BtDevice) = viewModelScope.launch { settings.setObdAdapter(d.address, d.name) }

    fun connect() = viewModelScope.launch {
        val address = adapter.value.first ?: return@launch
        ui.value = ui.value.copy(busy = true, status = "Conectando…", message = null)
        runCatching {
            val c = ObdClient.connect(context, address)
            client = c
            ui.value = ui.value.copy(status = "Buscando el protocolo del coche…")
            val proto = c.init()
            ui.value = ui.value.copy(connected = true, busy = false, status = "Conectado", protocol = proto)
            // Cuentakilómetros (si el coche lo da) y averías una vez; datos en vivo cada segundo.
            readOdometer()
            readDtcs()
            poll = viewModelScope.launch { while (isActive && client != null) { readLive(); delay(1_000) } }
        }.onFailure {
            disconnect()
            ui.value = ui.value.copy(busy = false, status = "Desconectado",
                message = "No se pudo conectar: ${it.message ?: "el adaptador no responde"}. Con el contacto puesto y el adaptador enchufado, prueba otra vez." to true)
        }
    }

    private suspend fun readLive() {
        val c = client ?: return
        runCatching {
            ui.value = ui.value.copy(live = ui.value.live.copy(
                rpm = ObdParser.rpm(c.send("010C")),
                speed = ObdParser.speedKmh(c.send("010D")),
                coolant = ObdParser.coolantC(c.send("0105")),
                intake = ObdParser.intakeC(c.send("010F")),
                load = ObdParser.loadPct(c.send("0104")),
                fuelPct = ObdParser.fuelPct(c.send("012F")) ?: ui.value.live.fuelPct,
                volts = ObdParser.atVoltage(c.send("ATRV")) ?: ObdParser.moduleVoltage(c.send("0142")),
            ))
        }.onFailure { disconnect(); ui.value = ui.value.copy(message = "Se ha perdido la conexión con el adaptador." to true) }
    }

    private suspend fun readOdometer() {
        val km = client?.let { ObdParser.odometerKm(it.send("01A6")) }
        ui.value = ui.value.copy(live = ui.value.live.copy(odometer = km))
    }

    fun readDtcs() = viewModelScope.launch {
        val c = client ?: return@launch
        ui.value = ui.value.copy(busy = true)
        runCatching {
            ui.value = ui.value.copy(stored = ObdParser.dtcs(c.send("03", 6_000), 3), pending = ObdParser.dtcs(c.send("07", 6_000), 7))
        }
        ui.value = ui.value.copy(busy = false)
    }

    fun clearDtcs() = viewModelScope.launch {
        val c = client ?: return@launch
        runCatching { c.send("04", 6_000) }
        ui.value = ui.value.copy(message = "Códigos borrados. Si la avería sigue, volverán a aparecer." to false)
        readDtcs()
    }

    /** Guarda los km del coche (PID A6) en el cuentakilómetros de la app. */
    fun saveOdometer() = viewModelScope.launch {
        val km = ui.value.live.odometer ?: return@launch
        repo.setOdometer(km.roundToInt())
        ui.value = ui.value.copy(message = "Km actualizados: ${Format.km(km.roundToInt())} km." to false)
    }

    /** Usa el nivel de combustible del coche como punto de partida de la estimación del depósito. */
    fun saveFuel() = viewModelScope.launch {
        val pct = ui.value.live.fuelPct ?: return@launch
        settings.setFuelAnchor(pct / 100, LocalDate.now().toEpochDay())
        ui.value = ui.value.copy(message = "Nivel del depósito puesto al ${pct.roundToInt()} %." to false)
    }

    fun disconnect() {
        poll?.cancel(); poll = null
        client?.close(); client = null
        ui.value = ui.value.copy(connected = false, busy = false, status = "Desconectado")
    }

    override fun onCleared() { disconnect() }
}

/** OBD2: datos en vivo, averías y lectura de km y depósito con un adaptador ELM327 Bluetooth. */
@Composable
fun ObdScreen(onBack: () -> Unit, vm: ObdViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val adapter by vm.adapter.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pick by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val btPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) pick = true }
    DisposableEffect(Unit) { onDispose { vm.disconnect() } }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Volver", tint = Hud.Text) }
                Text("OBD2", style = MaterialTheme.typography.headlineSmall, color = Hud.Text)
            }
        }
        item {
            GlassCard(accent = if (ui.connected) Hud.Green else Hud.Cyan) {
                HudLabel("Adaptador", color = if (ui.connected) Hud.Green else Hud.Cyan)
                Text(
                    "Enchufa un adaptador ELM327 Bluetooth en la toma OBD (bajo el volante, a la izquierda), empareja el móvil con él " +
                        "(PIN 1234 o 0000) y pon el contacto.",
                    color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
                )
                Text(adapter.second?.let { "Adaptador: $it" } ?: "Sin elegir", color = Hud.Text)
                Text(ui.status + (ui.protocol?.let { " · protocolo $it" } ?: ""), color = if (ui.connected) Hud.Green else Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!ui.connected) Button(
                        onClick = vm::connect, enabled = adapter.first != null && !ui.busy,
                        colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background),
                    ) { Text(if (ui.busy) "Conectando…" else "Conectar") }
                    else OutlinedButton(onClick = vm::disconnect) { Text("Desconectar", color = Hud.Cyan) }
                    TextButton(onClick = {
                        if (CarBluetoothReceiver.hasPermission(context)) pick = true
                        else if (Build.VERSION.SDK_INT >= 31) btPerm.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    }) { Text(if (adapter.first == null) "Elegir adaptador" else "Cambiar", color = Hud.Cyan) }
                }
                ui.message?.let { (t, err) -> Text(t, color = if (err) Hud.Red else Hud.Green, style = MaterialTheme.typography.bodySmall) }
            }
        }
        if (ui.connected) {
            item {
                val l = ui.live
                GlassCard {
                    HudLabel("En vivo")
                    Row { Gauge("Revoluciones", l.rpm?.toString(), "rpm", Modifier.weight(1f)); Gauge("Velocidad", l.speed?.toString(), "km/h", Modifier.weight(1f)) }
                    Row { Gauge("Refrigerante", l.coolant?.toString(), "°C", Modifier.weight(1f)); Gauge("Admisión", l.intake?.toString(), "°C", Modifier.weight(1f)) }
                    Row { Gauge("Carga motor", l.load?.toString(), "%", Modifier.weight(1f)); Gauge("Batería", l.volts?.let { Format.one(it) }, "V", Modifier.weight(1f)) }
                    Row { Gauge("Depósito", l.fuelPct?.roundToInt()?.toString(), "%", Modifier.weight(1f)); Gauge("Cuentakm", l.odometer?.roundToInt()?.let { Format.km(it) }, "km", Modifier.weight(1f)) }
                    l.volts?.let { v ->
                        if (v < 12.2 && (l.rpm ?: 0) == 0) Text("Batería baja con el motor parado: puede costar arrancar.", color = Hud.Amber, style = MaterialTheme.typography.bodySmall)
                        if ((l.rpm ?: 0) > 500 && v < 13.2) Text("Con el motor en marcha la tensión debería pasar de 13,5 V: revisa el alternador.", color = Hud.Amber, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (l.fuelPct != null) OutlinedButton(onClick = vm::saveFuel) { Text("Usar nivel del depósito", color = Hud.Cyan) }
                        if (l.odometer != null) OutlinedButton(onClick = vm::saveOdometer) { Text("Guardar km", color = Hud.Cyan) }
                    }
                    if (l.odometer == null) Text("Este coche no da los km por OBD estándar; ponlos a mano en Ajustes.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
            item {
                val all = (ui.stored.orEmpty().map { it to false } + ui.pending.orEmpty().map { it to true })
                GlassCard(accent = if (all.isEmpty()) Hud.Green else Hud.Amber) {
                    HudLabel("Averías", color = if (all.isEmpty()) Hud.Green else Hud.Amber)
                    when {
                        ui.stored == null -> Text("Leyendo…", color = Hud.TextMuted)
                        all.isEmpty() -> Text("Sin códigos de avería del motor.", color = Hud.Green)
                        else -> all.forEach { (code, pending) ->
                            Column(Modifier.padding(vertical = 4.dp)) {
                                Text("$code${if (pending) " · pendiente" else ""}", color = Hud.Text, style = MaterialTheme.typography.titleSmall)
                                Text(ObdParser.describe(code) ?: "Código genérico: búscalo con el modelo del coche.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.readDtcs() }, enabled = !ui.busy) { Text("Volver a leer", color = Hud.Cyan) }
                        if (all.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Borrar códigos", color = Hud.Red) }
                    }
                    Text("Lee la centralita del motor (OBD2 genérico). Otras centralitas (ABS, airbag, cambio) necesitan VCDS u OBDeleven.",
                        color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    if (pick) {
        val devices = remember { CarBluetoothReceiver.bonded(context).sortedByDescending { d -> listOf("obd", "elm", "vlink", "v-link", "vgate", "icar").any { d.name.lowercase().contains(it) } } }
        AlertDialog(
            onDismissRequest = { pick = false },
            containerColor = Hud.BackgroundTop,
            title = { Text("Adaptador OBD2") },
            text = {
                Column {
                    if (devices.isEmpty()) Text("No hay dispositivos emparejados. Empareja antes el adaptador en los ajustes de Bluetooth.")
                    devices.forEach { d ->
                        Text(d.name, color = if (d.address == adapter.first) Hud.Cyan else Hud.Text,
                            modifier = Modifier.fillMaxWidth().clickable { vm.choose(d); pick = false }.padding(vertical = 10.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pick = false }) { Text("Cerrar", color = Hud.TextMuted) } },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = Hud.BackgroundTop,
            title = { Text("¿Borrar los códigos de avería?") },
            text = { Text("Se apaga el testigo de avería y se borran los datos de diagnóstico de la centralita del motor. Si la avería sigue, volverá a aparecer. Hazlo con el motor parado y el contacto puesto.") },
            confirmButton = { TextButton(onClick = { vm.clearDtcs(); confirmClear = false }) { Text("Borrar", color = Hud.Red) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancelar", color = Hud.TextMuted) } },
        )
    }
}

@Composable
private fun Gauge(label: String, value: String?, unit: String, modifier: Modifier) {
    Column(modifier.padding(vertical = 4.dp)) {
        HudLabel(label)
        HudValue(value ?: "—", unit)
    }
}

