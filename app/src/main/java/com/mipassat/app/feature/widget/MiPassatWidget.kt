package com.mipassat.app.feature.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.mipassat.app.MainActivity
import com.mipassat.app.R
import com.mipassat.app.core.util.Format
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.data.settings.FuelType
import com.mipassat.app.domain.FuelModel
import com.mipassat.app.domain.MaintenanceCalculator
import com.mipassat.app.domain.Status
import com.mipassat.app.feature.maintenance.remainingText
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

/** Lo que enseña el widget (calculado igual que el dashboard). */
data class WidgetData(
    val plate: String,
    val level: Float?,
    val liters: Int?,
    val rangeKm: Int?,
    val km: Int?,
    val nextLabel: String?,
    val nextDetail: String?,
    val nextStatus: Status,
    /** "Aparcado hace 2 h · planta -2" o "Viaje en curso", o null. */
    val whereabouts: String? = null,
    val onTrip: Boolean = false,
)

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun garageRepository(): GarageRepository
}

/**
 * Widget de la pantalla de inicio con el estilo HUD de la app:
 * - Pequeño (2×2): nivel estimado del depósito con barra, litros, autonomía y kilómetros.
 * - Ancho (4×2): además, el próximo mantenimiento con su color de estado.
 * Se actualiza al cambiar cualquier dato en la app ([refresh]) y cada pocas horas (el depósito
 * estimado baja con los días). Al tocarlo abre la app.
 */
class MiPassatWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Responsive(setOf(SMALL, WIDE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = load(context)
        provideContent { Content(data) }
    }

    private suspend fun load(context: Context): WidgetData? {
        val repo = EntryPointAccessors.fromApplication(context, WidgetEntryPoint::class.java).garageRepository()
        val d = withTimeoutOrNull(5_000) { repo.data.first() } ?: return null
        val today = LocalDate.now()
        val fuel = FuelModel.estimate(
            refuels = d.refuels, capacityL = d.settings.tankCapacityL,
            anchorLevel = d.settings.fuelAnchorLevel, anchorDay = d.settings.fuelAnchorDate,
            today = today.toEpochDay(), defaultLitersPer100 = d.settings.defaultLitersPer100, dashboardPer100 = d.settings.dashboardPer100,
            drives = d.drives,
        )
        val next = MaintenanceCalculator.compute(d.maintenance, d.intervals, d.currentKm, today)
            .filter { it.progress != null }.maxByOrNull { it.progress!! }
        return WidgetData(
            plate = d.settings.plate,
            level = fuel.levelNow?.toFloat(),
            liters = fuel.litersNow?.toInt(),
            rangeKm = fuel.rangeKm,
            km = d.currentKm,
            nextLabel = next?.type?.label,
            nextDetail = next?.let(::remainingText),
            nextStatus = next?.status ?: Status.UNKNOWN,
            whereabouts = when {
                com.mipassat.app.feature.trip.TripTracker.state.value != null -> "Viaje en curso"
                else -> withTimeoutOrNull(2_000) { repo.parking.first() }?.let { p ->
                    "Aparcado ${com.mipassat.app.feature.trip.ago(p.parkedAt)}" + (p.note?.let { " · $it" } ?: "")
                }
            },
            onTrip = com.mipassat.app.feature.trip.TripTracker.state.value != null,
        )
    }

    companion object {
        private val SMALL = DpSize(110.dp, 110.dp)
        private val WIDE = DpSize(250.dp, 110.dp)

        /** Redibuja todos los widgets puestos (tras cambiar datos o cada pocas horas). */
        suspend fun refresh(context: Context) = runCatching { MiPassatWidget().updateAll(context) }
    }
}

class MiPassatWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MiPassatWidget()
}

// --- Aspecto (colores del HUD) -------------------------------------------------------------------

private val Cyan = Color(0xFF39D0FF)
private val Amber = Color(0xFFFFB547)
private val AmberDeep = Color(0xFFFF8A1F)
private val Red = Color(0xFFFF5A5F)
private val Green = Color(0xFF3DDC97)
private val TextC = Color(0xFFE7F1F8)
private val Muted = Color(0xFF8BA0B2)

private fun statusColor(s: Status) = when (s) {
    Status.OK -> Green
    Status.SOON -> Amber
    Status.OVERDUE -> Red
    Status.UNKNOWN -> Cyan
}

private fun label(text: String, color: Color = Muted) =
    text.uppercase() to TextStyle(color = ColorProvider(color), fontSize = 10.sp, fontWeight = FontWeight.Medium)

@Composable
private fun Content(data: WidgetData?) {
    val wide = LocalSize.current.width >= 250.dp
    Box(
        GlanceModifier.fillMaxSize()
            .background(ImageProvider(R.drawable.widget_background))
            .cornerRadius(20.dp)
            .clickable(actionStartActivity<MainActivity>())
            .padding(14.dp),
    ) {
        if (data == null) {
            Text("Abre Mi Passat para cargar los datos", style = TextStyle(color = ColorProvider(Muted), fontSize = 12.sp))
            return@Box
        }
        if (wide) {
            Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                FuelBlock(data, GlanceModifier.defaultWeight().fillMaxHeight())
                Spacer(GlanceModifier.width(14.dp))
                Box(GlanceModifier.width(1.dp).fillMaxHeight().background(Cyan.copy(alpha = 0.25f))) {}
                Spacer(GlanceModifier.width(14.dp))
                MaintenanceBlock(data, GlanceModifier.defaultWeight().fillMaxHeight())
            }
        } else {
            FuelBlock(data, GlanceModifier.fillMaxSize())
        }
    }
}

@Composable
private fun FuelBlock(data: WidgetData, modifier: GlanceModifier) {
    val lvl = data.level
    val fuelColor = when {
        lvl == null -> Amber
        lvl < 0.12f -> Red
        lvl < 0.25f -> AmberDeep
        else -> Amber
    }
    Column(modifier, verticalAlignment = Alignment.CenterVertically) {
        val (t, s) = label("Passat · ${data.plate}", Cyan)
        Text(t, style = s, maxLines = 1)
        Spacer(GlanceModifier.height(4.dp))
        Text(
            lvl?.let { "${(it * 100).toInt()} %" } ?: "—",
            style = TextStyle(color = ColorProvider(TextC), fontSize = 28.sp, fontWeight = FontWeight.Bold),
        )
        Spacer(GlanceModifier.height(4.dp))
        LinearProgressIndicator(
            progress = lvl ?: 0f,
            modifier = GlanceModifier.fillMaxWidth().height(6.dp),
            color = ColorProvider(fuelColor),
            backgroundColor = ColorProvider(Color(0x26FFFFFF)),
        )
        Spacer(GlanceModifier.height(6.dp))
        Text(
            listOfNotNull(data.liters?.let { "$it L" }, data.rangeKm?.let { "$it km" }).joinToString(" · ").ifBlank { "Depósito sin datos" },
            style = TextStyle(color = ColorProvider(fuelColor), fontSize = 12.sp, fontWeight = FontWeight.Medium), maxLines = 1,
        )
        Text("${Format.km(data.km)} km", style = TextStyle(color = ColorProvider(Muted), fontSize = 11.sp), maxLines = 1)
        // En el pequeño, también dónde está el coche (en el ancho va en la otra columna).
        if (LocalSize.current.width < 250.dp) data.whereabouts?.let {
            Text(it, style = TextStyle(color = ColorProvider(if (data.onTrip) Green else Muted), fontSize = 10.sp), maxLines = 1)
        }
    }
}

@Composable
private fun MaintenanceBlock(data: WidgetData, modifier: GlanceModifier) {
    val c = statusColor(data.nextStatus)
    Column(modifier, verticalAlignment = Alignment.CenterVertically) {
        val (t, s) = label("Próximo mantenimiento")
        Text(t, style = s, maxLines = 1)
        Spacer(GlanceModifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(GlanceModifier.width(8.dp).height(8.dp).background(c).cornerRadius(4.dp)) {}
            Spacer(GlanceModifier.width(6.dp))
            Text(
                data.nextLabel ?: "Sin registros",
                style = TextStyle(color = ColorProvider(TextC), fontSize = 15.sp, fontWeight = FontWeight.Bold), maxLines = 2,
            )
        }
        Spacer(GlanceModifier.height(4.dp))
        Text(
            data.nextDetail ?: "Añade el último cambio de aceite en el Taller",
            style = TextStyle(color = ColorProvider(c), fontSize = 12.sp), maxLines = 2,
        )
        data.whereabouts?.let {
            Spacer(GlanceModifier.height(6.dp))
            Text(it, style = TextStyle(color = ColorProvider(if (data.onTrip) Green else Muted), fontSize = 11.sp), maxLines = 1)
        }
    }
}
