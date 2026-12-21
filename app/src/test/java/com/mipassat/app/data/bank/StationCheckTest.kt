package com.mipassat.app.data.bank

import com.mipassat.app.data.prices.Station
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StationCheckTest {
    private val repsol = Station("1", "REPSOL", "Ctra. N-620 km 3", "Salamanca", "L-D: 24H", 40.96, -5.66, emptyMap())

    @Test fun junto_a_la_gasolinera() {
        assertTrue(StationCheck.verdict(repsol, 60.0, 15.0) is AtStation.Yes)
        // Fijo regular: el margen crece con la precisión.
        assertTrue(StationCheck.verdict(repsol, 380.0, 150.0) is AtStation.Yes)
    }

    @Test fun lejos_con_buen_gps_no_es_un_repostaje() {
        assertEquals(AtStation.No, StationCheck.verdict(repsol, 1_200.0, 10.0))
        assertEquals(AtStation.No, StationCheck.verdict(null, null, 20.0))
    }

    @Test fun con_un_fijo_malo_no_se_sabe() {
        assertEquals(AtStation.Unknown, StationCheck.verdict(repsol, 1_500.0, 900.0))
    }
}
