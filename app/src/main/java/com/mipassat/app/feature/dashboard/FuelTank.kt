package com.mipassat.app.feature.dashboard

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mipassat.app.core.theme.Hud
import kotlin.math.atan2
import kotlin.math.sin
import kotlin.math.tan
import kotlin.random.Random

private data class Bubble(var x: Float, var y: Float, val r: Float, val speed: Float)

/**
 * Depósito de cristal translúcido con el combustible dentro (dibujado en pseudo-3D con Canvas).
 *
 * - Superficie con oleaje suave y burbujas ocasionales.
 * - La superficie se inclina con el móvil (sensor de gravedad).
 * - Al cambiar el nivel (repostaje) se anima el llenado desde el nivel anterior.
 * - Ámbar dorado → ámbar intenso por debajo del 25 % → rojo latiendo por debajo del 12 %.
 *
 * @param level nivel 0..1, o null si aún no hay datos.
 */
@Composable
fun FuelTank(
    level: Float?,
    liters: Double?,
    rangeKm: Int?,
    capacityL: Double,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val animated by animateFloatAsState(level ?: 0f, tween(1800, easing = FastOutSlowInEasing), label = "nivel")
    val tilt = rememberTilt()
    val waves = rememberInfiniteTransition(label = "olas")
    val phase by waves.animateFloat(0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(2600), RepeatMode.Restart), label = "fase")
    val pulse by waves.animateFloat(0f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulso")

    val bubbles = remember { mutableStateListOf<Bubble>() }
    var frame by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else (now - last) / 1e9f
                last = now
                if (Random.nextFloat() < dt * 1.6f && bubbles.size < 8) {
                    bubbles += Bubble(Random.nextFloat(), 1f, 1.5f + Random.nextFloat() * 2.5f, 0.12f + Random.nextFloat() * 0.18f)
                }
                bubbles.forEach { it.y -= it.speed * dt; it.x += sin(it.y * 20f) * 0.002f }
                bubbles.removeAll { it.y < 0f }
                frame += dt
            }
        }
    }

    val tm = rememberTextMeasurer()
    val low = (level ?: 1f) < 0.12f
    val mid = (level ?: 1f) < 0.25f

    Canvas(modifier.clickable(onClick = onClick)) {
        @Suppress("UNUSED_EXPRESSION") frame // redibuja cada frame para las burbujas
        val tankW = size.width * 0.38f
        val tankH = size.height - 8.dp.toPx()
        val left = 6.dp.toPx()
        val top = 4.dp.toPx()
        val ell = tankW * 0.16f       // altura de las elipses de tapa y fondo (perspectiva)
        val body = RoundRect(Rect(left, top + ell / 2, left + tankW, top + tankH - ell / 2), CornerRadius(tankW * 0.18f))
        val bodyPath = Path().apply { addRoundRect(body) }

        // Color del líquido según nivel.
        val liquid = when {
            low -> lerp(Hud.Red, Color(0xFFFF8A80), pulse * 0.6f)
            mid -> Hud.AmberDeep
            else -> Hud.Amber
        }

        // Cuerpo de cristal (fondo).
        drawPath(bodyPath, Brush.horizontalGradient(listOf(Color(0x22FFFFFF), Color(0x08FFFFFF), Color(0x18FFFFFF)), startX = left, endX = left + tankW))

        // Líquido con oleaje e inclinación.
        val innerTop = body.top + ell * 0.4f
        val innerBottom = body.bottom - 2.dp.toPx()
        val surfaceY = innerBottom - (innerBottom - innerTop) * animated.coerceIn(0f, 1f)
        if (level != null && animated > 0.005f) {
            val slope = tan(tilt.floatValue.coerceIn(-0.5f, 0.5f))
            val cx = left + tankW / 2
            val amp = 2.2.dp.toPx() * (0.6f + 0.4f * sin(phase * 0.5f))
            val surface = Path()
            val steps = 28
            for (i in 0..steps) {
                val x = left + tankW * i / steps
                val y = surfaceY + slope * (x - cx) + sin(phase + i * 0.55f) * amp
                if (i == 0) surface.moveTo(x, y) else surface.lineTo(x, y)
            }
            val fill = Path().apply {
                addPath(surface)
                lineTo(left + tankW, body.bottom); lineTo(left, body.bottom); close()
            }
            clipPath(bodyPath) {
                drawPath(fill, Brush.verticalGradient(listOf(liquid.copy(alpha = 0.95f), liquid.copy(alpha = 0.55f)), startY = surfaceY - 10f, endY = body.bottom))
                // Brillo de la superficie.
                drawPath(surface, Color.White.copy(alpha = 0.55f), style = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round))
                drawPath(surface, liquid.copy(alpha = 0.35f), style = Stroke(7.dp.toPx(), cap = StrokeCap.Round))
                // Burbujas dentro del líquido.
                bubbles.forEach { b ->
                    val by = surfaceY + (body.bottom - surfaceY) * b.y
                    drawCircle(Color.White.copy(alpha = 0.35f), radius = b.r.dp.toPx() / 2, center = Offset(left + 6.dp.toPx() + (tankW - 12.dp.toPx()) * b.x, by), style = Stroke(1f))
                }
            }
        }

        // Cristal: reflejo vertical y contorno, tapa elíptica.
        drawRoundRect(
            Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.0f), Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.0f)), startX = left + tankW * 0.12f, endX = left + tankW * 0.32f),
            topLeft = Offset(left + tankW * 0.12f, body.top + ell), size = Size(tankW * 0.2f, body.height - ell * 2), cornerRadius = CornerRadius(20f),
        )
        drawPath(bodyPath, Hud.Cyan.copy(alpha = 0.45f), style = Stroke(1.dp.toPx()))
        drawOval(Color(0x14FFFFFF), topLeft = Offset(left, top), size = Size(tankW, ell))
        drawOval(Hud.Cyan.copy(alpha = 0.5f), topLeft = Offset(left, top), size = Size(tankW, ell), style = Stroke(1.dp.toPx()))
        // Marcas de nivel.
        for (k in 1..3) {
            val y = innerBottom - (innerBottom - innerTop) * k / 4f
            drawLine(Hud.Cyan.copy(alpha = 0.35f), Offset(left + tankW - 10.dp.toPx(), y), Offset(left + tankW - 3.dp.toPx(), y), 1f)
        }

        // Líneas desplegables hacia las lecturas.
        val textX = left + tankW + 30.dp.toPx()
        val rows = listOf(
            "NIVEL" to (level?.let { "${(it * 100).toInt()} %" } ?: "—"),
            "LITROS" to (liters?.let { "${"%.0f".format(it)} / ${capacityL.toInt()} L" } ?: "—"),
            "AUTONOMÍA" to (rangeKm?.let { "$it km" } ?: "—"),
        )
        val rowH = (size.height - 8.dp.toPx()) / rows.size
        rows.forEachIndexed { i, (label, value) ->
            val ry = top + rowH * i + rowH / 2
            val from = Offset(left + tankW, if (level != null) surfaceY.coerceIn(body.top, body.bottom) else (body.top + body.bottom) / 2)
            val elbow = Offset(left + tankW + 18.dp.toPx(), ry)
            val p = Path().apply { moveTo(from.x, from.y); lineTo(elbow.x, elbow.y); lineTo(textX - 4.dp.toPx(), ry) }
            drawPath(p, liquid.copy(alpha = 0.18f), style = Stroke(4.dp.toPx()))
            drawPath(p, liquid.copy(alpha = 0.85f), style = Stroke(1.dp.toPx()))
            drawText(tm.measure(label, TextStyle(color = Hud.TextMuted, fontSize = 9.sp, letterSpacing = 1.2.sp)), topLeft = Offset(textX, ry - 15.dp.toPx()))
            drawText(tm.measure(value, TextStyle(color = Hud.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)), topLeft = Offset(textX, ry - 3.dp.toPx()))
        }
    }
}

/**
 * Inclinación lateral del móvil (radianes), suavizada. Sin sensor, 0. Se devuelve el estado (no el
 * valor) para leerlo solo al dibujar: así el sensor redibuja el depósito sin recomponer la pantalla.
 */
@Composable
private fun rememberTilt(): MutableFloatState {
    val context = LocalContext.current
    val tilt = remember { mutableFloatStateOf(0f) }
    DisposableEffect(Unit) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                // El líquido queda horizontal respecto al suelo: compensa el giro del móvil.
                val angle = atan2(e.values[0], e.values[1])
                tilt.floatValue += (angle - tilt.floatValue) * 0.12f
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sensor?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME) }
        onDispose { sm.unregisterListener(listener) }
    }
    return tilt
}
