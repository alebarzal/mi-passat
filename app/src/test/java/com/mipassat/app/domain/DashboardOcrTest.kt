package com.mipassat.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardOcrTest {

    /** Texto tal como lo da el OCR de la foto de ejemplo (cuadro VW con la página de consumo). */
    private val fotoEjemplo = listOf(
        "3", "4", "5", "2", "6", "1", "7", "0", "8", "1/min x1000",
        "NO 10:57 D7", "Consumo GNC", "5.5 kg/100km", "2.0 °C", "km trip", "7252 4.8",
        "60", "80", "100", "120", "40", "140", "20", "160", "180", "200", "220", "250", "280", "km/h",
    )

    @Test fun foto_de_ejemplo_km_parcial_y_consumo_en_kg() {
        val r = DashboardOcr.parse(fotoEjemplo)
        assertEquals(7252, r.odometerKm)
        assertEquals(4.8, r.tripKm!!, 1e-9)
        assertEquals(5.5, r.per100!!, 1e-9)
        assertTrue(r.per100InKg)
        assertNull(r.rangeKm)
    }

    @Test fun cabecera_y_valores_en_lineas_sueltas() {
        val r = DashboardOcr.parse(listOf("km", "trip", "184523", "312,6", "120", "280"))
        assertEquals(184523, r.odometerKm)
        assertEquals(312.6, r.tripKm!!, 1e-9)
    }

    @Test fun pagina_de_autonomia_y_consumo_en_litros() {
        val r = DashboardOcr.parse(listOf("Autonomía", "640 km", "Consumo medio", "5,2 l/100km", "184.523 km"))
        assertEquals(640, r.rangeKm)
        assertEquals(5.2, r.per100!!, 1e-9)
        assertEquals(false, r.per100InKg)
        assertEquals(184523, r.odometerKm)
    }

    @Test fun consumo_sin_unidad_junto_a_la_palabra() {
        val r = DashboardOcr.parse(listOf("Consumo", "6,1"))
        assertEquals(6.1, r.per100!!, 1e-9)
    }

    @Test fun nada_reconocible() {
        assertTrue(DashboardOcr.parse(listOf("NO 10:57", "2.0 °C")).isEmpty)
    }

    @Test fun calibrado_con_autonomia_y_consumo() {
        val r = DashboardReading(rangeKm = 600, per100 = 5.0)
        val f = DashboardCalibration.fix(r, capacityL = 66.0)
        assertEquals(30.0, f.liters!!, 1e-9)
        assertEquals(30.0 / 66.0, f.level!!, 1e-9)
        assertEquals(5.0, f.per100!!, 1e-9)
    }

    @Test fun la_aguja_manda_y_el_gas_no_cuenta() {
        val r = DashboardReading(rangeKm = 600, per100 = 5.5, per100InKg = true)
        val f = DashboardCalibration.fix(r, capacityL = 66.0, gaugeLevel = 0.5)
        assertEquals(33.0, f.liters!!, 1e-9)
        assertNull(f.per100)
        assertNull(DashboardCalibration.fix(r, 66.0).liters)
    }
}
