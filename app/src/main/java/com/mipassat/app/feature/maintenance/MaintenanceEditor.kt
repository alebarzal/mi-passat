package com.mipassat.app.feature.maintenance

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.core.util.Format
import com.mipassat.app.data.local.MaintenanceEntity
import com.mipassat.app.domain.MaintenanceStatus
import com.mipassat.app.domain.MaintenanceType
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private val TIRE_TYPES = setOf(MaintenanceType.NEUMATICOS_DELANTEROS, MaintenanceType.NEUMATICOS_TRASEROS)

/** "12,5" o "12.5" → 12.5 */
private fun String.toDecimal(): Double? = replace(',', '.').toDoubleOrNull()

/**
 * Alta o edición de un registro de mantenimiento: fecha, km, precio, taller, notas y foto del ticket.
 * Para ITV, seguro e impuesto pide la fecha de vencimiento; para neumáticos, marca y medida.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MaintenanceEditor(
    initial: MaintenanceEntity?,
    initialType: MaintenanceType?,
    currentKm: Int?,
    onPickTicket: suspend (Uri) -> String?,
    onDismiss: () -> Unit,
    onSave: (MaintenanceEntity) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf(initial?.type?.let(MaintenanceType::from) ?: initialType ?: MaintenanceType.ACEITE) }
    var date by remember { mutableStateOf(initial?.date?.let(LocalDate::ofEpochDay) ?: LocalDate.now()) }
    var due by remember { mutableStateOf(initial?.dueDate?.let(LocalDate::ofEpochDay)) }
    var km by remember { mutableStateOf(initial?.odometerKm?.toString() ?: currentKm?.toString().orEmpty()) }
    var cost by remember { mutableStateOf(initial?.cost?.let { String.format(java.util.Locale("es", "ES"), "%.2f", it).removeSuffix(",00") }.orEmpty()) }
    var workshop by remember { mutableStateOf(initial?.workshop.orEmpty()) }
    var notes by remember { mutableStateOf(initial?.notes.orEmpty()) }
    val tire = initial?.let(::tireDetailsOf)
    var brand by remember { mutableStateOf(tire?.brand.orEmpty()) }
    var size by remember { mutableStateOf(tire?.size ?: "215/60 R16") }
    var photo by remember { mutableStateOf(initial?.ticketPhoto) }
    var pickDate by remember { mutableStateOf<String?>(null) }   // "date" o "due"

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { onPickTicket(uri)?.let { photo = it } }
    }

    // Por defecto, el vencimiento es la fecha + el intervalo del tipo (ITV al año, seguro al año...).
    val effectiveDue = due ?: type.defaultMonths?.takeIf { type.byDueDate }?.let { date.plusMonths(it.toLong()) }
    val valid = km.isEmpty() || km.toIntOrNull() != null

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Hud.BackgroundTop,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp, 0.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(if (initial == null) "Nuevo registro" else "Editar registro", style = MaterialTheme.typography.headlineSmall, color = Hud.Text)

            TypeDropdown(type, enabled = initial == null) { type = it }

            DateField("Fecha", date) { pickDate = "date" }
            if (type.byDueDate) DateField("Vence el", effectiveDue) { pickDate = "due" }

            OutlinedTextField(
                value = km, onValueChange = { v -> km = v.filter(Char::isDigit).take(7) },
                label = { Text("Kilómetros") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            OutlinedTextField(
                value = cost, onValueChange = { v -> cost = v.filter { it.isDigit() || it == ',' || it == '.' }.take(9) },
                label = { Text("Precio (€)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            if (type in TIRE_TYPES) {
                OutlinedTextField(brand, { brand = it.take(40) }, label = { Text("Marca y modelo") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(size, { size = it.take(20) }, label = { Text("Medida") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            OutlinedTextField(workshop, { workshop = it.take(60) }, label = { Text(if (type.byDueDate) "Compañía / estación" else "Taller") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(notes, { notes = it.take(500) }, label = { Text("Notas") }, minLines = 2, modifier = Modifier.fillMaxWidth())

            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Icon(Icons.Outlined.PhotoCamera, null); Spacer(Modifier.width(6.dp))
                    Text(if (photo == null) "Foto del ticket" else "Cambiar foto")
                }
                Spacer(Modifier.width(12.dp))
                photo?.let { TicketImage(it, Modifier.size(56.dp)) }
                if (photo != null) TextButton(onClick = { photo = null }) { Text("Quitar", color = Hud.TextMuted) }
            }

            Button(
                enabled = valid,
                onClick = {
                    onSave(
                        MaintenanceEntity(
                            id = initial?.id.orEmpty(),
                            garageId = initial?.garageId.orEmpty(),
                            type = type.name,
                            date = date.toEpochDay(),
                            odometerKm = km.toIntOrNull(),
                            cost = cost.toDecimal(),
                            workshop = workshop.trim().ifBlank { null },
                            notes = notes.trim().ifBlank { null },
                            detailsJson = if (type in TIRE_TYPES) TireDetails(brand.trim().ifBlank { null }, size.trim().ifBlank { null }).toJson() else null,
                            ticketPhoto = photo,
                            dueDate = if (type.byDueDate) effectiveDue?.toEpochDay() else null,
                            updatedAt = 0,
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Guardar") }
        }
    }

    pickDate?.let { which ->
        val start = if (which == "due") effectiveDue ?: LocalDate.now() else date
        val state = rememberDatePickerState(initialSelectedDateMillis = start.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickDate = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val d = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                        if (which == "due") due = d else date = d
                    }
                    pickDate = null
                }) { Text("Aceptar") }
            },
            dismissButton = { TextButton(onClick = { pickDate = null }) { Text("Cancelar") } },
        ) { DatePicker(state) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TypeDropdown(type: MaintenanceType, enabled: Boolean, onChange: (MaintenanceType) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { if (enabled) open = it }) {
        OutlinedTextField(
            value = type.label, onValueChange = {}, readOnly = true, enabled = enabled,
            label = { Text("Tipo") }, singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MaintenanceType.entries.forEach { t ->
                DropdownMenuItem(text = { Text(t.label) }, onClick = { onChange(t); open = false })
            }
        }
    }
}

@Composable
private fun DateField(label: String, value: LocalDate?, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Outlined.CalendarMonth, null); Spacer(Modifier.width(8.dp))
        Text("$label: ${Format.date(value)}", modifier = Modifier.weight(1f))
    }
}

/** Cambiar el intervalo de un tipo (vacío = vuelve al valor por defecto). */
@Composable
fun IntervalDialog(st: MaintenanceStatus, onDismiss: () -> Unit, onSave: (Int?, Int?) -> Unit) {
    var km by remember { mutableStateOf(st.intervalKm?.toString().orEmpty()) }
    var months by remember { mutableStateOf(st.intervalMonths?.toString().orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Hud.BackgroundTop,
        title = { Text("Intervalo · ${st.type.label}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    km, { v -> km = v.filter(Char::isDigit).take(6) }, label = { Text("Cada cuántos km") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(
                    months, { v -> months = v.filter(Char::isDigit).take(3) }, label = { Text("Cada cuántos meses") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Text(
                    "Por defecto: ${listOfNotNull(st.type.defaultKm?.let { "${Format.km(it)} km" }, st.type.defaultMonths?.let { "$it meses" }).joinToString(" o ")}. " +
                        "Avisa lo que llegue antes. Toca aquí para restaurarlo.",
                    style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted,
                    modifier = Modifier.clickable { km = st.type.defaultKm?.toString().orEmpty(); months = st.type.defaultMonths?.toString().orEmpty() },
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(km.toIntOrNull()?.takeIf { it > 0 }, months.toIntOrNull()?.takeIf { it > 0 }) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
