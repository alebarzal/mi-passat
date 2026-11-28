package com.mipassat.app.feature.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.core.ui.GlassCard
import com.mipassat.app.core.ui.HudLabel
import com.mipassat.app.data.backup.Backup
import com.mipassat.app.data.backup.BackupManager
import com.mipassat.app.data.settings.SettingsRepository
import com.mipassat.app.work.BackupWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val backup: BackupManager,
    private val settings: SettingsRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val message = MutableStateFlow<Pair<String, Boolean>?>(null)   // texto, es error
    /** Copia leída de un archivo, a la espera de confirmar la restauración. */
    val pending = MutableStateFlow<Backup?>(null)
    val folder = settings.settings.map { it.backupFolder to it.lastBackupAt }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null to null)

    fun export(uri: Uri) = viewModelScope.launch {
        message.value = runCatching { backup.exportTo(uri) }
            .fold({ "Copia guardada." to false }, { "No se pudo guardar: ${it.message}" to true })
    }

    fun open(uri: Uri) = viewModelScope.launch {
        runCatching { backup.read(uri) }
            .onSuccess { pending.value = it }
            .onFailure { message.value = "Ese archivo no es una copia de Mi Passat." to true }
    }

    fun restore() = viewModelScope.launch {
        val b = pending.value ?: return@launch
        pending.value = null
        message.value = runCatching { backup.restore(b) }
            .fold({ "Copia restaurada." to false }, { "No se pudo restaurar: ${it.message}" to true })
    }

    fun setFolder(uri: Uri?) = viewModelScope.launch {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        } else {
            // Suelta el permiso de la carpeta anterior.
            folder.value.first?.let { old -> runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(old), flags) } }
        }
        settings.setBackupFolder(uri?.toString())
        if (uri != null) {
            BackupWorker.runNow(context)
            message.value = "Copia automática activada: una al día en esa carpeta." to false
        } else {
            message.value = "Copia automática desactivada." to false
        }
    }

    fun backupNow() {
        BackupWorker.runNow(context)
        message.value = "Haciendo la copia…" to false
    }
}

/** Exportar e importar el garaje en JSON, y copia automática diaria en una carpeta. */
@Composable
fun BackupCard(vm: BackupViewModel = hiltViewModel()) {
    val message by vm.message.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val folderState by vm.folder.collectAsStateWithLifecycle()
    val (folder, last) = folderState

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(vm::export) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::open) }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::setFolder) }

    GlassCard(accent = Hud.Green) {
        HudLabel("Copia de seguridad", color = Hud.Green)
        Text(
            "Guarda todo (mantenimientos, repostajes, gastos, km, intervalos, ajustes y fotos de tickets) en un archivo JSON. " +
                "Con él puedes recuperarlo en otro móvil o tras reinstalar.",
            color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { exportLauncher.launch(BackupManager.fileName()) },
                colors = ButtonDefaults.buttonColors(containerColor = Hud.Green, contentColor = Hud.Background),
            ) { Text("Exportar") }
            OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) {
                Text("Restaurar", color = Hud.Cyan)
            }
        }

        HudLabel("Copia automática")
        if (folder == null) {
            Text(
                "Elige una carpeta y la app guardará ahí una copia cada día (se quedan las 7 últimas).",
                color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = { folderLauncher.launch(null) }) { Text("Elegir carpeta", color = Hud.Cyan) }
        } else {
            val name = Uri.parse(folder).lastPathSegment?.substringAfterLast(':')?.ifBlank { null } ?: "carpeta elegida"
            Text("Activada en «$name».", color = Hud.Text, style = MaterialTheme.typography.bodyMedium)
            Text(
                last?.let { "Última copia: ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))}" }
                    ?: "Aún no se ha hecho ninguna.",
                color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = vm::backupNow) { Text("Copiar ahora", color = Hud.Cyan) }
                TextButton(onClick = { vm.setFolder(null) }) { Text("Desactivar", color = Hud.TextMuted) }
            }
        }
        message?.let { (text, error) -> Text(text, color = if (error) Hud.Red else Hud.Green, style = MaterialTheme.typography.bodySmall) }
    }

    pending?.let { s ->
        val df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        AlertDialog(
            onDismissRequest = { vm.pending.value = null },
            containerColor = Hud.BackgroundTop,
            title = { Text("¿Restaurar esta copia?") },
            text = {
                Text(
                    "Copia del ${df.format(Date(s.exportedAt))} (versión ${s.app}): " +
                        "${s.maintenance.count { !it.deleted }} mantenimientos, ${s.refuels.count { !it.deleted }} repostajes, " +
                        "${s.expenses.count { !it.deleted }} gastos y ${s.tickets.size} fotos.\n\n" +
                        "Lo que hay ahora en el móvil se sustituye por esto.",
                )
            },
            confirmButton = { TextButton(onClick = vm::restore) { Text("Restaurar", color = Hud.Amber) } },
            dismissButton = { TextButton(onClick = { vm.pending.value = null }) { Text("Cancelar", color = Hud.TextMuted) } },
        )
    }
}
