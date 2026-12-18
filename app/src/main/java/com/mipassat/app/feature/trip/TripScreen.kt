package com.mipassat.app.feature.trip

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import com.mipassat.app.data.local.ParkingEntity
import com.mipassat.app.data.local.TripEntity
import com.mipassat.app.data.location.Locator
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.data.settings.FuelType
import com.mipassat.app.data.settings.SettingsRepository
import com.mipassat.app.domain.FuelModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

data class TripUi(
    val trips: List<TripEntity> = emptyList(),
    val parking: ParkingEntity? = null,
    val litersPer100: Double = 5.6,
    val pricePerLiter: Double? = null,
    val carBtName: String? = null,
    val carBtAddress: String? = null,
)

@HiltViewModel
class TripViewModel @Inject constructor(
    private val repo: GarageRepository,
    private val settings: SettingsRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val ui = combine(repo.trips, repo.parking, repo.data) { t, p, d ->
        val est = FuelModel.estimate(
            d.refuels, d.settings.tankCapacityL, d.settings.fuelAnchorLevel, d.settings.fuelAnchorDate,
            LocalDate.now().toEpochDay(), d.settings.defaultLitersPer100,
            drives = d.drives, dashboardPer100 = d.settings.dashboardPer100,
        )
        // El gasto de cada viaje usa el mismo consumo con el que baja el depósito.
        TripUi(t, p, est.tripLitersPer100, est.avgPricePerLiter, d.settings.carBtName, d.settings.carBtAddress)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TripUi())

    val message = MutableStateFlow<Pair<String, Boolean>?>(null)
    val locating = MutableStateFlow(false)

    fun parkHere(note: String?) = viewModelScope.launch {
        locating.value = true
        val loc = Locator.current(context, 15_000)
        locating.value = false
        if (loc == null) { message.value = "No hay ubicación: activa el GPS y da permiso de ubicación." to true; return@launch }
        repo.saveParking(loc.latitude, loc.longitude, loc.accuracy.toDouble(), "MANUAL", note?.ifBlank { null })
        message.value = "Aparcamiento guardado (±${loc.accuracy.toInt()} m)." to false
    }

    fun setNote(p: ParkingEntity, note: String) = viewModelScope.launch { repo.updateParkingNote(p, note.ifBlank { null }) }
    fun clearParking(p: ParkingEntity) = viewModelScope.launch { repo.deleteParking(p.id) }
    fun deleteTrip(t: TripEntity) = viewModelScope.launch { repo.deleteTrip(t.id) }
    fun setCar(d: BtDevice?) = viewModelScope.launch { settings.setCarBluetooth(d?.address, d?.name) }
}

private val es = Locale.forLanguageTag("es-ES")
private val timeFmt = DateTimeFormatter.ofPattern("d MMM, HH:mm", es)
private fun when_(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(timeFmt)

fun ago(ms: Long): String {
    val min = (System.currentTimeMillis() - ms) / 60_000
    return when {
        min < 1 -> "ahora mismo"
        min < 60 -> "hace $min min"
        min < 60 * 24 -> "hace ${min / 60} h ${min % 60} min"
        else -> "hace ${min / (60 * 24)} días"
    }
}

private fun duration(ms: Long): String {
    val m = ms / 60_000
    return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
}

/** Abre la navegación hasta el coche (Google Maps o la app de mapas que haya). */
fun openMap(context: Context, lat: Double, lng: Double, label: String = "Mi Passat") {
    val uri = Uri.parse("geo:0,0?q=$lat,$lng(${Uri.encode(label)})")
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=$lat,$lng")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
}

/** Viajes, modo viaje, aparcamiento y Bluetooth del coche. */
@Composable
fun TripScreen(onBack: () -> Unit, vm: TripViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val live by TripTracker.state.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val locating by vm.locating.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pickCar by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<TripEntity?>(null) }

    // Permisos: ubicación (y notificaciones para el modo viaje), luego "todo el tiempo" aparte.
    var afterPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
    val locationPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.ACCESS_FINE_LOCATION] == true || res[Manifest.permission.ACCESS_COARSE_LOCATION] == true) afterPermission?.invoke()
        else vm.message.value = "Sin permiso de ubicación no se puede medir el viaje ni guardar dónde aparcas." to true
        afterPermission = null
    }
    fun withLocation(action: () -> Unit) {
        if (Locator.hasPermission(context)) action() else {
            afterPermission = action
            locationPerm.launch(buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }.toTypedArray())
        }
    }
    val backgroundPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val btPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) pickCar = true }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Volver", tint = Hud.Text) }
                Text("Viajes y aparcamiento", style = MaterialTheme.typography.headlineSmall, color = Hud.Text)
            }
        }

        // --- Modo viaje -----------------------------------------------------------------------------
        item {
            val t = live
            GlassCard(accent = if (t != null) Hud.Green else Hud.Cyan) {
                HudLabel("Modo viaje", color = if (t != null) Hud.Green else Hud.Cyan)
                // Se vuelve a mirar al terminar un viaje (finished cambia) o al empezar/parar.
                val lastFinished = TripTracker.finished.collectAsStateWithLifecycle().value
                val halfDone = remember(t, lastFinished) { if (t == null) TripTracker.interrupted(context) else null }
                if (t == null && halfDone != null) {
                    Text(
                        "Hay un viaje a medias: ${Format.one(halfDone.distanceM / 1000)} km desde las " +
                            java.time.Instant.ofEpochMilli(halfDone.startedAt).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withNano(0).withSecond(0) +
                            ". La app se cerró mientras medía.",
                        color = Hud.Amber, style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { withLocation { TripService.start(context) } },
                            colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background),
                        ) { Text("Continuar") }
                        OutlinedButton(onClick = { TripService.stop(context) }) { Text("Terminar y guardar", color = Hud.Cyan) }
                    }
                } else if (t == null) {
                    Text(
                        "Mide con el GPS los km del viaje, suma los km al cuentakilómetros, estima el gasóleo gastado y deja el coche aparcado donde acabes.",
                        color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
                    )
                    Button(
                        onClick = { withLocation { TripService.start(context) } },
                        colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background),
                    ) { Text("Empezar viaje") }
                    TripTracker.finished.collectAsStateWithLifecycle().value?.let { f ->
                        val km = f.distanceKm ?: 0.0
                        Text(
                            "Último: ${Format.one(km)} km en ${duration((f.endedAt ?: f.startedAt) - f.startedAt)} · " +
                                "~${Format.one(km * ui.litersPer100 / 100)} L" + (ui.pricePerLiter?.let { " · ~${Format.eur(km * ui.litersPer100 / 100 * it)}" } ?: ""),
                            color = Hud.Text, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                } else {
                    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                    LaunchedEffect(Unit) { while (true) { delay(1_000); now = System.currentTimeMillis() } }
                    val km = t.distanceM / 1000
                    val liters = km * ui.litersPer100 / 100
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1f)) { HudLabel("Distancia"); HudValue(Format.one(km), "km") }
                        Column(Modifier.weight(1f)) { HudLabel("Tiempo"); HudValue(duration(now - t.startedAt), null) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1f)) { HudLabel("Velocidad"); HudValue(t.speedKmh?.toInt()?.toString() ?: "—", "km/h") }
                        Column(Modifier.weight(1f)) {
                            HudLabel("Gasóleo"); HudValue(Format.one(liters), "L")
                            ui.pricePerLiter?.let { Text("~${Format.eur(liters * it)}", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    when {
                        t.parkedAt != null -> Text(
                            "Coche aparcado (Bluetooth desconectado). Si no vuelves a arrancar en " +
                                "${((t.parkedAt + TripService.PARK_GRACE_MS - now) / 1000).coerceAtLeast(0)} s, se guarda el viaje.",
                            color = Hud.Amber, style = MaterialTheme.typography.bodySmall,
                        )
                        !t.hasFix -> Text("Buscando señal GPS…", color = Hud.Amber, style = MaterialTheme.typography.bodySmall)
                        t.source == "BLUETOOTH" -> Text(
                            "Empezado al conectar el Bluetooth del coche: termina solo al aparcar.",
                            color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Button(
                        onClick = { TripService.stop(context) },
                        colors = ButtonDefaults.buttonColors(containerColor = Hud.Green, contentColor = Hud.Background),
                    ) { Text("Terminar viaje") }
                }
            }
        }

        // --- Aparcamiento ---------------------------------------------------------------------------
        item {
            GlassCard(accent = Hud.Amber) {
                HudLabel("Dónde está el coche", color = Hud.Amber)
                val p = ui.parking
                if (p == null) {
                    Text("Aún no hay ningún aparcamiento guardado.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("Aparcado ${ago(p.parkedAt)} (${when_(p.parkedAt)})", color = Hud.Text, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        listOfNotNull(
                            when (p.source) { "BLUETOOTH" -> "al apagar el coche"; "TRIP" -> "al terminar el viaje"; else -> "guardado a mano" },
                            p.accuracyM?.let { "±${it.toInt()} m" },
                        ).joinToString(" · "),
                        color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
                    )
                    var note by remember(p.id) { mutableStateOf(p.note ?: "") }
                    OutlinedTextField(
                        note, { note = it }, label = { Text("Nota (planta, plaza, calle…)") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (note != (p.note ?: "")) TextButton(onClick = { vm.setNote(p, note) }) { Text("Guardar nota", color = Hud.Cyan) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (p != null) Button(
                        onClick = { openMap(context, p.lat, p.lng) },
                        colors = ButtonDefaults.buttonColors(containerColor = Hud.Amber, contentColor = Hud.Background),
                    ) { Text("Cómo llegar") }
                    OutlinedButton(onClick = { withLocation { vm.parkHere(null) } }, enabled = !locating) {
                        Text(if (locating) "Localizando…" else "Aparcar aquí", color = Hud.Cyan)
                    }
                    if (p != null) TextButton(onClick = { vm.clearParking(p) }) { Text("Olvidar", color = Hud.TextMuted) }
                }
                message?.let { (t, err) -> Text(t, color = if (err) Hud.Red else Hud.Green, style = MaterialTheme.typography.bodySmall) }
            }
        }

        // --- Bluetooth del coche --------------------------------------------------------------------
        item {
            GlassCard {
                HudLabel("Bluetooth del coche")
                Text(
                    "Elige el Bluetooth del Passat: al conectarse se enciende el GPS y mide el viaje, y al apagar el coche se guarda dónde lo has dejado, sin abrir la app. Con esos km se calcula el gasóleo gastado y baja el depósito.",
                    color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
                )
                Text(ui.carBtName?.let { "Coche: $it" } ?: "Sin elegir", color = Hud.Text, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        if (CarBluetoothReceiver.hasPermission(context)) pickCar = true
                        else if (Build.VERSION.SDK_INT >= 31) btPerm.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    }) { Text(if (ui.carBtAddress == null) "Elegir" else "Cambiar", color = Hud.Cyan) }
                    if (ui.carBtAddress != null) TextButton(onClick = { vm.setCar(null) }) { Text("Quitar", color = Hud.TextMuted) }
                }
                if (ui.carBtAddress != null && !(Locator.hasPermission(context) && Locator.hasBackground(context))) {
                    Text(
                        "Para guardar el aparcamiento con la app cerrada, la ubicación tiene que estar en «Permitir todo el tiempo».",
                        color = Hud.Amber, style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(onClick = {
                        withLocation { if (Build.VERSION.SDK_INT >= 29) backgroundPerm.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
                    }) { Text("Permitir ubicación", color = Hud.Cyan) }
                }
            }
        }

        // --- Historial ------------------------------------------------------------------------------
        item { HudLabel("Viajes") }
        if (ui.trips.isEmpty()) item {
            Text("Aún no hay viajes.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
        }
        items(ui.trips, key = { it.id }) { t ->
            GlassCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(when_(t.startedAt), color = Hud.Text, style = MaterialTheme.typography.titleSmall)
                        Text(
                            listOfNotNull(
                                t.endedAt?.let { duration(it - t.startedAt) } ?: "en curso",
                                t.distanceKm?.let { "${Format.one(it)} km" },
                                t.distanceKm?.let { "~${Format.one(it * ui.litersPer100 / 100)} L" },
                                t.distanceKm?.let { km -> ui.pricePerLiter?.let { "~${Format.eur(km * ui.litersPer100 / 100 * it)}" } },
                                if (t.source == "BLUETOOTH") "Bluetooth" else "GPS",
                            ).joinToString(" · "),
                            color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (t.endLat != null && t.endLng != null) TextButton(onClick = { openMap(context, t.endLat, t.endLng, "Destino") }) { Text("Mapa", color = Hud.Cyan) }
                    IconButton(onClick = { confirmDelete = t }) { Icon(Icons.Outlined.DeleteOutline, "Borrar", tint = Hud.TextMuted) }
                }
            }
        }
    }

    if (pickCar) {
        val devices = remember { CarBluetoothReceiver.bonded(context) }
        AlertDialog(
            onDismissRequest = { pickCar = false },
            containerColor = Hud.BackgroundTop,
            title = { Text("Bluetooth del coche") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (devices.isEmpty()) Text("No hay dispositivos emparejados. Empareja antes el móvil con el Passat.")
                    devices.forEach { d ->
                        Text(
                            d.name, color = if (d.address == ui.carBtAddress) Hud.Cyan else Hud.Text,
                            modifier = Modifier.fillMaxWidth().clickable { vm.setCar(d); pickCar = false }.padding(vertical = 10.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickCar = false }) { Text("Cerrar", color = Hud.TextMuted) } },
        )
    }

    confirmDelete?.let { t ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = Hud.BackgroundTop,
            title = { Text("¿Borrar el viaje del ${when_(t.startedAt)}?") },
            text = { Text("Los km que sumó al cuentakilómetros se quedan.") },
            confirmButton = { TextButton(onClick = { vm.deleteTrip(t); confirmDelete = null }) { Text("Borrar", color = Hud.Red) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancelar", color = Hud.TextMuted) } },
        )
    }
}

/** Tarjeta de la pantalla principal: dónde está el coche y el viaje en curso. */
@Composable
fun ParkingSummaryCard(onOpen: () -> Unit, vm: TripViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val live by TripTracker.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val t = live
    GlassCard(accent = if (t != null) Hud.Green else Hud.Amber, onClick = onOpen) {
        if (t != null) {
            HudLabel("Viaje en curso", color = Hud.Green)
            HudValue(Format.one(t.distanceM / 1000), "km")
            Text("Toca para ver el viaje o terminarlo.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
        } else {
            HudLabel("Dónde está el coche", color = Hud.Amber)
            val p = ui.parking
            if (p == null) {
                Text("Sin aparcamiento guardado. Toca para aparcar aquí, empezar un viaje o elegir el Bluetooth del coche.",
                    color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
            } else {
                Text("Aparcado ${ago(p.parkedAt)}" + (p.note?.let { " · $it" } ?: ""), color = Hud.Text, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { openMap(context, p.lat, p.lng) }, contentPadding = PaddingValues(0.dp)) { Text("Cómo llegar", color = Hud.Amber) }
                    TextButton(onClick = onOpen) { Text("Viajes", color = Hud.Cyan) }
                }
            }
        }
    }
}
