package com.mipassat.app.feature.fuel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.core.ui.GlassCard
import com.mipassat.app.core.ui.HudLabel
import com.mipassat.app.core.ui.HudValue
import com.mipassat.app.core.util.Format
import com.mipassat.app.data.local.ExpenseEntity
import com.mipassat.app.data.local.RefuelEntity
import com.mipassat.app.domain.SpendCategory
import java.util.Locale

private val es = Locale("es", "ES")
private fun eur3(v: Double?) = v?.let { String.format(es, "%.3f €/L", it) } ?: "—"

/**
 * Combustible: repostajes (registro manual), estadísticas con gráficas y gastos de parking y peajes.
 * Las estadísticas se recalculan con cada dato nuevo (modelo de consumo ponderado).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun FuelScreen(vm: FuelViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(0) }
    var editRefuel by remember { mutableStateOf<RefuelEntity?>(null) }
    var newRefuel by remember { mutableStateOf(false) }
    var editExpense by remember { mutableStateOf<ExpenseEntity?>(null) }
    var newExpense by remember { mutableStateOf(false) }
    val tabs = listOf("Repostajes", "Estadísticas", "Parking y peajes")

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Column(Modifier.padding(16.dp, 16.dp, 16.dp, 8.dp)) {
                Text("Combustible", style = MaterialTheme.typography.displaySmall, color = Hud.Text)
                ui?.estimate?.levelNow?.let { lvl ->
                    Text(
                        "Depósito ~${(lvl * 100).toInt()} % · ${ui?.estimate?.rangeKm ?: "—"} km de autonomía",
                        style = MaterialTheme.typography.bodyMedium, color = Hud.TextMuted,
                    )
                }
            }
            SecondaryTabRow(
                selectedTabIndex = tab, containerColor = Hud.Background, contentColor = Hud.Cyan,
                indicator = { TabRowDefaults.SecondaryIndicator(Modifier.tabIndicatorOffset(tab), color = Hud.Cyan) },
            ) {
                tabs.forEachIndexed { i, t ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        selectedContentColor = Hud.Cyan, unselectedContentColor = Hud.TextMuted)
                }
            }
            val data = ui ?: return@Column
            when (tab) {
                0 -> RefuelList(data, onEdit = { editRefuel = it }, onDelete = vm::deleteRefuel)
                1 -> StatsTab(data)
                else -> ExpenseList(data, onEdit = { editExpense = it }, onDelete = vm::deleteExpense)
            }
        }
        if (tab != 1) {
            FloatingActionButton(
                onClick = { if (tab == 0) newRefuel = true else newExpense = true },
                containerColor = if (tab == 0) Hud.Amber else Hud.Cyan, contentColor = Hud.Background,
                modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            ) { Icon(Icons.Outlined.Add, if (tab == 0) "Añadir repostaje" else "Añadir gasto") }
        }
    }

    val data = ui
    if ((newRefuel || editRefuel != null) && data != null) {
        RefuelEditor(
            initial = editRefuel, currentKm = data.currentKm, lastKm = data.lastKm, stations = data.stations,
            onDismiss = { newRefuel = false; editRefuel = null },
            onSave = { vm.saveRefuel(it); newRefuel = false; editRefuel = null },
        )
    }
    if (newExpense || editExpense != null) {
        ExpenseEditor(
            initial = editExpense,
            onDismiss = { newExpense = false; editExpense = null },
            onSave = { vm.saveExpense(it); newExpense = false; editExpense = null },
        )
    }
}

@Composable
private fun RefuelList(data: FuelUi, onEdit: (RefuelEntity) -> Unit, onDelete: (RefuelEntity) -> Unit) {
    var confirm by remember { mutableStateOf<RefuelEntity?>(null) }
    LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { com.mipassat.app.feature.importer.ImportInvoiceButton() }
        item { Column { com.mipassat.app.feature.bank.StatementImportButton() } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MiniStat("Consumo medio", Format.one(data.estimate.litersPer100Km), "L/100", Modifier.weight(1f))
                MiniStat("Precio medio", data.estimate.avgPricePerLiter?.let { String.format(es, "%.3f", it) } ?: "—", "€/L", Modifier.weight(1f))
            }
        }
        if (data.refuels.isEmpty()) item {
            GlassCard(Modifier.fillMaxWidth()) {
                Text("Aún no hay repostajes.", color = Hud.Text)
                Text("Pulsa + para añadir el último. Con km en dos llenados seguidos se calcula el consumo real.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
        // Consumo de cada repostaje respecto al llenado anterior (para mostrarlo en la tarjeta).
        val consumption = data.stats.consumption.toMap()
        items(data.refuels, key = { it.id }) { r ->
            GlassCard(Modifier.fillMaxWidth().animateItem(), accent = Hud.Amber, onClick = { onEdit(r) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            listOfNotNull(Format.date(r.date), r.station).joinToString(" · "),
                            style = MaterialTheme.typography.titleSmall, color = Hud.Text,
                        )
                        Text(
                            listOfNotNull(
                                r.liters?.let { "${Format.one(it)} L" } ?: "litros pendientes",
                                r.pricePerLiter?.let(::eur3),
                                r.odometerKm?.let { "${Format.km(it)} km" },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = if (r.pending) Hud.Amber else Hud.TextMuted,
                        )
                        consumption[r.date]?.let {
                            Text("${Format.one(it)} L/100 km desde el llenado anterior", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(Format.eur(r.total), style = MaterialTheme.typography.titleMedium, color = Hud.Text)
                        if (!r.fullTank) Text("parcial", style = MaterialTheme.typography.labelSmall, color = Hud.TextMuted)
                    }
                    IconButton(onClick = { confirm = r }) { Icon(Icons.Outlined.DeleteOutline, "Borrar", tint = Hud.TextMuted) }
                }
            }
        }
    }
    confirm?.let { r ->
        ConfirmDelete("¿Borrar el repostaje del ${Format.date(r.date)} (${Format.eur(r.total)})?", onDismiss = { confirm = null }) { onDelete(r); confirm = null }
    }
}

@Composable
private fun ExpenseList(data: FuelUi, onEdit: (ExpenseEntity) -> Unit, onDelete: (ExpenseEntity) -> Unit) {
    var confirm by remember { mutableStateOf<ExpenseEntity?>(null) }
    LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MiniStat("Parking este año", Format.eur(data.stats.yearByCategory[SpendCategory.PARKING]), null, Modifier.weight(1f))
                MiniStat("Peajes este año", Format.eur(data.stats.yearByCategory[SpendCategory.TOLLS]), null, Modifier.weight(1f))
            }
        }
        if (data.expenses.isEmpty()) item {
            GlassCard(Modifier.fillMaxWidth()) {
                Text("Sin gastos de parking ni peajes.", color = Hud.Text)
                Text("Pulsa + para añadir uno. Los lavados no se incluyen.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
        items(data.expenses, key = { it.id }) { e ->
            val cat = if (e.category == "PEAJE") SpendCategory.TOLLS else SpendCategory.PARKING
            GlassCard(Modifier.fillMaxWidth().animateItem(), accent = cat.color, onClick = { onEdit(e) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(e.place ?: cat.label, style = MaterialTheme.typography.titleSmall, color = Hud.Text)
                        Text(listOfNotNull(cat.label, Format.date(e.date), e.notes).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
                    }
                    Text(Format.eur(e.amount), style = MaterialTheme.typography.titleMedium, color = Hud.Text)
                    IconButton(onClick = { confirm = e }) { Icon(Icons.Outlined.DeleteOutline, "Borrar", tint = Hud.TextMuted) }
                }
            }
        }
    }
    confirm?.let { e ->
        ConfirmDelete("¿Borrar este gasto de ${Format.eur(e.amount)}?", onDismiss = { confirm = null }) { onDelete(e); confirm = null }
    }
}

@Composable
private fun StatsTab(data: FuelUi) {
    val s = data.stats; val est = data.estimate
    LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MiniStat("Gasto este año", Format.eur(s.yearTotal), null, Modifier.weight(1f))
                MiniStat("Media mensual", Format.eur(s.avgMonthly), null, Modifier.weight(1f))
            }
        }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                HudLabel("Gasto mensual por categoría")
                Text("Últimos 12 meses · toca un mes para ver el desglose", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
                Spacer(Modifier.width(4.dp))
                ChartLegend(SpendCategory.entries.map { it.label to it.color })
                MonthlySpendChart(s.months)
                // Desglose del año en texto: la misma información sin depender del color.
                Text(
                    SpendCategory.entries.joinToString(" · ") { "${it.label} ${Format.eur(s.yearByCategory[it])}" },
                    style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted,
                )
            }
        }
        item {
            GlassCard(Modifier.fillMaxWidth(), accent = Hud.Amber) {
                HudLabel("Depósito estimado día a día")
                Text(
                    if (est.fromTrips) "Últimos 90 días · baja con los km de cada viaje (Bluetooth + GPS) a ${Format.one(est.tripLitersPer100)} L/100 km y sube en cada repostaje"
                    else "Últimos 90 días · baja con el consumo diario aprendido y sube en cada repostaje",
                    style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted,
                )
                TankCurveChart(est.curve, est.capacityL)
                Text(
                    listOfNotNull(
                        est.kmPerDay?.let { "~${Format.one(it)} km/día" },
                        "Consumo diario ~${Format.one(est.litersPerDay)} L",
                        est.nextRefuelDay?.let { "repostar ~${Format.date(it)}" },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted,
                )
            }
        }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                HudLabel("Consumo (L/100 km)")
                if (s.consumption.size < 2) {
                    Text("Hacen falta al menos tres llenados con km para ver la evolución.", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
                } else {
                    TimeLineChart(
                        s.consumption, SpendCategory.FUEL.color,
                        format = { "${Format.one(it)} L/100 km" }, axisFormat = { Format.one(it) },
                        reference = est.litersPer100Km, referenceLabel = "media",
                    )
                }
            }
        }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                HudLabel("Precio por litro")
                if (s.prices.size < 2) {
                    Text("Hacen falta al menos dos repostajes con litros.", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
                } else {
                    TimeLineChart(
                        s.prices, SpendCategory.FUEL.color,
                        format = { eur3(it) }, axisFormat = { String.format(es, "%.2f", it) },
                        reference = est.avgPricePerLiter, referenceLabel = "media",
                    )
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MiniStat("Días entre repostajes", est.avgDaysBetweenRefuels?.let { "%.0f".format(es, it) } ?: "—", "días", Modifier.weight(1f))
                MiniStat("Por repostaje", Format.eur(est.avgEurosPerRefuel), est.avgLitersPerRefuel?.let { "· ${Format.one(it)} L" }, Modifier.weight(1f))
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MiniStat("Litros (12 meses)", "%.0f".format(es, s.liters12m), "L", Modifier.weight(1f))
                MiniStat("Repostajes (12 meses)", "${s.refuels12m}", null, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String, unit: String?, modifier: Modifier = Modifier) {
    GlassCard(modifier) {
        HudLabel(label)
        HudValue(value, unit)
    }
}

@Composable
private fun ConfirmDelete(text: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Hud.BackgroundTop,
        title = { Text("Borrar") }, text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Borrar", color = Hud.Red) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar", color = Hud.TextMuted) } },
    )
}
