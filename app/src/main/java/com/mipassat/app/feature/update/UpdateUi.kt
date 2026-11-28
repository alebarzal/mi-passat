package com.mipassat.app.feature.update

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import com.mipassat.app.core.ui.GlassCard
import com.mipassat.app.core.ui.HudLabel
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mipassat.app.BuildConfig
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.data.update.AppRelease
import com.mipassat.app.data.update.ChangelogEntry
import com.mipassat.app.data.update.UpdateRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class UpdateState(
    val available: AppRelease? = null,
    /** null = no se está descargando; 0..1 = progreso. */
    val progress: Float? = null,
    val error: String? = null,
    /** Changelog que se muestra la primera vez tras actualizar. */
    val changelog: List<ChangelogEntry>? = null,
    /** Comprobación manual desde Ajustes en curso. */
    val checking: Boolean = false,
    /** Resultado de la última comprobación manual ("Tienes la última versión", error...). */
    val checkMessage: String? = null,
)

@HiltViewModel
class UpdateViewModel @Inject constructor(private val repo: UpdateRepository) : ViewModel() {
    private val _state = MutableStateFlow(UpdateState())
    val state = _state.asStateFlow()

    init {
        if (repo.consumeJustUpdated()) _state.update { it.copy(changelog = repo.changelog()) }
        viewModelScope.launch {
            repo.checkForUpdate()?.takeUnless { repo.isDismissed(it.version) }?.let { r -> _state.update { it.copy(available = r) } }
        }
    }

    /** Botón "Buscar actualizaciones" de Ajustes: si hay versión nueva abre el aviso aunque se pospusiera. */
    fun checkNow() {
        if (_state.value.checking) return
        viewModelScope.launch {
            _state.update { it.copy(checking = true, checkMessage = null) }
            runCatching { repo.fetchUpdate() }
                .onSuccess { r ->
                    _state.update {
                        it.copy(
                            checking = false, available = r, error = null,
                            checkMessage = if (r == null) "Tienes la última versión (${BuildConfig.VERSION_NAME})." else null,
                        )
                    }
                }
                .onFailure { _state.update { it.copy(checking = false, checkMessage = "No se pudo comprobar. Revisa la conexión.") } }
        }
    }

    fun showChangelog() = _state.update { it.copy(changelog = repo.changelog()) }

    fun later() { _state.value.available?.let { repo.dismiss(it.version) }; _state.update { it.copy(available = null) } }
    fun closeChangelog() = _state.update { it.copy(changelog = null) }

    fun install() {
        val r = _state.value.available ?: return
        viewModelScope.launch {
            _state.update { it.copy(progress = 0f, error = null) }
            runCatching { repo.download(r) { p -> _state.update { it.copy(progress = p) } } }
                .onSuccess { repo.install(it); _state.update { s -> s.copy(progress = null) } }
                .onFailure { e -> _state.update { it.copy(progress = null, error = e.message ?: "No se pudo descargar") } }
        }
    }
}

/** Aviso de versión nueva (al entrar) y changelog la primera vez tras actualizar. */
@Composable
fun UpdateDialogs(vm: UpdateViewModel = activityUpdateViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()

    s.changelog?.let { log ->
        AlertDialog(
            onDismissRequest = vm::closeChangelog,
            containerColor = Hud.BackgroundTop,
            title = { Text("Novedades de la ${BuildConfig.VERSION_NAME}") },
            text = { Changelog(log) },
            confirmButton = { TextButton(onClick = vm::closeChangelog) { Text("Entendido", color = Hud.Cyan) } },
        )
    }

    val r = s.available
    if (r != null && s.changelog == null) {
        AlertDialog(
            onDismissRequest = { if (s.progress == null) vm.later() },
            containerColor = Hud.BackgroundTop,
            title = { Text("Nueva versión ${r.version}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Tienes la ${BuildConfig.VERSION_NAME}.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
                    if (r.notes.isNotBlank()) {
                        Text(
                            r.notes.replace("**", "").replace("## ", ""),
                            color = Hud.Text, style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                        )
                    }
                    s.progress?.let {
                        LinearProgressIndicator(progress = { it }, color = Hud.Cyan, modifier = Modifier.fillMaxWidth())
                        Text("Descargando… ${(it * 100).toInt()} %", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    s.error?.let { Text(it, color = Hud.Red, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = vm::install, enabled = s.progress == null) {
                    Text(if (s.error != null) "Reintentar" else "Descargar e instalar", color = Hud.Cyan)
                }
            },
            dismissButton = { if (s.progress == null) TextButton(onClick = vm::later) { Text("Más tarde", color = Hud.TextMuted) } },
        )
    }
}

/** El ViewModel de actualizaciones es uno solo para toda la actividad: así Ajustes y el aviso comparten estado. */
@Composable
private fun activityUpdateViewModel(): UpdateViewModel {
    var ctx = LocalContext.current
    while (ctx !is ComponentActivity && ctx is ContextWrapper) ctx = ctx.baseContext
    return hiltViewModel(ctx as ComponentActivity)
}

/** Tarjeta de Ajustes: versión instalada, buscar actualizaciones y ver novedades. */
@Composable
fun UpdateSettingsCard(vm: UpdateViewModel = activityUpdateViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    GlassCard {
        HudLabel("Actualizaciones")
        Text("Versión instalada: ${BuildConfig.VERSION_NAME}", color = Hud.Text, style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = vm::checkNow, enabled = !s.checking && s.progress == null,
                colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background),
            ) {
                if (s.checking) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = Hud.Background, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (s.checking) "Buscando…" else "Buscar actualizaciones")
            }
            TextButton(onClick = vm::showChangelog) { Text("Novedades", color = Hud.Cyan) }
        }
        s.available?.let { Text("Hay una versión nueva: ${it.version}", color = Hud.Green, style = MaterialTheme.typography.bodySmall) }
        s.checkMessage?.let { Text(it, color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall) }
        Text("La app también lo comprueba sola al abrirse y cada 12 horas.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun Changelog(log: List<ChangelogEntry>) {
    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        log.forEachIndexed { i, e ->
            Text(
                "${e.version} · ${e.date}",
                style = if (i == 0) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelMedium,
                color = if (i == 0) Hud.Cyan else Hud.TextMuted,
            )
            // La versión actual con todo el detalle; las anteriores, resumidas.
            (if (i == 0) e.changes else e.changes.take(2)).forEach {
                Text("• $it", style = MaterialTheme.typography.bodySmall, color = if (i == 0) Hud.Text else Hud.TextMuted)
            }
        }
    }
}
