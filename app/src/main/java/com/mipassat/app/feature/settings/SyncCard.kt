package com.mipassat.app.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.core.ui.GlassCard
import com.mipassat.app.core.ui.HudLabel
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.data.settings.CarSettings
import com.mipassat.app.data.settings.SettingsRepository
import com.mipassat.app.data.sync.SyncManager
import com.mipassat.app.work.SyncWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class SyncViewModel @Inject constructor(
    private val sync: SyncManager,
    private val settings: SettingsRepository,
    private val repo: GarageRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val state: StateFlow<CarSettings?> = settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow<Pair<String, Boolean>?>(null)

    private fun work(ok: String, block: suspend () -> Unit) = viewModelScope.launch {
        busy.value = true
        message.value = runCatching { block() }.fold({ ok to false }, { (it.message ?: "Error") to true })
        busy.value = false
    }

    fun configure(url: String, key: String) = work("Conectado. Tus datos ya se sincronizan.") {
        val u = url.trim().trimEnd('/')
        require(u.startsWith("https://")) { "La URL debe empezar por https:// (Supabase > Project Settings > API)." }
        sync.test(u, key.trim(), settings.ensureGarageId())
        settings.setSupabase(u, key)
        settings.clearSyncMarks()
        sync.sync()
    }

    fun disconnect() = viewModelScope.launch {
        settings.setSupabase("", "")
        message.value = "Sincronización desactivada. Los datos siguen en el móvil." to false
    }

    fun syncNow() = work("Sincronizado.") { sync.sync() }

    /** Unirse al garaje de otra persona: se llevan los datos de este móvil y se baja todo lo suyo. */
    fun join(code: String) = work("Te has unido al garaje. Ya veis los mismos datos.") {
        val c = code.trim().lowercase()
        require(SyncManager.CODE.matches(c)) { "El código no tiene el formato correcto." }
        require(sync.garageExists(c)) { "No existe ningún garaje con ese código en tu Supabase." }
        repo.moveDataTo(c)
        settings.setGarageId(c)
        settings.clearSyncMarks()
        sync.sync()
        SyncWorker.soon(context, 1)
    }
}

/** Sincronización con Supabase y garaje compartido (código para la pareja). */
@Composable
fun SyncCard(vm: SyncViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val settings = s ?: return
    val context = LocalContext.current
    val configured = settings.supabaseUrl.isNotBlank() && settings.supabaseKey.isNotBlank()
    var joining by remember { mutableStateOf(false) }

    GlassCard(accent = Hud.Cyan) {
        HudLabel("Sincronización y garaje compartido", color = Hud.Cyan)
        if (!configured) {
            Text(
                "Guarda los datos en tu propio Supabase (gratis) y compártelos con otra persona que use el coche. " +
                    "Crea un proyecto en supabase.com, ejecuta supabase/schema.sql del repositorio en el SQL Editor y pega aquí " +
                    "la URL y la clave anon (Project Settings > API).",
                color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
            )
            var url by remember { mutableStateOf("") }
            var key by remember { mutableStateOf("") }
            OutlinedTextField(url, { url = it.trim() }, label = { Text("URL del proyecto") }, singleLine = true,
                placeholder = { Text("https://xxxx.supabase.co") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(key, { key = it.trim() }, label = { Text("Clave anon (public)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(
                onClick = { vm.configure(url, key) }, enabled = !busy && url.isNotBlank() && key.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background),
            ) { Text(if (busy) "Probando…" else "Conectar") }
        } else {
            Text(
                settings.lastSyncAt?.let { "Última sincronización: ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))}" }
                    ?: "Aún sin sincronizar.",
                color = Hud.Text, style = MaterialTheme.typography.bodyMedium,
            )
            settings.lastSyncError?.let { Text("Último error: $it", color = Hud.Amber, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = vm::syncNow, enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background),
                ) { Text(if (busy) "Sincronizando…" else "Sincronizar ahora") }
                TextButton(onClick = vm::disconnect) { Text("Desconectar", color = Hud.TextMuted) }
            }

            HudLabel("Código del garaje")
            Text(settings.garageId, color = Hud.Text, style = MaterialTheme.typography.bodySmall)
            Text(
                "Pásaselo a quien comparta el coche: en su móvil, «Unirme a un garaje». Quien lo tenga puede ver y editar los datos, no lo publiques.",
                color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    context.startActivity(Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,
                            "Código del garaje de Mi Passat: ${settings.garageId}\n(En Mi Passat > Ajustes > Unirme a un garaje)"),
                        "Compartir código",
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Compartir", color = Hud.Cyan) }
                OutlinedButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Código del garaje", settings.garageId))
                }) { Text("Copiar", color = Hud.Cyan) }
                TextButton(onClick = { joining = true }) { Text("Unirme a un garaje", color = Hud.Cyan) }
            }
        }
        message?.let { (t, err) -> Text(t, color = if (err) Hud.Red else Hud.Green, style = MaterialTheme.typography.bodySmall) }
    }

    if (joining) {
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { joining = false },
            containerColor = Hud.BackgroundTop,
            title = { Text("Unirme a un garaje") },
            text = {
                androidx.compose.foundation.layout.Column {
                    Text("Pega el código que te han pasado. Lo que tengas en este móvil se añade a ese garaje.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(code, { code = it.trim() }, label = { Text("Código") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.join(code); joining = false }, enabled = SyncManager.CODE.matches(code)) { Text("Unirme", color = Hud.Cyan) }
            },
            dismissButton = { TextButton(onClick = { joining = false }) { Text("Cancelar", color = Hud.TextMuted) } },
        )
    }
}
