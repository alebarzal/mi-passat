package com.mipassat.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Cuadro dibujado a mano con las proporciones de la foto del Passat TGI (500 × 375): dos esferas
 * pequeñas con tapón de aro cromado y aguja roja; la de la izquierda (gas) lleva el surtidor verde.
 */
class FuelGaugeReaderTest {
    private val w = 500
    private val h = 375
    private val dark = argb(16, 16, 16)
    private val chrome = argb(150, 150, 150)
    private val red = argb(210, 25, 20)
    private val green = argb(30, 170, 40)

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun cluster(fuelDeg: Double?, gasDeg: Double = 120.0, gasIcon: Boolean = true): IntArray {
        val px = IntArray(w * h) { dark }
        fun ring(cx: Double, cy: Double, r: Double) {
            for (y in 0 until h) for (x in 0 until w) if (kotlin.math.abs(hypot(x - cx, y - cy) - r) <= 0.8) px[y * w + x] = chrome
        }
        fun needle(cx: Double, cy: Double, deg: Double) {
            val a = Math.toRadians(deg)
            val dx = sin(a); val dy = -cos(a)
            var t = 10.5
            while (t <= 27.0) {
                for (oy in -1..1) for (ox in -1..1) {
                    val x = (cx + dx * t).toInt() + ox; val y = (cy + dy * t).toInt() + oy
                    if (x in 0 until w && y in 0 until h) px[y * w + x] = red
                }
                t += 0.3
            }
        }
        // Esfera del gas (izquierda) y de gasolina (derecha), con sus aros exteriores.
        ring(90.0, 240.0, 8.5); ring(90.0, 240.0, 33.0); needle(90.0, 240.0, gasDeg)
        if (gasIcon) for (y in 258..266) for (x in 86..94) px[y * w + x] = green
        ring(410.0, 244.0, 8.5); ring(410.0, 244.0, 33.0)
        fuelDeg?.let { needle(410.0, 244.0, it) }
        return px
    }

    @Test fun lee_la_aguja_de_gasolina_en_toda_la_escala() {
        for (deg in listOf(-100.0, -90.0, -45.0, 0.0, 45.0, 90.0, 115.0)) {
            val g = FuelGaugeReader.read(cluster(deg), w, h)!!
            assertEquals("ángulo a $deg°", deg, g.angleDeg, 4.0)
            assertEquals(410.0, g.centerX, 3.0)
            val expected = (deg - FuelGaugeReader.EMPTY_DEG) / (FuelGaugeReader.FULL_DEG - FuelGaugeReader.EMPTY_DEG)
            assertEquals("nivel a $deg°", expected, g.level, 0.03)
        }
    }

    @Test fun nunca_lee_la_esfera_del_gas_como_gasolina() {
        assertNull(FuelGaugeReader.read(cluster(fuelDeg = null), w, h))
    }

    @Test fun sin_aguja_no_hay_lectura() {
        assertNull(FuelGaugeReader.read(IntArray(w * h) { dark }, w, h))
    }
}
