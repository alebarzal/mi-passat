package com.mipassat.app.feature.dashboard

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.core.util.Format
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.data.settings.SettingsRepository
import com.mipassat.app.domain.DashboardCalibration
import com.mipassat.app.domain.DashboardOcr
import com.mipassat.app.domain.DashboardReading
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.time.LocalDate
import java.util.Locale
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Estado del ajuste con foto del cuadro. */
sealed interface PhotoState {
    data object Idle : PhotoState
    data object Reading : PhotoState
    data class Review(val reading: DashboardReading, val capacityL: Double, val currentKm: Int?) : PhotoState
}

/**
 * Ajusta la estimación del depósito con una foto del cuadro: el texto se reconoce en el móvil
 * (ML Kit, sin conexión) y la foto no se guarda ni sale del teléfono.
 */
@HiltViewModel
class DashboardPhotoViewModel @Inject constructor(
    private val repo: GarageRepository,
    private val settings: SettingsRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val state = MutableStateFlow<PhotoState>(PhotoState.Idle)
    val message = MutableStateFlow<String?>(null)

    /** Archivo temporal para la cámara (se borra después de leerlo). */
    fun cameraUri(): Uri {
        val dir = File(context.cacheDir, "cuadro").apply { mkdirs() }
        val f = File(dir, "cuadro.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.files", f)
    }

    fun read(uri: Uri) = viewModelScope.launch {
        state.value = PhotoState.Reading
        val lines = runCatching { recognize(uri) }.getOrElse {
            message.value = "No se pudo leer la foto: ${it.message}"
            state.value = PhotoState.Idle
            return@launch
        }
        File(context.cacheDir, "cuadro").listFiles()?.forEach { it.delete() }
        val reading = DashboardOcr.parse(lines)
        val d = repo.data.first()
        if (reading.isEmpty) message.value = "No he encontrado datos en la foto. Puedes escribirlos a mano."
        state.value = PhotoState.Review(reading, d.settings.tankCapacityL, d.currentKm)
    }

    /** Sin foto: abre el formulario vacío para escribir lo que marca el cuadro. */
    fun manual() = viewModelScope.launch {
        val d = repo.data.first()
        state.value = PhotoState.Review(DashboardReading(), d.settings.tankCapacityL, d.currentKm)
    }

    fun dismiss() { state.value = PhotoState.Idle }

    fun apply(reading: DashboardReading, gaugeLevel: Double?) = viewModelScope.launch {
        val s = state.value as? PhotoState.Review ?: return@launch
        val today = LocalDate.now().toEpochDay()
        val fix = DashboardCalibration.fix(reading, s.capacityL, gaugeLevel)
        val done = mutableListOf<String>()
        reading.odometerKm?.let { km -> repo.setOdometer(km); done += "${Format.km(km)} km" }
        fix.per100?.let { settings.setDashboardPer100(it, today); done += "${Format.one(it)} L/100 km" }
        fix.level?.let { settings.setFuelAnchor(it, today); done += "depósito al ${(it * 100).toInt()} % (${Format.one(fix.liters)} L)" }
        message.value = if (done.isEmpty()) "No había nada que ajustar." else "Ajustado: ${done.joinToString(" · ")}."
        state.value = PhotoState.Idle
    }

    private suspend fun recognize(uri: Uri): List<String> = suspendCancellableCoroutine { cont ->
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val image = InputImage.fromFilePath(context, uri)
        recognizer.process(image)
            .addOnSuccessListener { text ->
                // De arriba abajo y de izquierda a derecha, para que las cabeceras vayan antes que sus valores.
                val lines = text.textBlocks.flatMap { it.lines }
                    .sortedWith(compareBy({ it.boundingBox?.top ?: 0 }, { it.boundingBox?.left ?: 0 }))
                    .map { it.text }
                recognizer.close()
                cont.resume(lines)
            }
            .addOnFailureListener { recognizer.close(); cont.resumeWithException(it) }
    }
}

/** Botones para ajustar con una foto (cámara o galería) y la hoja para revisar lo leído. */
@Composable
fun DashboardPhotoActions(vm: DashboardPhotoViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    var cameraTarget by remember { mutableStateOf<Uri?>(null) }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(vm::read) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        cameraTarget?.let { if (ok) vm.read(it) }
        cameraTarget = null
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("¿No cuadra con el coche? Ajústalo con una foto del cuadro.", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { vm.cameraUri().also { cameraTarget = it; camera.launch(it) } }) {
                Icon(Icons.Outlined.PhotoCamera, null, tint = Hud.Amber)
                Text(" Hacer foto", color = Hud.Text)
            }
            OutlinedButton(onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                Icon(Icons.Outlined.PhotoLibrary, null, tint = Hud.Amber)
                Text(" Subir foto", color = Hud.Text)
            }
            if (state == PhotoState.Reading) CircularProgressIndicator(Modifier.padding(start = 4.dp), color = Hud.Amber, strokeWidth = 2.dp)
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Hud.Cyan) }
    }

    (state as? PhotoState.Review)?.let { r -> ReviewSheet(r, onDismiss = vm::dismiss, onApply = vm::apply) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReviewSheet(r: PhotoState.Review, onDismiss: () -> Unit, onApply: (DashboardReading, Double?) -> Unit) {
    fun Double.fmt(d: Int) = String.format(Locale.forLanguageTag("es-ES"), "%.${d}f", this)
    fun String.dec() = replace(',', '.').toDoubleOrNull()

    var km by rememberSaveable { mutableStateOf(r.reading.odometerKm?.toString() ?: "") }
    var per100 by rememberSaveable { mutableStateOf(r.reading.per100?.fmt(1) ?: "") }
    var range by rememberSaveable { mutableStateOf(r.reading.rangeKm?.toString() ?: "") }
    var useGauge by rememberSaveable { mutableStateOf(false) }
    var gauge by remember { mutableFloatStateOf(0.5f) }

    val edited = DashboardReading(
        odometerKm = km.toIntOrNull(),
        per100 = per100.dec()?.takeIf { it in 2.0..25.0 },
        per100InKg = r.reading.per100InKg && per100 == r.reading.per100?.fmt(1),
        rangeKm = range.toIntOrNull(),
    )
    val fix = DashboardCalibration.fix(edited, r.capacityL, if (useGauge) gauge.toDouble() else null)
    val kmLow = edited.odometerKm != null && r.currentKm != null && edited.odometerKm < r.currentKm

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Hud.BackgroundTop) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp, 0.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Ajustar con el cuadro", style = MaterialTheme.typography.headlineSmall, color = Hud.Text)
            Text("Revisa lo leído y corrige lo que haga falta. Lo vacío no se cambia.", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)

            OutlinedTextField(
                km, { km = it.filter(Char::isDigit).take(7) }, label = { Text("Km totales") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = kmLow,
                supportingText = { if (kmLow) Text("Son menos km que los que tiene la app (${Format.km(r.currentKm)}).", color = Hud.Amber) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    per100, { per100 = it.filter { c -> c.isDigit() || c == ',' || c == '.' }.take(5) }, label = { Text("Consumo L/100 km") },
                    singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                OutlinedTextField(
                    range, { range = it.filter(Char::isDigit).take(4) }, label = { Text("Autonomía km") },
                    singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
            if (edited.per100InKg) Text("El consumo de la foto está en kg/100 km (gas): no se usa para los litros.", style = MaterialTheme.typography.bodySmall, color = Hud.Amber)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(useGauge, { useGauge = it }, colors = CheckboxDefaults.colors(checkedColor = Hud.Amber))
                Text("Usar la aguja del depósito", color = Hud.Text)
            }
            if (useGauge) {
                Text("Aguja: ${(gauge * 100).toInt()} %", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
                Slider(gauge, { gauge = it }, colors = SliderDefaults.colors(thumbColor = Hud.Amber, activeTrackColor = Hud.Amber))
            }

            Text(
                when {
                    fix.liters != null -> "El depósito quedará en ${Format.one(fix.liters)} L (${((fix.level ?: 0.0) * 100).toInt()} %) desde hoy."
                    else -> "Para ajustar el depósito hace falta la autonomía y el consumo, o la aguja."
                },
                color = Hud.Cyan, style = MaterialTheme.typography.bodySmall,
            )
            Button(
                onClick = { onApply(edited, if (useGauge) gauge.toDouble() else null) },
                colors = ButtonDefaults.buttonColors(containerColor = Hud.Amber, contentColor = Hud.Background),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Ajustar") }
        }
    }
}
