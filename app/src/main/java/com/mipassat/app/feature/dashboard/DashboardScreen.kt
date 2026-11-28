package com.mipassat.app.feature.dashboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.LocalGasStation
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Route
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
import com.mipassat.app.domain.MaintenanceStatus
import com.mipassat.app.domain.MaintenanceType
import com.mipassat.app.domain.Status
import com.mipassat.app.feature.dashboard.car3d.CarViewer
import com.mipassat.app.feature.dashboard.car3d.EnginePart
import com.mipassat.app.feature.maintenance.remainingText
import java.time.LocalDate
import com.mipassat.app.feature.dashboard.car3d.Hotspot

/**
 * Pantalla principal: coche 3D protagonista arriba, depósito 3D debajo y tarjetas resumen.
 */
@Composable
fun DashboardScreen(
    onOpenMaintenance: (CarZone?) -> Unit,
    onOpenFuel: () -> Unit,
    onOpenType: (MaintenanceType) -> Unit = { onOpenMaintenance(it.zone) },
    /** Pantallas sin pestaña: "viajes", "gasolineras", "guantera", "obd". */
    onOpenRoute: (String) -> Unit = {},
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
            bayCards = s.engineBay.associate { item ->
                val st = item.status
                item.part to com.mipassat.app.feature.dashboard.car3d.Callout(
                    CarZone.ENGINE, item.part.short, shortRemaining(st),
                    st.last?.let { "Último ${Format.date(it.date)}" } ?: "Toca para añadir",
                    st.status,
                )
            },
            selectedPart = s.selectedPart,
            onEnginePart = vm::selectPart,
            // Tarjetas: cada una lleva al Taller (o a Combustible) con lo suyo abierto.
            onCardClick = { zone ->
                vm.clearFocus()
                when (zone) {
                    CarZone.ENGINE -> onOpenType(MaintenanceType.ACEITE)
                    CarZone.FUEL -> onOpenFuel()
                    CarZone.TIRES -> s.tireType?.let(onOpenType) ?: onOpenMaintenance(CarZone.TIRES)
                    CarZone.DOCUMENTS -> s.nextDocumentType?.let(onOpenType) ?: onOpenMaintenance(CarZone.DOCUMENTS)
                    else -> onOpenMaintenance(zone)
                }
            },
            onPartCard = { part -> vm.clearFocus(); onOpenType(part.type) },
            // Con el capó abierto el visor crece para que quepan las tarjetas de las piezas.
            modifier = Modifier.fillMaxWidth().height(
                androidx.compose.animation.core.animateDpAsState(
                    if (s.focused == Hotspot.HOOD) 470.dp else 380.dp,
                    androidx.compose.animation.core.tween(600), label = "alto visor",
                ).value,
            ),
        )

        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AnimatedVisibility(s.focused != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                s.focused?.let { h ->
                    if (h == Hotspot.HOOD) EngineBayPanel(
                        s,
                        onSelect = vm::selectPart,
                        onOpenType = { vm.clearFocus(); onOpenType(it) },
                        onOpenAll = { vm.clearFocus(); onOpenMaintenance(CarZone.ENGINE) },
                        onClose = vm::clearFocus,
                    ) else FocusPanel(h, s, onClose = vm::clearFocus, onOpen = {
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
                        if (lvl < 0.12) "Queda poco combustible." else "Depósito por debajo de un cuarto.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (lvl < 0.12) Hud.Red else Hud.Amber,
                    )
                    TextButton(onClick = { onOpenRoute("gasolineras") }, contentPadding = PaddingValues(0.dp)) {
                        Text("Buscar la gasolinera más barata cerca", color = Hud.Amber)
                    }
                }
            }

            com.mipassat.app.feature.trip.ParkingSummaryCard(onOpen = { onOpenRoute("viajes") })

            QuickActions(onOpenRoute)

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

/** Accesos a lo que no tiene pestaña propia. */
@Composable
private fun QuickActions(onOpenRoute: (String) -> Unit) {
    val items = listOf(
        Triple("gasolineras", "Gasolineras", Icons.Outlined.LocalGasStation),
        Triple("guantera", "Guantera", Icons.Outlined.FolderOpen),
        Triple("viajes", "Viajes", Icons.Outlined.Route),
        Triple("obd", "OBD2", Icons.Outlined.Memory),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (route, label, icon) ->
            GlassCard(Modifier.weight(1f), onClick = { onOpenRoute(route) }) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    androidx.compose.material3.Icon(icon, null, tint = Hud.Cyan)
                    Text(label, style = MaterialTheme.typography.labelSmall, color = Hud.Text, maxLines = 1)
                }
            }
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

/**
 * Capó abierto: lo que hay que revisar en el vano motor, pieza a pieza. La pieza elegida (aquí o
 * tocándola en el coche) se despliega con qué mirar, lo que falta y el acceso a su historial.
 */
@Composable
private fun EngineBayPanel(
    s: DashboardState,
    onSelect: (EnginePart?) -> Unit,
    onOpenType: (MaintenanceType) -> Unit,
    onOpenAll: () -> Unit,
    onClose: () -> Unit,
) {
    val overall = s.zoneStatus[CarZone.ENGINE] ?: Status.UNKNOWN
    val selected = s.engineBay.firstOrNull { it.part == s.selectedPart }
    GlassCard(accent = Hud.status(overall).takeIf { overall != Status.UNKNOWN } ?: Hud.Cyan) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                HudLabel("Capó abierto", color = Hud.Cyan)
                Text("Vano motor", style = MaterialTheme.typography.titleMedium, color = Hud.Text)
            }
            StatusDot(overall)
        }
        val pending = s.engineBay.count { it.status.status == Status.SOON || it.status.status == Status.OVERDUE }
        val hint = "Toca una pieza en el coche o en la lista para ver qué revisar."
        Text(
            when (pending) {
                0 -> hint
                1 -> "1 cosa pide atención. $hint"
                else -> "$pending cosas piden atención. $hint"
            },
            style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted,
        )

        AnimatedVisibility(selected != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            // Mientras se cierra, selected ya es null: se recuerda la última para que no salte.
            val last = remember { arrayOfNulls<BayItem>(1) }
            if (selected != null) last[0] = selected
            last[0]?.let { item -> PartDetail(item, onOpen = { onOpenType(item.part.type) }) }
        }

        Column {
            s.engineBay.forEach { item -> PartRow(item, item.part == s.selectedPart) { onSelect(item.part) } }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onOpenAll, colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background)) {
                Text("Ver todo en Taller")
            }
            TextButton(onClick = onClose) { Text("Cerrar", color = Hud.TextMuted) }
        }
    }
}

@Composable
private fun PartDetail(item: BayItem, onOpen: () -> Unit) {
    val st = item.status
    val color = Hud.status(st.status)
    Column(
        Modifier
            .fillMaxWidth()
            .background(Color(0x14FFFFFF), RoundedCornerShape(12.dp))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(st.type.label, style = MaterialTheme.typography.titleSmall, color = Hud.Text, modifier = Modifier.weight(1f))
            StatusDot(st.status)
        }
        st.last?.let { last ->
            val km = last.odometerKm?.let { " · ${Format.km(it)} km" } ?: ""
            Text("Último: ${Format.date(last.date)}$km", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
        }
        Text(remainingText(st), style = MaterialTheme.typography.bodySmall, color = if (st.status == Status.UNKNOWN) Hud.TextMuted else color)
        st.progress?.let { HudProgress(it.toFloat(), st.status, Modifier.padding(vertical = 4.dp)) }
        Text(item.part.check, style = MaterialTheme.typography.bodySmall, color = Hud.Text)
        TextButton(onClick = onOpen, contentPadding = PaddingValues(0.dp)) {
            Text(if (st.last == null) "Añadir el último" else "Ver historial y añadir", color = Hud.Cyan)
        }
    }
}

@Composable
private fun PartRow(item: BayItem, selected: Boolean, onClick: () -> Unit) {
    val st = item.status
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) Hud.Cyan.copy(alpha = 0.10f) else Color.Transparent, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(st.status)
        Spacer(Modifier.width(10.dp))
        Text(st.type.label, style = MaterialTheme.typography.bodyMedium, color = Hud.Text, modifier = Modifier.weight(1f), maxLines = 1)
        Text(
            shortRemaining(st), style = MaterialTheme.typography.labelMedium, maxLines = 1,
            color = if (st.status == Status.UNKNOWN) Hud.TextMuted else Hud.status(st.status),
        )
    }
}

/** Lo que falta, en corto, para la lista del vano: km si se cuentan por km; si no, la fecha. */
private fun shortRemaining(st: MaintenanceStatus): String {
    if (st.last == null) return "Sin registro"
    if (st.status == Status.OVERDUE) return "Vencido"
    st.kmLeft?.let { return "${Format.km(it)} km" }
    st.dueDate?.let {
        val days = it.toEpochDay() - LocalDate.now().toEpochDay()
        return if (days <= 60) "$days días" else Format.date(it)
    }
    return "Hecho"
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
