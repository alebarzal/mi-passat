package com.mipassat.app.domain

import com.mipassat.app.data.local.RefuelEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelModelTest {
    private fun refuel(day: Long, liters: Double, full: Boolean = true) =
        RefuelEntity("r$day", "g", day, liters, 1.5, liters * 1.5, null, null, full, updatedAt = day)

    @Test fun sin_viajes_baja_con_la_media_diaria() {
        // Lleno el día 0 y 20 L el día 10: 2 L/día.
        val e = FuelModel.estimate(listOf(refuel(0, 70.0), refuel(10, 20.0)), 70.0, null, null, 15, 5.6)
        assertFalse(e.fromTrips)
        assertEquals(2.0, e.litersPerDay, 1e-9)
        assertEquals(70.0 - 5 * 2.0, e.litersNow!!, 1e-9)
    }

    @Test fun con_viajes_baja_con_los_km_y_calibra_con_los_repostajes() {
        // Lleno el día 0; 100 km al día del 0 al 9; el día 10 entran 60 L → 6 L/100 km.
        val drives = (0L..9L).map { DriveDay(it, 100.0) } + DriveDay(12, 50.0)
        val e = FuelModel.estimate(listOf(refuel(0, 70.0), refuel(10, 60.0)), 70.0, null, null, 14, 5.6, drives = drives)
        assertTrue(e.fromTrips)
        assertEquals(6.0, e.tripLitersPer100, 1e-9)
        // Tras el lleno del día 10 solo se han hecho 50 km: 3 L.
        assertEquals(67.0, e.litersNow!!, 1e-9)
        // Días sin coche no gastan nada.
        assertEquals(67.0, e.curve.last { it.first == 13L }.second, 1e-9)
    }

    @Test fun trayectos_sin_medir_suben_el_calibrado() {
        // Solo se miden 500 de los 1000 km reales a 6 L/100: entran 60 L → 12 L por cada 100 km medidos.
        val drives = (0L..9L).map { DriveDay(it, 50.0) }
        val e = FuelModel.estimate(listOf(refuel(0, 70.0), refuel(10, 60.0)), 70.0, null, null, 10, 5.6, drives = drives)
        assertEquals(12.0, e.tripLitersPer100, 1e-9)
    }

    @Test fun mucho_tiempo_sin_viajes_vuelve_a_la_media_diaria() {
        val drives = listOf(DriveDay(0, 30.0))
        val e = FuelModel.estimate(listOf(refuel(0, 70.0)), 70.0, null, null, 40, 5.6, drives = drives)
        assertFalse(e.fromTrips)
    }

    @Test fun el_consumo_del_cuadro_manda_en_la_autonomia() {
        // Ancla al 50 % de 60 L hoy y el cuadro marca 5,0 L/100 km: 30 L dan 600 km.
        val e = FuelModel.estimate(emptyList(), 60.0, 0.5, 100, 100, 5.6, dashboardPer100 = 5.0)
        assertEquals(30.0, e.litersNow!!, 1e-9)
        assertEquals(600, e.rangeKm)
        assertEquals(5.0, e.tripLitersPer100, 1e-9)
    }
}
