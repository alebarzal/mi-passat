package com.mipassat.app.feature.maintenance

import android.Manifest
import android.graphics.BitmapFactory
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.core.ui.GlassCard
import com.mipassat.app.core.ui.HudLabel
import com.mipassat.app.core.ui.HudProgress
import com.mipassat.app.core.ui.StatusDot
import com.mipassat.app.core.util.Format
import com.mipassat.app.data.local.MaintenanceEntity
import com.mipassat.app.domain.CarZone
import com.mipassat.app.domain.MaintenanceStatus
import com.mipassat.app.domain.MaintenanceType
import com.mipassat.app.domain.Status
import com.mipassat.app.feature.importer.ImportInvoiceButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

val CarZone.label: String
    get() = when (this) {
        CarZone.ENGINE -> "Motor"
        CarZone.TIRES -> "Neumáticos"
        CarZone.BRAKES -> "Frenos"
        CarZone.FUEL -> "Combustible"
        CarZone.DOCUMENTS -> "Papeles"
        CarZone.GENERAL -> "General"
    }

/**
 * Taller: estado de cada mantenimiento con barra de progreso, historial por tipo,
 * alta y edición de registros e intervalos. [initialZone] llega al tocar una zona del coche 3D y
 * [initialType] al elegir una pieza del vano motor (abre su ficha).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MaintenanceScreen(initialZone: CarZone? = null, initialType: MaintenanceType? = null, vm: MaintenanceViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var zone by rememberSaveable(initialZone) { mutableStateOf(initialZone) }
    var openType by rememberSaveable(initialType) { mutableStateOf(initialType) }
    var editing by remember { mutableStateOf<MaintenanceEntity?>(null) }
    var editorType by remember { mutableStateOf<MaintenanceType?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var intervalFor by remember { mutableStateOf<MaintenanceStatus?>(null) }

    // Los avisos de mantenimiento son notificaciones: en Android 13+ hay que pedir permiso.
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    val data = ui
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding(),
            contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text("Taller", style = MaterialTheme.typography.displaySmall, color = Hud.Text)
                Text(
                    "Passat B8 · ${Format.km(data?.currentKm)} km",
                    style = MaterialTheme.typography.bodyMedium, color = Hud.TextMuted,
                )
                Spacer(Modifier.height(8.dp))
                ImportInvoiceButton()
            }
            if (data != null) {
                item { Summary(data.statuses) }
                item {
                    val zones = listOf(CarZone.ENGINE, CarZone.TIRES, CarZone.BRAKES, CarZone.DOCUMENTS, CarZone.GENERAL)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { ZoneChip("Todo", zone == null) { zone = null } }
                        items(zones) { z -> ZoneChip(z.label, zone == z) { zone = z } }
                    }
                }
                items(data.statuses.filter { zone == null || it.type.zone == zone }, key = { it.type.name }) { st ->
                    StatusCard(st, Modifier.animateItem()) { openType = st.type }
                }
            }
        }
        FloatingActionButton(
            onClick = { editing = null; editorType = null; showEditor = true },
            containerColor = Hud.Cyan, contentColor = Hud.Background,
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
        ) { Icon(Icons.Outlined.Add, contentDescription = "Añadir registro") }
    }

    // Detalle de un tipo: estado, intervalo e historial.
    val detailType = openType
    if (detailType != null && data != null) {
        val st = data.statuses.first { it.type == detailType }
        ModalBottomSheet(
            onDismissRequest = { openType = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Hud.BackgroundTop,
        ) {
            TypeDetail(
                st = st,
                history = data.records.filter { it.type == detailType.name },
                onAdd = { editing = null; editorType = detailType; showEditor = true },
                onEdit = { editing = it; editorType = detailType; showEditor = true },
                onDelete = vm::delete,
                onEditInterval = { intervalFor = st },
            )
        }
    }

    if (showEditor) {
        MaintenanceEditor(
            initial = editing,
            initialType = editorType,
            currentKm = data?.currentKm,
            onPickTicket = vm::importTicket,
            onDismiss = { showEditor = false },
            onSave = { vm.save(it); showEditor = false },
        )
    }

    intervalFor?.let { st ->
        IntervalDialog(st, onDismiss = { intervalFor = null }) { km, months ->
            vm.saveInterval(st.type.name, km, months); intervalFor = null
        }
    }
}

@Composable
private fun ZoneChip(text: String, selected: Boolean, onClick: () -> Unit) = FilterChip(
    selected = selected, onClick = onClick, label = { Text(text) },
    colors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = Hud.Cyan.copy(alpha = 0.16f), selectedLabelColor = Hud.Cyan, labelColor = Hud.TextMuted,
    ),
)

@Composable
private fun Summary(all: List<MaintenanceStatus>) {
    val overdue = all.count { it.status == Status.OVERDUE }
    val soon = all.count { it.status == Status.SOON }
    val ok = all.count { it.status == Status.OK }
    val unknown = all.count { it.status == Status.UNKNOWN }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SummaryTile("Vencidos", overdue, Status.OVERDUE, Modifier.weight(1f))
        SummaryTile("Pronto", soon, Status.SOON, Modifier.weight(1f))
        SummaryTile("Al día", ok, Status.OK, Modifier.weight(1f))
        SummaryTile("Sin datos", unknown, Status.UNKNOWN, Modifier.weight(1f))
    }
}

@Composable
private fun SummaryTile(label: String, n: Int, status: Status, modifier: Modifier) {
    GlassCard(modifier, accent = Hud.status(status)) {
        Text("$n", style = MaterialTheme.typography.headlineSmall, color = if (n > 0) Hud.status(status) else Hud.TextMuted)
        HudLabel(label)
    }
}

/** Texto de lo que falta: km y/o fecha, lo que llegue antes. */
fun remainingText(st: MaintenanceStatus): String {
    if (st.last == null) return "Sin registros: añade el último que recuerdes"
    val today = LocalDate.now()
    val parts = mutableListOf<String>()
    st.kmLeft?.let { parts += if (it >= 0) "faltan ${Format.km(it)} km" else "pasado ${Format.km(-it)} km" }
    st.dueDate?.let {
        val days = it.toEpochDay() - today.toEpochDay()
        parts += when {
            days < 0 -> "venció el ${Format.date(it)}"
            days <= 60 -> "vence en $days días"
            else -> "hasta ${Format.date(it)}"
        }
    }
    return parts.joinToString(" · ").replaceFirstChar { it.uppercase() }.ifBlank { "Hecho el ${Format.date(st.last.date)}" }
}

@Composable
private fun StatusCard(st: MaintenanceStatus, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val progress by animateFloatAsState((st.progress ?: 0.0).toFloat(), tween(900), label = "progreso")
    GlassCard(modifier.fillMaxWidth(), accent = Hud.status(st.status), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(st.status)
            Spacer(Modifier.width(10.dp))
            Text(st.type.label, style = MaterialTheme.typography.titleMedium, color = Hud.Text, modifier = Modifier.weight(1f))
            st.progress?.let {
                Text("${(it * 100).toInt().coerceAtMost(999)} %", style = MaterialTheme.typography.labelMedium, color = Hud.status(st.status))
            }
        }
        Spacer(Modifier.height(6.dp))
        if (st.progress != null) HudProgress(progress, st.status)
        Text(remainingText(st), style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
    }
}

@Composable
private fun TypeDetail(
    st: MaintenanceStatus,
    history: List<MaintenanceEntity>,
    onAdd: () -> Unit,
    onEdit: (MaintenanceEntity) -> Unit,
    onDelete: (MaintenanceEntity) -> Unit,
    onEditInterval: () -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxWidth().animateContentSize(),
        contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(st.status)
                Spacer(Modifier.width(10.dp))
                Text(st.type.label, style = MaterialTheme.typography.headlineSmall, color = Hud.Text)
            }
            Text(remainingText(st), style = MaterialTheme.typography.bodyMedium, color = Hud.status(st.status))
        }
        item {
            GlassCard(Modifier.fillMaxWidth()) {
                HudLabel("Intervalo")
                val parts = listOfNotNull(
                    st.intervalKm?.let { "cada ${Format.km(it)} km" },
                    st.intervalMonths?.let { if (it % 12 == 0) "cada ${it / 12} ${if (it == 12) "año" else "años"}" else "cada $it meses" },
                )
                Text(
                    if (st.type.byDueDate) "Por fecha de vencimiento (${parts.joinToString(" o ")})" else parts.joinToString(" o ").ifBlank { "Sin intervalo" },
                    color = Hud.Text, style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = onEditInterval) { Text("Cambiar intervalo", color = Hud.Cyan) }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HudLabel("Historial (${history.size})", Modifier.weight(1f))
                TextButton(onClick = onAdd) {
                    Icon(Icons.Outlined.Add, null, tint = Hud.Cyan); Spacer(Modifier.width(4.dp)); Text("Añadir", color = Hud.Cyan)
                }
            }
        }
        if (history.isEmpty()) item {
            Text("Todavía no hay registros de este tipo.", color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall)
        }
        items(history, key = { it.id }) { r -> HistoryItem(r, { onEdit(r) }, { onDelete(r) }) }
    }
}

@Composable
private fun HistoryItem(r: MaintenanceEntity, onEdit: () -> Unit, onDelete: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    GlassCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(Format.date(r.date), style = MaterialTheme.typography.titleSmall, color = Hud.Text)
                Text(
                    listOfNotNull(r.odometerKm?.let { "${Format.km(it)} km" }, r.cost?.let(Format::eur), r.workshop).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted,
                )
            }
            IconButton(onClick = onEdit) { Icon(Icons.Outlined.Edit, "Editar", tint = Hud.TextMuted) }
            IconButton(onClick = { if (confirm) onDelete() else confirm = true }) {
                Icon(Icons.Outlined.DeleteOutline, "Borrar", tint = if (confirm) Hud.Red else Hud.TextMuted)
            }
        }
        if (confirm) Text("Toca otra vez la papelera para borrarlo.", color = Hud.Red, style = MaterialTheme.typography.bodySmall)
        r.dueDate?.let { Text("Vence el ${Format.date(it)}", color = Hud.Text, style = MaterialTheme.typography.bodySmall) }
        tireDetailsOf(r)?.let { t ->
            val txt = listOfNotNull(t.brand, t.size).joinToString(" · ")
            if (txt.isNotBlank()) Text(txt, color = Hud.Text, style = MaterialTheme.typography.bodySmall)
        }
        r.notes?.takeIf { it.isNotBlank() }?.let { Text(it, color = Hud.TextMuted, style = MaterialTheme.typography.bodySmall) }
        r.ticketPhoto?.let { TicketImage(it, Modifier.padding(top = 6.dp).size(96.dp)) }
    }
}

/** Miniatura de la foto del ticket guardada en la carpeta privada de la app. */
@Composable
fun TicketImage(path: String, modifier: Modifier = Modifier) {
    val filesDir = androidx.compose.ui.platform.LocalContext.current.filesDir
    val bmp by produceState<ImageBitmap?>(null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                // La ruta puede venir de otro móvil (sincronización o copia): se busca por el nombre.
                @Suppress("NAME_SHADOWING")
                val path = path.takeIf { java.io.File(it).exists() } ?: java.io.File(java.io.File(filesDir, "tickets"), java.io.File(path).name).path
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                val sample = generateSequence(1) { it * 2 }.first { maxOf(bounds.outWidth, bounds.outHeight) / it <= 512 }
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull()
        }
    }
    bmp?.let { Image(it, "Foto del ticket", modifier.clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop) }
}
