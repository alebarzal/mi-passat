package com.mipassat.app.feature.fuel

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.domain.MonthSpend
import com.mipassat.app.domain.SpendCategory
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/*
 * Gráficas propias (Canvas), con la misma piel que el resto del HUD:
 * - Paleta categórica validada (daltonismo y contraste sobre el fondo de las tarjetas), en orden
 *   fijo por categoría: el color sigue a la categoría, nunca a su posición.
 * - Marcas finas: líneas de 2 dp, barras con 2 dp de separación entre tramos y extremo redondeado.
 * - Rejilla discreta, un solo eje Y por gráfica y textos en tinta neutra (nunca del color de la serie).
 * - Tocar o arrastrar muestra el valor exacto (cruceta + etiqueta).
 */

/** Colores de cada categoría de gasto (paleta categórica validada en modo oscuro). */
val SpendCategory.color: Color
    get() = when (this) {
        SpendCategory.FUEL -> Color(0xFF3987E5)
        SpendCategory.MAINTENANCE -> Color(0xFFD95926)
        SpendCategory.PARKING -> Color(0xFF199E70)
        SpendCategory.TOLLS -> Color(0xFFC98500)
    }

private val Grid = Color(0x1FFFFFFF)
private val Axis = Color(0x33FFFFFF)
private val Muted = Color(0xFF8BA0B2)
private val TooltipBg = Color(0xF0141A21)
private val es = Locale("es", "ES")
private val monthFmt = DateTimeFormatter.ofPattern("MMM", es)
private val dayFmt = DateTimeFormatter.ofPattern("d MMM", es)

/** Escala "bonita": máximo y paso redondos para 3-4 líneas de rejilla. */
private fun niceScale(min: Double, max: Double, ticks: Int = 4): Triple<Double, Double, Double> {
    val span = (max - min).takeIf { it > 1e-9 } ?: (if (max == 0.0) 1.0 else kotlin.math.abs(max) * 0.2)
    val raw = span / ticks
    val mag = 10.0.pow(floor(log10(raw)))
    val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * mag >= raw } * mag
    return Triple(floor(min / step) * step, ceil(max / step) * step, step)
}

private fun DrawScope.label(tm: TextMeasurer, text: String, at: Offset, color: Color = Muted, size: Int = 10, alignRight: Boolean = false, center: Boolean = false) {
    val l = tm.measure(text, TextStyle(color = color, fontSize = size.sp, fontFeatureSettings = "tnum"))
    val x = when { alignRight -> at.x - l.size.width; center -> at.x - l.size.width / 2f; else -> at.x }
    drawText(l, topLeft = Offset(x, at.y - l.size.height / 2f))
}

/** Etiqueta flotante con fondo, dentro de los límites del lienzo. */
private fun DrawScope.tooltip(tm: TextMeasurer, lines: List<Pair<String, Color?>>, anchor: Offset) {
    val pad = 8.dp.toPx(); val sw = 8.dp.toPx()
    val measured = lines.mapIndexed { i, (t, _) ->
        tm.measure(t, TextStyle(color = Hud.Text, fontSize = if (i == 0) 11.sp else 12.sp, fontWeight = if (i == 0) FontWeight.Normal else FontWeight.SemiBold, fontFeatureSettings = "tnum"))
    }
    val w = measured.maxOf { it.size.width } + pad * 2 + if (lines.any { it.second != null }) sw + 6.dp.toPx() else 0f
    val h = measured.sumOf { it.size.height } + pad * 2
    val x = (anchor.x + 10.dp.toPx()).let { if (it + w > size.width) anchor.x - 10.dp.toPx() - w else it }.coerceIn(0f, size.width - w)
    val y = (anchor.y - h / 2).coerceIn(0f, size.height - h)
    drawRoundRect(TooltipBg, Offset(x, y), Size(w, h), CornerRadius(8.dp.toPx()))
    drawRoundRect(Hud.Cyan.copy(alpha = 0.25f), Offset(x, y), Size(w, h), CornerRadius(8.dp.toPx()), style = Stroke(1f))
    var cy = y + pad
    measured.forEachIndexed { i, m ->
        var tx = x + pad
        lines[i].second?.let { c ->
            drawRoundRect(c, Offset(tx, cy + m.size.height / 2f - sw / 2), Size(sw, sw), CornerRadius(2.dp.toPx()))
            tx += sw + 6.dp.toPx()
        }
        drawText(m, topLeft = Offset(tx, cy)); cy += m.size.height
    }
}

/** Leyenda: muestra de color + nombre, en tinta neutra. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ChartLegend(items: List<Pair<String, Color>>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { (name, c) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(c, RoundedCornerShape(2.dp)))
                Spacer(Modifier.width(6.dp))
                Text(name, style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted)
            }
        }
    }
}

/** Gasto mensual apilado por categoría (12 meses). Tocar un mes muestra el desglose. */
@Composable
fun MonthlySpendChart(months: List<MonthSpend>, modifier: Modifier = Modifier) {
    val tm = rememberTextMeasurer()
    var selected by remember(months) { mutableStateOf<Int?>(null) }
    val left = 44.dp; val bottom = 22.dp
    Canvas(
        modifier.fillMaxWidth().height(210.dp)
            .pointerInput(months) {
                fun pick(x: Float): Int {
                    val plotW = size.width - left.toPx()
                    return ((x - left.toPx()) / (plotW / months.size)).toInt().coerceIn(0, months.lastIndex)
                }
                detectTapGestures { selected = pick(it.x).takeIf { i -> i != selected } }
            },
    ) {
        val l = left.toPx(); val b = bottom.toPx(); val plotW = size.width - l; val plotH = size.height - b - 6.dp.toPx()
        val top = 6.dp.toPx()
        val (_, maxV, step) = niceScale(0.0, months.maxOfOrNull { it.total }?.coerceAtLeast(1.0) ?: 1.0)
        fun y(v: Double) = top + plotH - (v / maxV * plotH).toFloat()
        var g = 0.0
        while (g <= maxV + 1e-6) {
            drawLine(if (g == 0.0) Axis else Grid, Offset(l, y(g)), Offset(size.width, y(g)), 1f)
            label(tm, "${g.toInt()} €", Offset(l - 6.dp.toPx(), y(g)), alignRight = true)
            g += step
        }
        val slot = plotW / months.size
        val barW = slot * 0.62f
        val gap = 2.dp.toPx()
        val radius = 4.dp.toPx()
        months.forEachIndexed { i, m ->
            val x = l + slot * i + (slot - barW) / 2
            val dim = selected != null && selected != i
            var acc = 0.0
            val parts = SpendCategory.entries.filter { m[it] > 0 }
            parts.forEachIndexed { k, c ->
                val y0 = y(acc); acc += m[c]; val y1 = y(acc)
                val h = (y0 - y1 - if (k < parts.lastIndex) gap else 0f).coerceAtLeast(1f)
                val color = c.color.copy(alpha = if (dim) 0.35f else 1f)
                if (k == parts.lastIndex) {
                    // Extremo redondeado solo arriba; abajo queda anclado a la base.
                    val path = Path().apply {
                        addRoundRect(RoundRect(x, y0 - h, x + barW, y0, CornerRadius(radius), CornerRadius(radius), CornerRadius.Zero, CornerRadius.Zero))
                    }
                    drawPath(path, color)
                } else drawRect(color, Offset(x, y0 - h), Size(barW, h))
            }
            if (i % 2 == (months.size - 1) % 2) {
                label(tm, m.month.format(monthFmt).trimEnd('.'), Offset(x + barW / 2, size.height - b / 2), center = true)
            }
        }
        selected?.let { i ->
            val m = months[i]
            val x = l + slot * i + slot / 2
            val lines = listOf(m.month.format(DateTimeFormatter.ofPattern("MMMM yyyy", es)).replaceFirstChar { it.uppercase() } to null) +
                SpendCategory.entries.filter { m[it] > 0 }.map { "${it.label}: ${"%.2f".format(es, m[it])} €" to it.color } +
                listOf("Total: ${"%.2f".format(es, m.total)} €" to null)
            tooltip(tm, lines, Offset(x, y(m.total).coerceAtLeast(top + 40f)))
        }
    }
}

/**
 * Serie temporal de una sola medida (consumo, precio): línea de 2 dp con puntos, cruceta al
 * tocar o arrastrar. [format] da el texto del valor.
 */
@Composable
fun TimeLineChart(
    points: List<Pair<Long, Double>>,
    color: Color,
    format: (Double) -> String,
    axisFormat: (Double) -> String,
    modifier: Modifier = Modifier,
    reference: Double? = null,
    referenceLabel: String? = null,
) {
    val tm = rememberTextMeasurer()
    var selected by remember(points) { mutableStateOf<Int?>(null) }
    val left = 48.dp; val bottom = 22.dp
    Canvas(
        modifier.fillMaxWidth().height(170.dp)
            .pointerInput(points) {
                fun nearest(x: Float): Int? {
                    if (points.isEmpty()) return null
                    val d0 = points.first().first; val d1 = points.last().first.coerceAtLeast(d0 + 1)
                    val plotW = size.width - left.toPx()
                    return points.indices.minByOrNull { kotlin.math.abs(left.toPx() + (points[it].first - d0).toFloat() / (d1 - d0) * plotW - x) }
                }
                detectTapGestures { selected = nearest(it.x).takeIf { i -> i != selected } }
            }
            .pointerInput(points) {
                detectDragGestures(onDragEnd = { }) { change, _ ->
                    if (points.isEmpty()) return@detectDragGestures
                    val d0 = points.first().first; val d1 = points.last().first.coerceAtLeast(d0 + 1)
                    val plotW = size.width - left.toPx()
                    selected = points.indices.minByOrNull { kotlin.math.abs(left.toPx() + (points[it].first - d0).toFloat() / (d1 - d0) * plotW - change.position.x) }
                }
            },
    ) {
        if (points.isEmpty()) return@Canvas
        val l = left.toPx(); val b = bottom.toPx(); val top = 8.dp.toPx()
        val plotW = size.width - l; val plotH = size.height - b - top
        val values = points.map { it.second } + listOfNotNull(reference)
        val (minV, maxV, step) = niceScale(values.min() * 0.97, values.max() * 1.03, 3)
        val d0 = points.first().first; val d1 = points.last().first.coerceAtLeast(d0 + 1)
        fun x(d: Long) = l + (d - d0).toFloat() / (d1 - d0) * plotW
        fun y(v: Double) = top + plotH - ((v - minV) / (maxV - minV) * plotH).toFloat()
        var g = minV
        while (g <= maxV + step / 2) {
            drawLine(Grid, Offset(l, y(g)), Offset(size.width, y(g)), 1f)
            label(tm, axisFormat(g), Offset(l - 6.dp.toPx(), y(g)), alignRight = true)
            g += step
        }
        reference?.let { r ->
            drawLine(Muted.copy(alpha = 0.7f), Offset(l, y(r)), Offset(size.width, y(r)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
            referenceLabel?.let { label(tm, it, Offset(size.width, y(r) - 9.dp.toPx()), alignRight = true) }
        }
        val path = Path()
        points.forEachIndexed { i, (d, v) -> if (i == 0) path.moveTo(x(d), y(v)) else path.lineTo(x(d), y(v)) }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (points.size <= 24) points.forEach { (d, v) ->
            drawCircle(Hud.BackgroundTop, 5.dp.toPx(), Offset(x(d), y(v)))
            drawCircle(color, 4.dp.toPx(), Offset(x(d), y(v)))
        }
        label(tm, LocalDate.ofEpochDay(d0).format(dayFmt), Offset(l, size.height - b / 2))
        label(tm, LocalDate.ofEpochDay(points.last().first).format(dayFmt), Offset(size.width, size.height - b / 2), alignRight = true)
        selected?.let { i ->
            val (d, v) = points[i]
            drawLine(Hud.Text.copy(alpha = 0.35f), Offset(x(d), top), Offset(x(d), top + plotH), 1.dp.toPx())
            drawCircle(Hud.Text, 5.dp.toPx(), Offset(x(d), y(v)))
            drawCircle(color, 3.5.dp.toPx(), Offset(x(d), y(v)))
            tooltip(tm, listOf(LocalDate.ofEpochDay(d).format(DateTimeFormatter.ofPattern("d MMM yyyy", es)) to null, format(v) to null), Offset(x(d), y(v)))
        }
    }
}

/** Curva estimada del depósito día a día, con la capacidad y la reserva. */
@Composable
fun TankCurveChart(curve: List<Pair<Long, Double>>, capacityL: Double, modifier: Modifier = Modifier) {
    val tm = rememberTextMeasurer()
    var selected by remember(curve) { mutableStateOf<Int?>(null) }
    val left = 40.dp; val bottom = 22.dp
    Canvas(
        modifier.fillMaxWidth().height(170.dp)
            .pointerInput(curve) {
                fun idx(x: Float) = (((x - left.toPx()) / (size.width - left.toPx())) * (curve.size - 1)).toInt().coerceIn(0, (curve.size - 1).coerceAtLeast(0))
                detectTapGestures { selected = idx(it.x).takeIf { i -> i != selected } }
            }
            .pointerInput(curve) {
                detectDragGestures { change, _ ->
                    if (curve.isEmpty()) return@detectDragGestures
                    selected = (((change.position.x - left.toPx()) / (size.width - left.toPx())) * (curve.size - 1)).toInt().coerceIn(0, curve.size - 1)
                }
            },
    ) {
        if (curve.size < 2) return@Canvas
        val l = left.toPx(); val b = bottom.toPx(); val top = 8.dp.toPx()
        val plotW = size.width - l; val plotH = size.height - b - top
        fun x(i: Int) = l + i.toFloat() / (curve.size - 1) * plotW
        fun y(v: Double) = top + plotH - (v / capacityL * plotH).toFloat()
        listOf(0.0, capacityL / 2, capacityL).forEach { v ->
            drawLine(if (v == 0.0) Axis else Grid, Offset(l, y(v)), Offset(size.width, y(v)), 1f)
            label(tm, "${v.toInt()} L", Offset(l - 6.dp.toPx(), y(v)), alignRight = true)
        }
        val reserve = capacityL * 0.12
        drawLine(Hud.Red.copy(alpha = 0.55f), Offset(l, y(reserve)), Offset(size.width, y(reserve)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
        label(tm, "Reserva", Offset(size.width, y(reserve) - 8.dp.toPx()), alignRight = true)

        val line = Path(); val area = Path()
        curve.forEachIndexed { i, (_, v) ->
            if (i == 0) { line.moveTo(x(i), y(v)); area.moveTo(x(i), y(0.0)); area.lineTo(x(i), y(v)) } else { line.lineTo(x(i), y(v)); area.lineTo(x(i), y(v)) }
        }
        area.lineTo(x(curve.lastIndex), y(0.0)); area.close()
        drawPath(area, Brush.verticalGradient(listOf(Hud.Amber.copy(alpha = 0.32f), Hud.Amber.copy(alpha = 0.03f)), startY = top, endY = top + plotH))
        drawPath(line, Hud.Amber, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
        label(tm, LocalDate.ofEpochDay(curve.first().first).format(dayFmt), Offset(l, size.height - b / 2))
        label(tm, "Hoy", Offset(size.width, size.height - b / 2), alignRight = true)
        selected?.let { i ->
            val (d, v) = curve[i]
            drawLine(Hud.Text.copy(alpha = 0.35f), Offset(x(i), top), Offset(x(i), top + plotH), 1.dp.toPx())
            drawCircle(Hud.Text, 5.dp.toPx(), Offset(x(i), y(v)))
            drawCircle(Hud.Amber, 3.5.dp.toPx(), Offset(x(i), y(v)))
            tooltip(
                tm,
                listOf(LocalDate.ofEpochDay(d).format(DateTimeFormatter.ofPattern("d MMM yyyy", es)) to null,
                    "${"%.0f".format(es, v)} L · ${(v / capacityL * 100).toInt()} %" to null),
                Offset(x(i), y(v)),
            )
        }
    }
}
