package com.mipassat.app.feature.bank

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.core.ui.GlassCard
import com.mipassat.app.core.ui.HudLabel
import com.mipassat.app.core.util.Format
import com.mipassat.app.data.bank.BankKind
import com.mipassat.app.data.bank.BankMove
import com.mipassat.app.data.bank.BankNotificationListener
import com.mipassat.app.data.bank.BankParser
import com.mipassat.app.data.location.Locator
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.data.settings.SettingsRepository
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.charset.Charset
import javax.inject.Inject

/** Un movimiento del extracto con si ya estaba guardado. */
data class StatementRow(val move: BankMove, val duplicate: Boolean)

@HiltViewModel
class BankViewModel @Inject constructor(
    private val repo: GarageRepository,
    private val settings: SettingsRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val alertsOn = settings.settings.map { it.bankAlerts }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)
    val access = MutableStateFlow(BankNotificationListener.isEnabled(context))
    val rows = MutableStateFlow<List<StatementRow>?>(null)
    val message = MutableStateFlow<Pair<String, Boolean>?>(null)
    val reading = MutableStateFlow(false)

    fun refreshAccess() { access.value = BankNotificationListener.isEnabled(context) }
    fun setAlerts(on: Boolean) = viewModelScope.launch { settings.setBankAlerts(on) }

    fun open(uri: Uri) = viewModelScope.launch {
        reading.value = true
        runCatching { readText(uri) }
            .map { BankParser.parseStatement(it) }
            .onSuccess { moves ->
                if (moves.isEmpty()) {
                    message.value = "No he encontrado repostajes, parkings ni peajes en ese extracto." to true
                    return@onSuccess
                }
                // Cargos liquidados de repostajes avisados con una preautorización (p. ej. 100 € → 12,76 €):
                // se corrige el repostaje guardado en vez de duplicarlo.
                val settled = repo.settleFromStatement(moves)
                val rest = moves.filter { it !in settled }
                if (settled.isNotEmpty()) {
                    message.value = (if (settled.size == 1) "Corregido 1 repostaje con el importe real del banco."
                    else "Corregidos ${settled.size} repostajes con el importe real del banco.") to false
                }
                if (rest.isNotEmpty()) rows.value = rest.map { StatementRow(it, repo.alreadyRecorded(it)) }
            }
            .onFailure { message.value = "No se pudo leer el extracto: ${it.message}" to true }
        reading.value = false
    }

    fun import(selected: List<BankMove>) = viewModelScope.launch {
        rows.value = null
        val saved = selected.count { repo.recordBankMove(it, "BANK_IMPORT") != null }
        val fuel = selected.count { it.kind == BankKind.FUEL }
        message.value = buildString {
            append("Importados $saved movimientos.")
            if (fuel > 0) append(" Los repostajes quedan con los litros pendientes: tócalos en Combustible para ponerlos.")
        } to false
    }

    /** Texto del extracto: PDF (con PdfBox, en el móvil) o CSV/TXT (UTF-8 o Latin-1, lo que cuadre). */
    private suspend fun readText(uri: Uri): String = withContext(Dispatchers.IO) {
        val type = context.contentResolver.getType(uri) ?: ""
        val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        if (type == "application/pdf" || bytes.take(5).toByteArray().decodeToString() == "%PDF-") {
            PDFBoxResourceLoader.init(context)
            PDDocument.load(bytes).use { PDFTextStripper().apply { sortByPosition = true }.getText(it) }
        } else {
            val utf = bytes.decodeToString()
            if ('�' in utf) String(bytes, Charset.forName("ISO-8859-1")) else utf
        }
    }
}

/** Ajustes: avisos del banco (permiso de acceso a notificaciones) e importar extracto. */
@Composable
fun BankCard(vm: BankViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val access by vm.access.collectAsStateWithLifecycle()
    val on by vm.alertsOn.collectAsStateWithLifecycle()
    // Al volver de Ajustes de Android, comprueba si se ha dado el acceso.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.refreshAccess() } }

    GlassCard(accent = Hud.Amber) {
        HudLabel("Pagos del banco", color = Hud.Amber)
        Text(
            "Cuando pagues en una gasolinera, un parking o un peaje, la app lo detecta en la notificación de tu banco o de Google Wallet " +
                "y lo apunta. En los repostajes te pregunta los litros en la propia notificación. Todo se lee en el móvil: no se envía nada.",
            color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
        )
        if (!access) {
            Text("Falta el acceso a las notificaciones.", color = Hud.Amber, style = MaterialTheme.typography.bodyMedium)
            Button(
                onClick = { openListenerSettings(context) },
                colors = ButtonDefaults.buttonColors(containerColor = Hud.Amber, contentColor = Hud.Background),
            ) { Text("Dar acceso") }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Detectar pagos del coche", color = Hud.Text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(on, onCheckedChange = vm::setAlerts, colors = SwitchDefaults.colors(checkedTrackColor = Hud.Amber))
            }
            if (on && !(Locator.hasPermission(context) && Locator.hasBackground(context))) {
                Text(
                    "Para saber si de verdad estás en una gasolinera, la app mira el GPS al llegar el pago. " +
                        "Da a la ubicación «Permitir todo el tiempo»; sin ella se fía solo del texto del banco.",
                    color = Hud.Amber, style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }) { Text("Abrir permisos de la app", color = Hud.Amber) }
            }
        }
        StatementImportButton(vm)
    }
}

private fun openListenerSettings(context: Context) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, BankNotificationListener.component(context).flattenToString())
    } else Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Botón "Importar extracto" y la revisión de lo encontrado antes de guardarlo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatementImportButton(vm: BankViewModel = hiltViewModel()) {
    val rows by vm.rows.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val reading by vm.reading.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::open) }

    OutlinedButton(
        onClick = { picker.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "application/pdf", "application/octet-stream")) },
        enabled = !reading,
    ) {
        Icon(Icons.Outlined.AccountBalance, null, tint = Hud.Cyan)
        Text(if (reading) "  Leyendo…" else "  Importar extracto del banco", color = Hud.Cyan)
    }
    Text("CSV, TXT o PDF con texto. Se buscan repostajes, parkings y peajes.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
    message?.let { (t, err) -> Text(t, color = if (err) Hud.Red else Hud.Green, style = MaterialTheme.typography.bodySmall) }

    rows?.let { list ->
        val checked = remember(list) { mutableStateOf(list.map { !it.duplicate }) }
        ModalBottomSheet(
            onDismissRequest = { vm.rows.value = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Hud.BackgroundTop,
        ) {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Movimientos del coche", style = MaterialTheme.typography.titleLarge, color = Hud.Text)
                Text("Marca los que quieras guardar. Los que ya estaban vienen desmarcados.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
                list.forEachIndexed { i, row ->
                    val m = row.move
                    Row(
                        Modifier.fillMaxWidth().clickable { checked.value = checked.value.toMutableList().also { it[i] = !it[i] } },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked.value[i], onCheckedChange = { v -> checked.value = checked.value.toMutableList().also { it[i] = v } },
                            colors = CheckboxDefaults.colors(checkedColor = Hud.Cyan))
                        Column(Modifier.weight(1f)) {
                            Text("${m.kind.label} · ${m.merchant}", color = Hud.Text, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                listOfNotNull(m.date?.let { Format.date(it) }, if (row.duplicate) "ya guardado" else null).joinToString(" · "),
                                color = if (row.duplicate) Hud.Amber else Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(Format.eur(m.amount), color = Hud.Text, style = MaterialTheme.typography.titleSmall)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp, bottom = 24.dp)) {
                    val n = checked.value.count { it }
                    Button(
                        onClick = { vm.import(list.filterIndexed { i, _ -> checked.value[i] }.map { it.move }) },
                        enabled = n > 0,
                        colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background),
                    ) { Text("Guardar $n") }
                    TextButton(onClick = { vm.rows.value = null }) { Text("Cancelar", color = Hud.TextMuted) }
                }
            }
        }
    }
}
