package com.mipassat.app.core.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.domain.Status

private val CardShape = RoundedCornerShape(18.dp)

/** Tarjeta de cristal: fondo translúcido con degradado y borde fino cian. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    accent: Color = Hud.Cyan,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .clip(CardShape)
            .background(Brush.verticalGradient(listOf(Hud.SurfaceStrong, Hud.Surface)))
            .border(1.dp, Brush.linearGradient(listOf(accent.copy(alpha = 0.45f), accent.copy(alpha = 0.05f))), CardShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

/** Etiqueta en mayúsculas espaciadas, como los rótulos de un cuadro de mandos. */
@Composable
fun HudLabel(text: String, modifier: Modifier = Modifier, color: Color = Hud.TextMuted) {
    Text(text.uppercase(), modifier = modifier, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Cifra grande con dígitos tabulares. */
@Composable
fun HudValue(value: String, unit: String? = null, color: Color = Hud.Text) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(value, style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"), color = color, maxLines = 1)
        if (unit != null) {
            Text(" $unit", style = MaterialTheme.typography.bodySmall, color = Hud.TextMuted, modifier = Modifier.padding(bottom = 3.dp))
        }
    }
}

/** Punto de estado; en ámbar y rojo late para llamar la atención. */
@Composable
fun StatusDot(status: Status, modifier: Modifier = Modifier) {
    val color = Hud.status(status)
    val pulse = status == Status.SOON || status == Status.OVERDUE
    // Solo los avisos llevan animación: un punto fijo no debe tener un reloj corriendo (en listas
    // largas, como el Taller, eso se nota al hacer scroll).
    if (!pulse) {
        Box(modifier.size(10.dp).drawBehind { drawCircle(color) })
        return
    }
    val t = rememberInfiniteTransition(label = "pulso")
    val halo by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1400), RepeatMode.Restart), label = "halo")
    Box(modifier.size(10.dp).drawBehind {
        drawCircle(color.copy(alpha = (1f - halo) * 0.5f), radius = size.minDimension / 2 * (1f + halo * 1.4f))
        drawCircle(color)
    })
}

/** Barra de progreso fina con color por estado. */
@Composable
fun HudProgress(progress: Float, status: Status, modifier: Modifier = Modifier) {
    val c = Hud.status(status)
    Box(modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Color(0x1AFFFFFF))) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).clip(CircleShape)
            .background(Brush.horizontalGradient(listOf(c.copy(alpha = 0.6f), c))))
    }
}
