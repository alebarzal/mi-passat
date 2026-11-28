package com.mipassat.app.feature.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
fun UpdateDialogs(vm: UpdateViewModel = hiltViewModel()) {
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
