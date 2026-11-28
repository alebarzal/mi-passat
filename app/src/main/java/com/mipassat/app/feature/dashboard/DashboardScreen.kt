package com.mipassat.app.feature.dashboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.core.ui.GlassCard
import com.mipassat.app.core.ui.HudLabel
import com.mipassat.app.core.ui.HudProgress
import com.mipassat.app.core.ui.HudValue
import com.mipassat.app.core.ui.StatusDot
import com.mipassat.app.core.util.Format
import com.mipassat.app.domain.CarZone
import com.mipassat.app.domain.Status
import com.mipassat.app.feature.dashboard.car3d.CarViewer
import com.mipassat.app.feature.dashboard.car3d.Hotspot

/**
 * Pantalla principal: coche 3D protagonista arriba, depósito 3D debajo y tarjetas resumen.
 */
@Composable
fun DashboardScreen(
    onOpenMaintenance: (CarZone?) -> Unit,
    onOpenFuel: () -> Unit,
    vm: DashboardViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()

    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color.Black, Color.Black, Hud.BackgroundTop, Hud.Background)))
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Header(s.plate)

        CarViewer(
            callouts = s.callouts,
            zoneStatus = s.zoneStatus,
            focused = s.focused,
            onHotspot = vm::focus,
            onClearFocus = vm::clearFocus,
            sweepKey = s.refuelSweep,
            modifier = Modifier.fillMaxWidth().height(380.dp),
        )

        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AnimatedVisibility(s.focused != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                s.focused?.let { h ->
                    FocusPanel(h, s, onClose = vm::clearFocus, onOpen = {
                        vm.clearFocus()
                        if (h.zone == CarZone.FUEL) onOpenFuel() else onOpenMaintenance(h.zone)
                    })
                }
            }

            if (s.needsSetup && !s.loading) SetupCard(onSave = vm::saveSetup)

            GlassCard(accent = Hud.Amber, onClick = onOpenFuel) {
                HudLabel("Depósito estimado")
                FuelTank(
                    level = s.fuel?.levelNow?.toFloat(),
                    liters = s.fuel?.litersNow,
                    rangeKm = s.fuel?.rangeKm,
                    capacityL = s.fuel?.capacityL ?: 70.0,
                    modifier = Modifier.fillMaxWidth().height(190.dp),
                    onClick = onOpenFuel,
                )
                val lvl = s.fuel?.levelNow
                if (lvl != null && lvl < 0.25) {
                    Text(
                        if (lvl < 0.12) "Queda poco combustible. Busca la gasolinera más barata cerca." else "Depósito por debajo de un cuarto.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (lvl < 0.12) Hud.Red else Hud.Amber,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SummaryCard("Kilometraje", Format.km(s.currentKm), "km", Modifier.weight(1f))
                SummaryCard(
                    "Consumo medio", Format.one(s.fuel?.litersPer100Km), "L/100",
                    Modifier.weight(1f),
                    hint = if (s.fuel?.litersPer100Km == null) "Necesita 2 llenados con km" else null,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SummaryCard("Gasto del mes", Format.eur(s.monthSpend), null, Modifier.weight(1f))
                SummaryCard(
                    "Combustible", s.fuel?.levelNow?.let { "${(it * 100).toInt()} %" } ?: "—", null,
                    Modifier.weight(1f), onClick = onOpenFuel,
                    hint = s.fuel?.nextRefuelDay?.let { "Repostar ~${Format.date(it)}" },
                )
            }
            NextMaintenanceCard(s, onClick = { onOpenMaintenance(null) })
        }
    }
}

@Composable
private fun Header(plate: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            HudLabel("Volkswagen Passat · 2015", color = Hud.Cyan)
            Text("Mi Passat", style = MaterialTheme.typography.displaySmall, color = Hud.Text)
        }
        // Matrícula con la franja azul europea.
        Row(
            Modifier
                .border(1.dp, Color(0xFFDDE3E8), RoundedCornerShape(5.dp))
                .background(Color(0xFFF2F4F6), RoundedCornerShape(5.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(10.dp).height(26.dp).background(Color(0xFF1F4FB5), RoundedCornerShape(topStart = 5.dp, bottomStart = 5.dp)))
            Text(plate, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), color = Color(0xFF111111), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun SummaryCard(
    label: String,
    value: String,
    unit: String?,
    modifier: Modifier = Modifier,
    hint: String? = null,
    onClick: (() -> Unit)? = null,
) {
    GlassCard(modifier, onClick = onClick) {
        HudLabel(label)
        HudValue(value, unit)
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
    }
}

@Composable
private fun NextMaintenanceCard(s: DashboardState, onClick: () -> Unit) {
    val n = s.nextMaintenance
    val status = n?.status ?: Status.UNKNOWN
    GlassCard(accent = Hud.status(status), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HudLabel("Próximo mantenimiento", Modifier.weight(1f))
            StatusDot(status)
        }
        if (n == null) {
            Text("Aún no hay registros de mantenimiento.", style = MaterialTheme.typography.bodyMedium, color = Hud.Text)
            Text("Añade el último cambio de aceite para empezar a calcular.", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
        } else {
            Text(n.type.label, style = MaterialTheme.typography.titleMedium, color = Hud.Text)
            val parts = listOfNotNull(
                n.kmLeft?.let { if (it >= 0) "faltan ${Format.km(it)} km" else "pasado ${Format.km(-it)} km" },
                n.dueDate?.let { "antes del ${Format.date(it)}" },
            )
            Text(parts.joinToString(" · ").replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall, color = Hud.status(status))
            Spacer(Modifier.height(4.dp))
            HudProgress((n.progress ?: 0.0).toFloat(), status)
        }
    }
}

@Composable
private fun FocusPanel(h: Hotspot, s: DashboardState, onClose: () -> Unit, onOpen: () -> Unit) {
    val callout = s.callouts.firstOrNull { it.zone == h.zone }
    val status = s.zoneStatus[h.zone] ?: Status.UNKNOWN
    val (title, action) = when (h.zone) {
        CarZone.TIRES -> "Neumáticos" to "Ver historial de neumáticos"
        CarZone.ENGINE -> "Aceite y filtros" to "Ver aceite y filtros"
        CarZone.FUEL -> "Combustible" to "Abrir combustible"
        CarZone.DOCUMENTS -> "Maletero · matrícula y kilómetros" to "Ver documentación"
        CarZone.GENERAL -> "Interior" to "Ver revisión e interior"
        else -> "Mantenimiento" to "Ver mantenimiento"
    }
    GlassCard(accent = Hud.status(status).takeIf { status != Status.UNKNOWN } ?: Hud.Cyan) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = Hud.Text, modifier = Modifier.weight(1f))
            StatusDot(status)
        }
        callout?.let {
            Text(it.value, style = MaterialTheme.typography.bodyMedium, color = Hud.Text)
            Text(it.detail, style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
        }
        if (h.zone == CarZone.GENERAL) {
            s.interior.forEach { (text, st) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(st)
                    Spacer(Modifier.width(8.dp))
                    Text(text, style = MaterialTheme.typography.bodySmall, color = Hud.Text)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onOpen, colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background)) { Text(action) }
            TextButton(onClick = onClose) { Text("Cerrar", color = Hud.TextMuted) }
        }
    }
}

@Composable
private fun SetupCard(onSave: (Int?, Float) -> Unit) {
    var km by remember { mutableStateOf("") }
    var level by remember { mutableFloatStateOf(0.5f) }
    GlassCard(accent = Hud.Cyan) {
        HudLabel("Primeros datos", color = Hud.Cyan)
        Text("Indica los km que marca ahora el Passat y cuánto combustible tiene, aproximadamente.", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
        OutlinedTextField(
            value = km, onValueChange = { v -> km = v.filter { it.isDigit() }.take(7) },
            label = { Text("Kilómetros actuales (opcional)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Depósito: ${(level * 100).toInt()} %", style = MaterialTheme.typography.bodyMedium, color = Hud.Text)
        Slider(value = level, onValueChange = { level = it }, colors = SliderDefaults.colors(thumbColor = Hud.Amber, activeTrackColor = Hud.Amber))
        Button(
            onClick = { onSave(km.toIntOrNull(), level) },
            colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background),
        ) { Text("Guardar") }
    }
}
