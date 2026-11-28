package com.mipassat.app.feature.importer

import android.content.ContextWrapper
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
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
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.core.ui.DateField
import com.mipassat.app.core.ui.GlassCard
import com.mipassat.app.core.ui.HudLabel
import com.mipassat.app.core.util.Format
import com.mipassat.app.data.importer.ImportRequests
import com.mipassat.app.data.importer.InvoiceImporter
import com.mipassat.app.data.importer.ParsedInvoice
import com.mipassat.app.data.local.MaintenanceEntity
import com.mipassat.app.data.local.RefuelEntity
import com.mipassat.app.data.repository.GarageRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Locale
import javax.inject.Inject

sealed interface ImportState {
    data object Idle : ImportState
    data object Reading : ImportState
    data class Error(val message: String) : ImportState
    data class Ready(
        val invoice: ParsedInvoice,
        val currentKm: Int?,
        val plateMatches: Boolean?,
        /** Ya hay registros con este número de factura. */
        val duplicate: Boolean,
    ) : ImportState
}

@HiltViewModel
class InvoiceImportViewModel @Inject constructor(
    private val importer: InvoiceImporter,
    private val repo: GarageRepository,
) : ViewModel() {
    private val _state = MutableStateFlow<ImportState>(ImportState.Idle)
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch {
            ImportRequests.pending.collect { uri -> if (uri != null) load(uri) }
        }
    }

    private fun load(uri: Uri) = viewModelScope.launch {
        _state.value = ImportState.Reading
        val result = importer.read(uri)
        val data = repo.data.first()
        _state.value = result.fold(
            onSuccess = { inv ->
                val plate = data.settings.plate.replace(" ", "")
                ImportState.Ready(
                    invoice = inv,
                    currentKm = data.currentKm,
                    plateMatches = inv.plate?.let { it.replace(" ", "").equals(plate, ignoreCase = true) },
                    duplicate = inv.invoiceNumber != null && data.maintenance.any { it.notes?.contains(inv.invoiceNumber) == true },
                )
            },
            onFailure = { ImportState.Error(it.message ?: "No se pudo leer el PDF.") },
        )
    }

    fun dismiss() { _state.value = ImportState.Idle; ImportRequests.pending.value = null }

    fun saveMaintenance(records: List<MaintenanceEntity>) = viewModelScope.launch {
        records.forEach { repo.saveMaintenance(it) }
        dismiss()
    }

    fun saveRefuel(r: RefuelEntity) = viewModelScope.launch { repo.saveRefuel(r); dismiss() }
}

/** Botón "Importar factura": abre el selector de archivos del sistema (solo PDF). */
@Composable
fun ImportInvoiceButton(modifier: Modifier = Modifier) {
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) ImportRequests.pending.value = uri }
    androidx.compose.material3.OutlinedButton(onClick = { picker.launch(arrayOf("application/pdf")) }, modifier = modifier) {
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.UploadFile, null, tint = Hud.Cyan)
        Spacer(Modifier.width(6.dp))
        Text("Importar factura PDF", color = Hud.Cyan)
    }
}

@Composable
private fun activityViewModel(): InvoiceImportViewModel {
    var ctx = LocalContext.current
    while (ctx !is ComponentActivity && ctx is ContextWrapper) ctx = ctx.baseContext
    return hiltViewModel(ctx as ComponentActivity)
}

/** Hoja de revisión: se muestra encima de cualquier pantalla cuando llega una factura. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InvoiceImportHost(vm: InvoiceImportViewModel = activityViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    if (state == ImportState.Idle) return
    ModalBottomSheet(
        onDismissRequest = vm::dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Hud.BackgroundTop,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp, 0.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Importar factura", style = MaterialTheme.typography.headlineSmall, color = Hud.Text)
            when (val s = state) {
                ImportState.Reading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = Hud.Cyan, strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Leyendo el PDF…", color = Hud.TextMuted)
                }
                is ImportState.Error -> {
                    Text(s.message, color = Hud.Red)
                    TextButton(onClick = vm::dismiss) { Text("Cerrar", color = Hud.TextMuted) }
                }
                is ImportState.Ready -> ReadyContent(s, vm)
                ImportState.Idle -> Unit
            }
        }
    }
}

@Composable
private fun ReadyContent(s: ImportState.Ready, vm: InvoiceImportViewModel) {
    val inv = s.invoice
    val context = LocalContext.current
    var date by remember(inv) { mutableStateOf(inv.date ?: LocalDate.now()) }
    var km by remember(inv) { mutableStateOf(inv.km?.toString() ?: "") }
    val es = Locale("es", "ES")

    GlassCard(Modifier.fillMaxWidth()) {
        HudLabel(if (inv.refuel != null) "Repostaje" else "Taller")
        Text(
            listOfNotNull(inv.workshop ?: inv.refuel?.station, inv.total?.let(Format::eur)).joinToString(" · ").ifBlank { "Factura" },
            style = MaterialTheme.typography.titleMedium, color = Hud.Text,
        )
        inv.invoiceNumber?.let { Text("Factura $it", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted) }
        when (s.plateMatches) {
            true -> Text("Matrícula ${inv.plate}: es tu coche", style = MaterialTheme.typography.bodySmall, color = Hud.Green)
            false -> Text("Ojo: la factura es de la matrícula ${inv.plate}, no de tu coche", style = MaterialTheme.typography.bodySmall, color = Hud.Amber)
            null -> Unit
        }
        if (s.duplicate) Text("Esta factura ya está importada.", style = MaterialTheme.typography.bodySmall, color = Hud.Amber)
    }

    DateField("Fecha", date, { date = it })
    OutlinedTextField(
        km, { v -> km = v.filter(Char::isDigit).take(7) }, label = { Text("Kilómetros") }, singleLine = true,
        placeholder = { s.currentKm?.let { Text("Ahora ~${Format.km(it)}") } },
        supportingText = { Text(if (inv.km == null) "La factura no trae los km: añádelos si los sabes." else "Leídos de la factura.", color = Hud.TextMuted) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
    )

    val refuel = inv.refuel
    if (refuel != null) {
        GlassCard(Modifier.fillMaxWidth(), accent = Hud.Amber) {
            Text(
                listOfNotNull(refuel.liters?.let { "${Format.one(it)} L" }, refuel.pricePerLiter?.let { String.format(es, "%.3f €/L", it) }, Format.eur(refuel.total))
                    .joinToString(" · "),
                color = Hud.Text,
            )
            if (refuel.liters == null) Text("Sin litros: quedará pendiente de completar.", color = Hud.Amber, style = MaterialTheme.typography.bodySmall)
        }
        Button(
            onClick = {
                vm.saveRefuel(
                    RefuelEntity(
                        id = "", garageId = "", date = date.toEpochDay(), liters = refuel.liters,
                        pricePerLiter = refuel.pricePerLiter ?: refuel.liters?.let { refuel.total / it },
                        total = refuel.total, station = refuel.station, odometerKm = km.toIntOrNull(), fullTank = true,
                        pending = refuel.liters == null, source = "PDF", updatedAt = 0,
                    )
                )
                Toast.makeText(context, "Repostaje importado", Toast.LENGTH_SHORT).show()
            },
            colors = ButtonDefaults.buttonColors(containerColor = Hud.Amber, contentColor = Hud.Background),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Importar repostaje") }
        return
    }

    HudLabel("Se añadirá al Taller")
    val include = remember(inv) { mutableStateListOf(*Array(inv.records.size) { true }) }
    val costs = remember(inv) { mutableStateListOf(*inv.records.map { String.format(es, "%.2f", it.cost) }.toTypedArray()) }
    inv.records.forEachIndexed { i, r ->
        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(include[i], { include[i] = it }, colors = CheckboxDefaults.colors(checkedColor = Hud.Cyan, checkmarkColor = Hud.Background))
                Column(Modifier.weight(1f)) {
                    Text(r.type.label, style = MaterialTheme.typography.titleSmall, color = Hud.Text)
                    Text(r.notes, style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted, maxLines = 4)
                }
                OutlinedTextField(
                    costs[i], { v -> costs[i] = v.filter { it.isDigit() || it == ',' || it == '.' }.take(8) },
                    label = { Text("€") }, singleLine = true, modifier = Modifier.width(96.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        }
    }
    Text(
        "El precio de lo que no es un mantenimiento concreto (chequeos, controles...) se suma al primero, para que el gasto cuadre con la factura.",
        style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted,
    )
    Button(
        enabled = include.any { it },
        onClick = {
            val records = inv.records.mapIndexedNotNull { i, r ->
                if (!include[i]) return@mapIndexedNotNull null
                MaintenanceEntity(
                    id = "", garageId = "", type = r.type.name, date = date.toEpochDay(), odometerKm = km.toIntOrNull(),
                    cost = costs[i].replace(',', '.').toDoubleOrNull(), workshop = inv.workshop,
                    notes = listOfNotNull(r.notes, inv.invoiceNumber?.let { "Factura $it" }).joinToString(". "),
                    updatedAt = 0,
                )
            }
            vm.saveMaintenance(records)
            Toast.makeText(context, "Factura importada: ${records.size} registro(s)", Toast.LENGTH_SHORT).show()
        },
        colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background),
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Importar al Taller") }
}
