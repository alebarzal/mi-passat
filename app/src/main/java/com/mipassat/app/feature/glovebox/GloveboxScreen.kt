package com.mipassat.app.feature.glovebox

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.core.ui.DateField
import com.mipassat.app.core.ui.GlassCard
import com.mipassat.app.core.ui.HudLabel
import com.mipassat.app.core.util.Format
import com.mipassat.app.data.local.DocumentEntity
import com.mipassat.app.data.repository.GarageRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject

/** Tipos de documento que se llevan en la guantera. */
enum class DocKind(val label: String) {
    PERMISO("Permiso de circulación"),
    FICHA("Ficha técnica (ITV)"),
    SEGURO("Seguro"),
    ITV("Informe de la ITV"),
    CARNET("Carnet de conducir"),
    PARTE("Parte amistoso"),
    OTRO("Otro"),
}

@HiltViewModel
class GloveboxViewModel @Inject constructor(
    private val repo: GarageRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    val docs = repo.documents.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val dir get() = File(context.filesDir, "guantera").apply { mkdirs() }

    /** Archivo nuevo para la cámara (y su URI de FileProvider). */
    fun newPhoto(): Pair<String, Uri> {
        val name = "${UUID.randomUUID()}.jpg"
        return name to FileProvider.getUriForFile(context, "${context.packageName}.files", File(dir, name))
    }

    /** Copia el archivo elegido a la guantera de la app (así no depende de que siga en su sitio). */
    fun importFile(uri: Uri, onDone: (String, String) -> Unit) = viewModelScope.launch {
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        val ext = when { mime == "application/pdf" -> "pdf"; mime.startsWith("image/png") -> "png"; else -> "jpg" }
        val name = "${UUID.randomUUID()}.$ext"
        withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)!!.use { input -> File(dir, name).outputStream().use { input.copyTo(it) } }
        }
        onDone(name, mime)
    }

    fun save(d: DocumentEntity) = viewModelScope.launch { repo.saveDocument(d) }
    fun delete(d: DocumentEntity) = viewModelScope.launch {
        repo.deleteDocument(d.id)
        d.fileName?.let { File(dir, it).delete() }
    }

    fun open(d: DocumentEntity) {
        val f = d.fileName?.let { File(dir, it) }?.takeIf { it.exists() } ?: return
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
        context.startActivity(
            Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, d.mime ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), d.title)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun hasFile(d: DocumentEntity) = d.fileName?.let { File(dir, it).exists() } == true
}

/** Guantera digital: fotos o PDF de los papeles del coche, con su caducidad. */
@Composable
fun GloveboxScreen(onBack: () -> Unit, vm: GloveboxViewModel = hiltViewModel()) {
    val docs by vm.docs.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<DocumentEntity?>(null) }
    var confirm by remember { mutableStateOf<DocumentEntity?>(null) }

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Volver", tint = Hud.Text) }
                Text("Guantera", style = MaterialTheme.typography.headlineSmall, color = Hud.Text, modifier = Modifier.weight(1f))
                IconButton(onClick = { editing = DocumentEntity("", "", DocKind.PERMISO.name, DocKind.PERMISO.label, null, null, updatedAt = 0) }) {
                    Icon(Icons.Outlined.Add, "Añadir documento", tint = Hud.Cyan)
                }
            }
            Text(
                "Los papeles del coche siempre a mano: haz una foto o elige un PDF. Se guardan en el móvil y en la copia de seguridad.",
                color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
            )
        }
        if (docs.isEmpty()) item {
            GlassCard(Modifier.fillMaxWidth()) {
                Text("Aún no hay documentos.", color = Hud.Text)
                Text("Empieza por el permiso de circulación, la ficha técnica y el seguro.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
                Button(
                    onClick = { editing = DocumentEntity("", "", DocKind.PERMISO.name, DocKind.PERMISO.label, null, null, updatedAt = 0) },
                    colors = ButtonDefaults.buttonColors(containerColor = Hud.Cyan, contentColor = Hud.Background),
                ) { Text("Añadir documento") }
            }
        }
        items(docs, key = { it.id }) { d ->
            val days = d.expiresOn?.let { it - LocalDate.now().toEpochDay() }
            val color = when { days == null -> Hud.Cyan; days < 0 -> Hud.Red; days <= 30 -> Hud.Amber; else -> Hud.Green }
            GlassCard(Modifier.fillMaxWidth(), accent = color, onClick = { if (vm.hasFile(d)) vm.open(d) else editing = d }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        HudLabel(DocKind.entries.firstOrNull { it.name == d.kind }?.label ?: d.kind)
                        Text(d.title, style = MaterialTheme.typography.titleSmall, color = Hud.Text)
                        Text(
                            listOfNotNull(
                                days?.let { when { it < 0 -> "caducó el ${Format.date(d.expiresOn)}"; it <= 60 -> "caduca en $it días"; else -> "válido hasta ${Format.date(d.expiresOn)}" } },
                                if (vm.hasFile(d)) (if (d.mime == "application/pdf") "PDF" else "foto") else "sin archivo en este móvil",
                                d.notes,
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = if (days != null && days <= 30) color else Hud.TextMuted,
                        )
                    }
                    TextButton(onClick = { editing = d }) { Text("Editar", color = Hud.Cyan) }
                    IconButton(onClick = { confirm = d }) { Icon(Icons.Outlined.DeleteOutline, "Borrar", tint = Hud.TextMuted) }
                }
            }
        }
    }

    editing?.let { d -> DocEditor(d, vm, onDismiss = { editing = null }, onSave = { vm.save(it); editing = null }) }
    confirm?.let { d ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            containerColor = Hud.BackgroundTop,
            title = { Text("¿Borrar «${d.title}»?") },
            text = { Text("Se borra también el archivo guardado en la app.") },
            confirmButton = { TextButton(onClick = { vm.delete(d); confirm = null }) { Text("Borrar", color = Hud.Red) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancelar", color = Hud.TextMuted) } },
        )
    }
}

@Composable
private fun DocEditor(initial: DocumentEntity, vm: GloveboxViewModel, onDismiss: () -> Unit, onSave: (DocumentEntity) -> Unit) {
    var kind by remember { mutableStateOf(DocKind.entries.firstOrNull { it.name == initial.kind } ?: DocKind.OTRO) }
    var title by remember { mutableStateOf(initial.title) }
    var notes by remember { mutableStateOf(initial.notes ?: "") }
    var expires by remember { mutableStateOf(initial.expiresOn?.let { LocalDate.ofEpochDay(it) }) }
    var file by remember { mutableStateOf(initial.fileName to initial.mime) }
    var pendingPhoto by remember { mutableStateOf<String?>(null) }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        pendingPhoto?.let { name -> if (ok) file = name to "image/jpeg" else File(vm.dir, name).delete() }
        pendingPhoto = null
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.importFile(it) { name, mime -> file = name to mime } }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Hud.BackgroundTop,
        title = { Text(if (initial.id.isBlank()) "Nuevo documento" else "Editar documento") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(DocKind.entries) { k ->
                        FilterChip(
                            selected = kind == k,
                            onClick = { if (title.isBlank() || title == kind.label) title = k.label; kind = k },
                            label = { Text(k.label) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Hud.Cyan.copy(alpha = 0.16f), selectedLabelColor = Hud.Cyan),
                        )
                    }
                }
                OutlinedTextField(title, { title = it }, label = { Text("Nombre") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                val exp = expires
                if (exp == null) {
                    TextButton(onClick = { expires = LocalDate.now().plusYears(1) }) { Text("Añadir fecha de caducidad", color = Hud.Cyan) }
                } else {
                    DateField(label = "Caduca", value = exp, onChange = { expires = it })
                    TextButton(onClick = { expires = null }) { Text("Sin caducidad", color = Hud.TextMuted) }
                }
                OutlinedTextField(notes, { notes = it }, label = { Text("Notas (póliza, teléfono…)") }, modifier = Modifier.fillMaxWidth())
                Text(
                    if (file.first != null) "Archivo: ${if (file.second == "application/pdf") "PDF" else "foto"} ✓" else "Sin archivo",
                    color = if (file.first != null) Hud.Green else Hud.TextMuted, style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { val (name, uri) = vm.newPhoto(); pendingPhoto = name; camera.launch(uri) }) { Text("Foto", color = Hud.Cyan) }
                    OutlinedButton(onClick = { picker.launch(arrayOf("application/pdf", "image/*")) }) { Text("PDF o imagen", color = Hud.Cyan) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(initial.copy(kind = kind.name, title = title.trim().ifBlank { kind.label }, fileName = file.first, mime = file.second,
                        expiresOn = expires?.toEpochDay(), notes = notes.trim().ifBlank { null }))
                },
            ) { Text("Guardar", color = Hud.Cyan) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar", color = Hud.TextMuted) } },
    )
}
