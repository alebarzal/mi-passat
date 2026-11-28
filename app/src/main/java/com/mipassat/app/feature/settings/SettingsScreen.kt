package com.mipassat.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mipassat.app.BuildConfig
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.core.ui.GlassCard
import com.mipassat.app.core.ui.HudLabel
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.data.settings.CarSettings
import com.mipassat.app.data.settings.FuelType
import com.mipassat.app.data.settings.SettingsRepository
import com.mipassat.app.feature.update.UpdateSettingsCard
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val repo: GarageRepository,
) : ViewModel() {
    val state: StateFlow<CarSettings?> = settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val km: StateFlow<Int?> = repo.currentKm.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setFuelType(t: FuelType) = viewModelScope.launch { settings.setFuelType(t) }
    fun setTank(l: Double) = viewModelScope.launch { settings.setTankCapacity(l) }
    fun setKm(km: Int) = viewModelScope.launch { repo.setOdometer(km) }
    fun setFuelLevel(level: Float) = viewModelScope.launch { settings.setFuelAnchor(level.toDouble(), LocalDate.now().toEpochDay()) }
}

/** Ajustes básicos (fase 1). La sincronización y el código para compartir llegan con Supabase. */
@Composable
fun SettingsScreen(vm: SettingsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val currentKm by vm.km.collectAsStateWithLifecycle()
    val settings = s ?: return

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Ajustes", style = MaterialTheme.typography.displaySmall, color = Hud.Text)

        GlassCard {
            HudLabel("Coche")
            Text("Volkswagen Passat B8 · 2015 · gris oscuro", color = Hud.Text, style = MaterialTheme.typography.bodyMedium)
            Text("Matrícula ${settings.plate}", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FuelType.entries.forEach { t ->
                    FilterChip(selected = settings.fuelType == t, onClick = { vm.setFuelType(t) }, label = { Text(t.label) })
                }
            }
        }

        GlassCard {
            HudLabel("Kilómetros")
            var km by remember(currentKm) { mutableStateOf(currentKm?.toString() ?: "") }
            OutlinedTextField(
                value = km, onValueChange = { v -> km = v.filter { it.isDigit() }.take(7) },
                label = { Text("Km actuales") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { km.toIntOrNull()?.let(vm::setKm) },
                enabled = km.toIntOrNull() != null && km.toIntOrNull() != currentKm,
                colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background),
            ) { Text("Guardar km") }
        }

        GlassCard(accent = Hud.Amber) {
            HudLabel("Depósito")
            var cap by remember(settings.tankCapacityL) { mutableStateOf(settings.tankCapacityL.toInt().toString()) }
            OutlinedTextField(
                value = cap, onValueChange = { v -> cap = v.filter { it.isDigit() }.take(3) },
                label = { Text("Capacidad (litros)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
            )
            LaunchedEffect(cap) { cap.toIntOrNull()?.takeIf { it in 20..150 }?.let { vm.setTank(it.toDouble()) } }
            var level by remember { mutableFloatStateOf(settings.fuelAnchorLevel?.toFloat() ?: 0.5f) }
            Text("Nivel actual aproximado: ${(level * 100).toInt()} %", color = Hud.Text, style = MaterialTheme.typography.bodyMedium)
            Slider(value = level, onValueChange = { level = it }, colors = SliderDefaults.colors(thumbColor = Hud.Amber, activeTrackColor = Hud.Amber))
            Button(
                onClick = { vm.setFuelLevel(level) },
                colors = ButtonDefaults.buttonColors(containerColor = Hud.Amber, contentColor = Hud.Background),
            ) { Text("Corregir nivel del depósito") }
            Text("Sirve de punto de partida: desde aquí la app estima el consumo día a día.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
        }

        GlassCard {
            HudLabel("Garaje")
            Text("Identificador: ${settings.garageId.take(8)}…", color = Hud.Text, style = MaterialTheme.typography.bodyMedium)
            Text("Compartir con tu pareja y sincronizar con Supabase llega en una fase próxima.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
        }

        UpdateSettingsCard()

        GlassCard {
            HudLabel("Créditos")
            // Atribución obligatoria por la licencia CC BY 4.0 del modelo 3D.
            Text(
                "Modelo 3D \"Volkswagen Passat B8\" de Mihai Candrea, publicado en Sketchfab por romanian_guy_0069, " +
                    "con licencia CC BY 4.0. Adaptado: color, escala y optimización para la app.",
                color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
            )
        }

        Text("Versión ${BuildConfig.VERSION_NAME}", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
    }
}
