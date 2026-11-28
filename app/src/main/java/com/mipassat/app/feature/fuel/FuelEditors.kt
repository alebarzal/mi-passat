package com.mipassat.app.feature.fuel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.core.ui.DateField
import com.mipassat.app.core.util.Format
import com.mipassat.app.data.local.ExpenseEntity
import com.mipassat.app.data.local.RefuelEntity
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToLong

private val es = Locale("es", "ES")
/** "12,5" o "12.5" → 12.5 */
private fun String.toDecimal(): Double? = replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }
private fun Double.fmt(decimals: Int) = String.format(es, "%.${decimals}f", this)
private fun decimalInput(v: String, max: Int = 9) = v.filter { it.isDigit() || it == ',' || it == '.' }.take(max)

/** Gasolineras habituales, para sugerir si aún no hay historial. */
private val COMMON_STATIONS = listOf("Repsol", "Cepsa", "BP", "Galp", "Shell", "Ballenoil", "Plenoil", "Petroprix")

private enum class Field { LITERS, PRICE, TOTAL }

/**
 * Alta o edición de un repostaje. Litros, €/L e importe se completan entre sí: el campo que no se
 * ha tocado entre los dos últimos se calcula con los otros dos.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RefuelEditor(
    initial: RefuelEntity?,
    currentKm: Int?,
    lastKm: Int?,
    stations: List<String>,
    onDismiss: () -> Unit,
    onSave: (RefuelEntity) -> Unit,
) {
    var date by remember { mutableStateOf(initial?.date?.let(LocalDate::ofEpochDay) ?: LocalDate.now()) }
    var liters by remember { mutableStateOf(initial?.liters?.fmt(2)?.trimEnd('0')?.trimEnd(',') ?: "") }
    var price by remember { mutableStateOf(initial?.pricePerLiter?.fmt(3) ?: "") }
    var total by remember { mutableStateOf(initial?.total?.fmt(2) ?: "") }
    var station by remember { mutableStateOf(initial?.station ?: "") }
    var km by remember { mutableStateOf(initial?.odometerKm?.toString() ?: "") }
    var full by remember { mutableStateOf(initial?.fullTank ?: true) }
    // Orden de edición, el más reciente primero: el tercero se calcula.
    val order = remember { mutableStateListOf(Field.TOTAL, Field.LITERS, Field.PRICE) }

    fun recompute(edited: Field) {
        order.remove(edited); order.add(0, edited)
        val l = liters.toDecimal(); val p = price.toDecimal(); val t = total.toDecimal()
        when (order[2]) {
            Field.TOTAL -> if (l != null && p != null) total = (l * p).fmt(2)
            Field.PRICE -> if (l != null && t != null) price = (t / l).fmt(3)
            Field.LITERS -> if (p != null && t != null) liters = (t / p).fmt(2)
        }
    }

    val l = liters.toDecimal(); val p = price.toDecimal(); val t = total.toDecimal()
    val kmValue = km.toIntOrNull()
    val kmWarning = kmValue != null && lastKm != null && initial == null && kmValue < lastKm
    val valid = t != null && (km.isEmpty() || kmValue != null)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Hud.BackgroundTop,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp, 0.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(if (initial == null) "Nuevo repostaje" else "Editar repostaje", style = MaterialTheme.typography.headlineSmall, color = Hud.Text)
            if (initial?.pending == true) {
                Text("Detectado automáticamente: falta confirmar los litros.", color = Hud.Amber, style = MaterialTheme.typography.bodySmall)
            }
            DateField("Fecha", date, { date = it })

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    liters, { liters = decimalInput(it, 6); recompute(Field.LITERS) }, label = { Text("Litros") },
                    singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                OutlinedTextField(
                    price, { price = decimalInput(it, 6); recompute(Field.PRICE) }, label = { Text("€/L") },
                    singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
            OutlinedTextField(
                total, { total = decimalInput(it); recompute(Field.TOTAL) }, label = { Text("Importe (€)") },
                singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                supportingText = { Text("Con dos de los tres datos se calcula el otro.", color = Hud.TextMuted) },
            )

            OutlinedTextField(station, { station = it.take(40) }, label = { Text("Gasolinera") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            val suggestions = (stations + COMMON_STATIONS).distinct().filter { it != station }.take(8)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(suggestions) { s ->
                    FilterChip(
                        selected = false, onClick = { station = s }, label = { Text(s) },
                        colors = FilterChipDefaults.filterChipColors(labelColor = Hud.TextMuted),
                    )
                }
            }

            OutlinedTextField(
                km, { v -> km = v.filter(Char::isDigit).take(7) }, label = { Text("Kilómetros") },
                placeholder = { currentKm?.let { Text("Ahora ~${Format.km(it)}") } },
                singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = kmWarning,
                supportingText = {
                    Text(
                        if (kmWarning) "Son menos km que en el último repostaje (${Format.km(lastKm)} km)."
                        else "Con km en dos llenados seguidos se calcula el consumo real.",
                        color = if (kmWarning) Hud.Amber else Hud.TextMuted,
                    )
                },
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Depósito lleno", color = Hud.Text, style = MaterialTheme.typography.bodyLarge)
                    Text("Lo devuelve al 100 % en la estimación.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
                }
                Switch(full, { full = it }, colors = SwitchDefaults.colors(checkedTrackColor = Hud.Amber, checkedThumbColor = Hud.Background))
            }

            Button(
                enabled = valid,
                onClick = {
                    onSave(
                        RefuelEntity(
                            id = initial?.id.orEmpty(),
                            garageId = initial?.garageId.orEmpty(),
                            date = date.toEpochDay(),
                            liters = l,
                            pricePerLiter = p ?: if (l != null && t != null) t / l else null,
                            total = ((t ?: 0.0) * 100).roundToLong() / 100.0,
                            station = station.trim().ifBlank { null },
                            odometerKm = kmValue,
                            fullTank = full,
                            pending = l == null,
                            source = initial?.source ?: "MANUAL",
                            updatedAt = 0,
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = Hud.Amber, contentColor = Hud.Background),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Guardar repostaje") }
        }
    }
}

/** Alta o edición de un gasto de parking o peaje (no se incluyen lavados). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpenseEditor(initial: ExpenseEntity?, onDismiss: () -> Unit, onSave: (ExpenseEntity) -> Unit) {
    var category by remember { mutableStateOf(initial?.category ?: "PARKING") }
    var date by remember { mutableStateOf(initial?.date?.let(LocalDate::ofEpochDay) ?: LocalDate.now()) }
    var amount by remember { mutableStateOf(initial?.amount?.fmt(2) ?: "") }
    var place by remember { mutableStateOf(initial?.place ?: "") }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }
    val a = amount.toDecimal()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Hud.BackgroundTop,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp, 0.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(if (initial == null) "Nuevo gasto" else "Editar gasto", style = MaterialTheme.typography.headlineSmall, color = Hud.Text)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("PARKING" to "Parking", "PEAJE" to "Peaje").forEach { (key, label) ->
                    FilterChip(
                        selected = category == key, onClick = { category = key }, label = { Text(label) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Hud.Cyan.copy(alpha = 0.16f), selectedLabelColor = Hud.Cyan),
                    )
                }
            }
            DateField("Fecha", date, { date = it })
            OutlinedTextField(
                amount, { amount = decimalInput(it, 8) }, label = { Text("Importe (€)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            OutlinedTextField(
                place, { place = it.take(60) }, label = { Text(if (category == "PEAJE") "Autopista / tramo" else "Lugar") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(notes, { notes = it.take(300) }, label = { Text("Nota") }, modifier = Modifier.fillMaxWidth())
            Button(
                enabled = a != null,
                onClick = {
                    onSave(
                        ExpenseEntity(
                            id = initial?.id.orEmpty(), garageId = initial?.garageId.orEmpty(), category = category,
                            date = date.toEpochDay(), amount = ((a ?: 0.0) * 100).roundToLong() / 100.0,
                            place = place.trim().ifBlank { null }, notes = notes.trim().ifBlank { null },
                            source = initial?.source ?: "MANUAL", updatedAt = 0,
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Guardar gasto") }
        }
    }
}
