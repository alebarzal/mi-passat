package com.mipassat.app.domain

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Aguja del depósito encontrada en la foto. */
data class GaugeNeedle(
    /** Nivel 0..1 (0 = reserva, 1 = lleno). */
    val level: Double,
    /** Ángulo de la punta en grados desde arriba, en el sentido del reloj. */
    val angleDeg: Double,
    /** Centro de la esfera (píxeles de la imagen analizada). */
    val centerX: Double,
    val centerY: Double,
)

/**
 * Lee la aguja del depósito en una foto del cuadro analógico de VW (Passat B7/CC, también TGI):
 * las esferas pequeñas de abajo tienen una aguja roja que sale de un tapón con aro cromado y
 * barren de 0 (abajo a la izquierda, zona roja) a lleno (abajo a la derecha) pasando por ½ arriba.
 *
 * 1. Busca manchas rojas alargadas (agujas y marcas de reserva).
 * 2. Es aguja si, al prolongarla por un extremo, aparece el aro del tapón: ese es el centro.
 * 3. Las agujas grandes son las de las esferas principales; de las pequeñas, la de la derecha
 *    (bajo el velocímetro) es la de gasolina. En el TGI la de la izquierda es la del gas.
 *
 * Trabaja con píxeles ARGB para poder probarlo sin Android. La foto debe estar derecha.
 */
object FuelGaugeReader {

    /** Ángulo de la aguja en vacío y en lleno (½ queda arriba, a 0°). */
    const val EMPTY_DEG = -120.0
    const val FULL_DEG = 120.0
    /** Luminancia del aro cromado del tapón (la esfera negra ronda 15; el aro, 40-200). */
    private const val BRIGHT = 45f

    private class Blob(val xs: IntArray, val ys: IntArray)

    private class Needle(val cx: Double, val cy: Double, val tipDeg: Double, val length: Double, val midX: Double)

    fun read(argb: IntArray, width: Int, height: Int): GaugeNeedle? {
        if (width < 40 || height < 40 || argb.size < width * height) return null
        val lum = FloatArray(width * height) { i ->
            val p = argb[i]
            (0.299f * (p shr 16 and 0xFF) + 0.587f * (p shr 8 and 0xFF) + 0.114f * (p and 0xFF))
        }
        val needles = redBlobs(argb, width, height).mapNotNull { needleOf(it, lum, width, height) }
        if (needles.isEmpty()) return null

        // Agujas grandes (esferas principales) fuera si hay otras claramente más cortas.
        val longest = needles.maxOf { it.length }
        val big = needles.filter { it.length >= longest * 0.62 }
        var small = needles.filter { it.length < longest * 0.62 }.ifEmpty { needles }
        // Con las dos esferas grandes a la vista, la de gasolina va bajo la de la derecha.
        if (big.size >= 2 && small !== needles) {
            val middle = big.sortedBy { it.cx }.let { (it.first().cx + it.last().cx) / 2 }
            small = small.filter { it.cx > middle }
        }
        // La del gas (TGI) lleva el surtidor verde: nunca es la de gasolina, aunque la otra no se vea.
        small = small.filter { !hasGreenIcon(argb, width, height, it) }
        val fuel = small.maxByOrNull { it.midX } ?: return null
        val level = ((fuel.tipDeg - EMPTY_DEG) / (FULL_DEG - EMPTY_DEG)).coerceIn(0.0, 1.0)
        return GaugeNeedle(level, fuel.tipDeg, fuel.cx, fuel.cy)
    }

    /** Píxeles verdes vivos dentro de la esfera pequeña (el surtidor del GNC). */
    private fun hasGreenIcon(argb: IntArray, w: Int, h: Int, n: Needle): Boolean {
        val r = n.length * 1.3
        val minPx = max(6, ((w * h) / 30_000))
        var count = 0
        for (y in (n.cy - r).toInt().coerceAtLeast(0)..(n.cy + r).toInt().coerceAtMost(h - 1)) {
            for (x in (n.cx - r).toInt().coerceAtLeast(0)..(n.cx + r).toInt().coerceAtMost(w - 1)) {
                val dx = x - n.cx; val dy = y - n.cy
                if (dx * dx + dy * dy > r * r) continue
                val p = argb[y * w + x]
                val red = p shr 16 and 0xFF; val g = p shr 8 and 0xFF; val b = p and 0xFF
                if (g >= 90 && g >= red * 1.5 && g >= b * 1.5) count++
            }
        }
        return count >= minPx
    }

    private fun isRed(p: Int): Boolean {
        val r = p shr 16 and 0xFF
        val g = p shr 8 and 0xFF
        val b = p and 0xFF
        val m = max(g, b)
        return r >= 100 && r - m >= 55 && r >= m * 1.6
    }

    /** Manchas rojas (8-vecinos) con un tamaño mínimo según la resolución. */
    private fun redBlobs(argb: IntArray, w: Int, h: Int): List<Blob> {
        val seen = BooleanArray(w * h)
        val minSize = max(6, (w * h) / 40_000)
        val out = mutableListOf<Blob>()
        val stack = IntArray(w * h)
        for (start in 0 until w * h) {
            if (seen[start] || !isRed(argb[start])) continue
            var top = 0
            stack[top++] = start
            seen[start] = true
            val xs = ArrayList<Int>()
            val ys = ArrayList<Int>()
            while (top > 0) {
                val i = stack[--top]
                val x = i % w
                val y = i / w
                xs += x; ys += y
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx
                    val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val j = ny * w + nx
                    if (!seen[j] && isRed(argb[j])) { seen[j] = true; stack[top++] = j }
                }
            }
            if (xs.size >= minSize) out += Blob(xs.toIntArray(), ys.toIntArray())
        }
        return out
    }

    /** Si la mancha es una aguja, su centro de giro y el ángulo de la punta. */
    private fun needleOf(b: Blob, lum: FloatArray, w: Int, h: Int): Needle? {
        val n = b.xs.size
        val mx = b.xs.average()
        val my = b.ys.average()
        var sxx = 0.0; var syy = 0.0; var sxy = 0.0
        for (i in 0 until n) {
            val dx = b.xs[i] - mx; val dy = b.ys[i] - my
            sxx += dx * dx; syy += dy * dy; sxy += dx * dy
        }
        sxx /= n; syy /= n; sxy /= n
        // Eje principal de la mancha.
        val tr = sxx + syy
        val det = sxx * syy - sxy * sxy
        val l1 = tr / 2 + sqrt(max(0.0, tr * tr / 4 - det))
        val l2 = max(0.0, tr - l1)
        var ux = if (abs(sxy) > 1e-9) l1 - syy else if (sxx >= syy) 1.0 else 0.0
        var uy = if (abs(sxy) > 1e-9) sxy else if (sxx >= syy) 0.0 else 1.0
        val norm = sqrt(ux * ux + uy * uy).takeIf { it > 0 } ?: return null
        ux /= norm; uy /= norm
        var tMin = Double.MAX_VALUE; var tMax = -Double.MAX_VALUE
        for (i in 0 until n) {
            val t = (b.xs[i] - mx) * ux + (b.ys[i] - my) * uy
            if (t < tMin) tMin = t
            if (t > tMax) tMax = t
        }
        val length = tMax - tMin
        val thickness = 4 * sqrt(l2)
        if (length < max(8.0, w * 0.02) || length < 3.2 * max(thickness, 1.0)) return null

        // Probar los dos extremos: detrás del de giro está el tapón con su aro.
        var best: Needle? = null
        var bestScore = 0.0
        for (sign in intArrayOf(-1, 1)) {
            val tEnd = if (sign < 0) tMin else tMax
            val ex = mx + ux * tEnd
            val ey = my + uy * tEnd
            val ox = ux * sign
            val oy = uy * sign
            var k = 0.12
            while (k <= 0.9) {
                val d = k * length
                val cx = ex + ox * d
                val cy = ey + oy * d
                val score = ringScore(lum, w, h, cx, cy, d)
                if (score > bestScore) {
                    bestScore = score
                    // La punta apunta del centro hacia el otro extremo.
                    val deg = Math.toDegrees(atan2(-ox, oy))
                    best = Needle(cx, cy, deg, length, mx)
                }
                k += 0.04
            }
        }
        return best?.takeIf { bestScore >= 0.45 && it.tipDeg in -155.0..155.0 }
    }

    /**
     * Cuánto parece haber un aro claro y completo de radio ~[gap] alrededor de (cx, cy), oscuro por
     * dentro y por fuera (el tapón sobre la esfera negra). Un trozo de aro cualquiera (el bisel, el
     * borde de la esfera) no da la vuelta entera y no puntúa.
     */
    private fun ringScore(lum: FloatArray, w: Int, h: Int, cx: Double, cy: Double, gap: Double): Double {
        val sectors = 16
        val perSector = 4
        fun brightAt(r: Double, a: Double): Boolean? {
            val x = (cx + r * cos(a)).toInt()
            val y = (cy + r * sin(a)).toInt()
            if (x < 0 || y < 0 || x >= w || y >= h) return null
            return lum[y * w + x] >= BRIGHT
        }
        /** Sectores con algún punto claro en una banda fina alrededor de r. */
        fun coverage(r: Double): Double? {
            var covered = 0
            for (s in 0 until sectors) {
                var hit = false
                for (k in 0 until perSector) {
                    val a = 2 * Math.PI * (s * perSector + k) / (sectors * perSector)
                    for (dr in doubleArrayOf(0.0, 0.8, -0.8)) {
                        if (brightAt(r + dr, a) ?: return null) hit = true
                    }
                }
                if (hit) covered++
            }
            return covered.toDouble() / sectors
        }
        fun frac(r: Double): Double? {
            var bright = 0
            val steps = sectors * perSector
            for (s in 0 until steps) if (brightAt(r, 2 * Math.PI * s / steps) ?: return null) bright++
            return bright.toDouble() / steps
        }
        var bestR = 0.0
        var ring = 0.0
        var r = gap * 0.75
        while (r <= gap * 1.25) {
            val c = coverage(r) ?: return 0.0
            if (c > ring) { ring = c; bestR = r }
            r += max(0.5, gap * 0.04)
        }
        if (ring < 0.8) return 0.0
        val inside = frac(bestR * 0.5) ?: return 0.0
        val outside = frac(bestR * 1.45) ?: return 0.0
        return ring - inside - outside
    }
}
