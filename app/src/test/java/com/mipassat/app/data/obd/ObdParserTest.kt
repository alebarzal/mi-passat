package com.mipassat.app.data.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ObdParserTest {
    @Test fun rpm_velocidad_temperatura() {
        assertEquals(1726, ObdParser.rpm("41 0C 1A F8\r\r>"))
        assertEquals(88, ObdParser.speedKmh("410D58"))
        assertEquals(90, ObdParser.coolantC("SEARCHING...\n41 05 82"))
        assertEquals(50.2, ObdParser.fuelPct("41 2F 80")!!, 0.1)
        assertEquals(14.2, ObdParser.moduleVoltage("41 42 37 78")!!, 0.01)
    }

    @Test fun cabeceras_can_y_sin_datos() {
        assertEquals(1726, ObdParser.rpm("7E8 04 41 0C 1A F8"))
        assertNull(ObdParser.rpm("NO DATA"))
        assertNull(ObdParser.odometerKm("NO DATA"))
    }

    @Test fun cuentakilometros() {
        // 0x0016A8B4 = 1484980 -> 148498,0 km
        assertEquals(148498.0, ObdParser.odometerKm("41 A6 00 16 A8 B4")!!, 0.01)
    }

    @Test fun codigos_de_averia() {
        // CAN: 43, recuento 02, P0133 y P0401.
        assertEquals(listOf("P0133", "P0401"), ObdParser.dtcs("43 02 01 33 04 01"))
        // Sin recuento (K-line): tres pares, uno vacío.
        assertEquals(listOf("P2002", "U0100"), ObdParser.dtcs("43 20 02 C1 00 00 00"))
        assertEquals(emptyList<String>(), ObdParser.dtcs("43 00"))
        assertEquals(listOf("P0299"), ObdParser.dtcs("47 01 02 99", mode = 7))
    }

    @Test fun tension_atrv() {
        assertEquals(12.6, ObdParser.atVoltage("12.6V")!!, 0.001)
    }
}
