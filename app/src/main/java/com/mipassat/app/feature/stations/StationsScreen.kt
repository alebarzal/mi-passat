package com.mipassat.app.feature.stations

import android.Manifest
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.mipassat.app.core.util.Format
import com.mipassat.app.data.location.Locator
import com.mipassat.app.data.prices.FuelPrices
import com.mipassat.app.data.prices.Station
import com.mipassat.app.data.settings.FuelType
import com.mipassat.app.data.settings.SettingsRepository
import com.mipassat.app.feature.trip.openMap
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

data class StationRow(val station: Station, val km: Double, val price: Double)

data class StationsUi(
    val loading: Boolean = false,
    val error: String? = null,
    val rows: List<StationRow> = emptyList(),
    val radiusKm: Int = 10,
    val sortByPrice: Boolean = true,
    val fuelLabel: String = "Gasóleo A",
    val tankL: Double = 66.0,
)

@HiltViewModel
class StationsViewModel @Inject constructor(
    private val prices: FuelPrices,
    private val settings: SettingsRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val ui = MutableStateFlow(StationsUi())
    private var raw: List<Pair<Station, Double>> = emptyList()

    fun load(radius: Int = ui.value.radiusKm) = viewModelScope.launch {
        ui.value = ui.value.copy(loading = true, error = null, radiusKm = radius)
        val loc = Locator.current(context, 10_000) ?: Locator.lastKnown(context)
        if (loc == null) {
            ui.value = ui.value.copy(loading = false, error = "No hay ubicación: activa el GPS y da permiso de ubicación.")
            return@launch
        }
        runCatching { prices.near(loc.latitude, loc.longitude, radius.toDouble()) }
            .onSuccess { raw = it; rebuild() }
            .onFailure { ui.value = ui.value.copy(loading = false, error = "No se pudieron descargar los precios: ${it.message}") }
    }

    fun sort(byPrice: Boolean) { ui.value = ui.value.copy(sortByPrice = byPrice); viewModelScope.launch { rebuild() } }

    private suspend fun rebuild() {
        val s = settings.settings.first()
        val diesel = s.fuelType == FuelType.DIESEL
        val rows = raw.mapNotNull { (st, km) -> (if (diesel) st.diesel else st.gasoline95)?.let { StationRow(st, km, it) } }
            .sortedWith(if (ui.value.sortByPrice) compareBy({ it.price }, { it.km }) else compareBy { it.km })
        ui.value = ui.value.copy(loading = false, rows = rows, fuelLabel = if (diesel) "Gasóleo A" else "Gasolina 95", tankL = s.tankCapacityL)
    }
}

private val es = Locale.forLanguageTag("es-ES")

/** Gasolineras cercanas con el precio de hoy, la más barata primero. */
@Composable
fun StationsScreen(onBack: () -> Unit, vm: StationsViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.load() }
    LaunchedEffect(Unit) {
        if (Locator.hasPermission(context)) vm.load()
        else perm.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    val cheapest = ui.rows.minOfOrNull { it.price }
    val priciest = ui.rows.maxOfOrNull { it.price }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Volver", tint = Hud.Text) }
                Column {
                    Text("Gasolineras", style = MaterialTheme.typography.headlineSmall, color = Hud.Text)
                    Text("${ui.fuelLabel} · precios oficiales de hoy", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
                }
            }
        }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf(5, 10, 25)) { r -> Chip("$r km", ui.radiusKm == r) { vm.load(r) } }
                item { Chip("Más barata", ui.sortByPrice) { vm.sort(true) } }
                item { Chip("Más cerca", !ui.sortByPrice) { vm.sort(false) } }
            }
        }
        if (cheapest != null && priciest != null && priciest > cheapest) item {
            GlassCard(accent = Hud.Green) {
                HudLabel("Ahorro", color = Hud.Green)
                Text(
                    "Llenar ${ui.tankL.toInt()} L en la más barata cuesta ${Format.eur((priciest - cheapest) * ui.tankL)} menos que en la más cara de la zona.",
                    color = Hud.Text, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (ui.loading) item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(color = Hud.Cyan, strokeWidth = 2.dp)
                Text("Buscando precios…", color = Hud.TextMuted)
            }
        }
        ui.error?.let { e -> item {
            Text(e, color = Hud.Red, style = MaterialTheme.typography.bodySmall)
            Button(onClick = { vm.load() }, colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background)) { Text("Reintentar") }
        } }
        if (!ui.loading && ui.error == null && ui.rows.isEmpty()) item {
            Text("No hay gasolineras con precio en ${ui.radiusKm} km. Prueba con más distancia.", color = Hud.TextMuted)
        }
        items(ui.rows, key = { it.station.id }) { row ->
            val s = row.station
            val best = row.price == cheapest
            GlassCard(Modifier.fillMaxWidth(), accent = if (best) Hud.Green else Hud.Cyan, onClick = { openMap(context, s.lat, s.lng, s.brand) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.brand.ifBlank { "Gasolinera" }, style = MaterialTheme.typography.titleSmall, color = Hud.Text)
                        Text("${s.address}, ${s.town.lowercase().replaceFirstChar { it.titlecase(es) }}", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted, maxLines = 1)
                        Text("${String.format(es, "%.1f", row.km)} km · ${s.schedule}", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted, maxLines = 1)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(String.format(es, "%.3f €", row.price), style = MaterialTheme.typography.titleMedium, color = if (best) Hud.Green else Hud.Text)
                        if (best) Text("la más barata", style = MaterialTheme.typography.labelSmall, color = Hud.Green)
                        else cheapest?.let { Text("+${String.format(es, "%.3f", row.price - it)}", style = MaterialTheme.typography.labelSmall, color = Hud.TextMuted) }
                    }
                }
            }
        }
        item { Text("Datos: Ministerio para la Transición Ecológica (geoportal de gasolineras). Toca una para ir.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) = FilterChip(
    selected = selected, onClick = onClick, label = { Text(text) },
    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Hud.Cyan.copy(alpha = 0.16f), selectedLabelColor = Hud.Cyan, labelColor = Hud.TextMuted),
)
