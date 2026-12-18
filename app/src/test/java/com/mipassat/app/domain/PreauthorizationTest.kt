package com.mipassat.app.domain

import com.mipassat.app.data.bank.BankKind
import com.mipassat.app.data.bank.BankParser
import com.mipassat.app.data.local.RefuelEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PreauthorizationTest {
    private val today = 20_000L

    private fun refuel(
        id: String, day: Long, price: Double?, station: String? = "Low Cost",
        pending: Boolean = false, source: String = "MANUAL", total: Double = 50.0,
    ) = RefuelEntity(id, "g", day, 30.0, price, total, station, null, true, pending = pending, source = source, updatedAt = day)

    @Test fun reconoce_la_notificacion_de_low_cost() {
        val m = BankParser.parseNotification(
            "Has gastado", "-100,00 € PAGO MOVIL LOW COST CARBUR. DISPENSADOES AUTOMATICOS", LocalDate.of(2026, 12, 13),
        )!!
        assertEquals(BankKind.FUEL, m.kind)
        assertEquals("Low Cost", m.merchant)
        assertEquals(100.0, m.amount, 0.001)
        assertTrue(Preauthorization.looksLikePreauth(m.amount))
        assertFalse(Preauthorization.looksLikePreauth(12.76))
        assertFalse(Preauthorization.looksLikePreauth(40.0))
    }

    @Test fun precio_de_referencia_prefiere_la_misma_gasolinera() {
        val refuels = listOf(
            refuel("a", today - 5, 1.55, station = "Repsol"),
            refuel("b", today - 20, 1.42),
            refuel("c", today - 2, 3.33, station = "Low Cost"),           // absurdo: no vale
            refuel("d", today - 1, null, station = "Low Cost", pending = true),
            refuel("e", today - 90, 1.30),                                // demasiado antiguo
        )
        assertEquals(1.42, Preauthorization.referencePrice(refuels, "low cost", today)!!, 1e-9)
        assertEquals(1.55, Preauthorization.referencePrice(refuels, "Galp", today)!!, 1e-9)
        assertNull(Preauthorization.referencePrice(emptyList(), "Low Cost", today))
    }

    @Test fun cargo_normal_no_se_toca() {
        val s = Preauthorization.settle(45.30, 30.0)!!
        assertEquals(45.30, s.total, 1e-9)
        assertFalse(s.adjusted)
        assertNull(s.preauth)
    }

    @Test fun preautorizacion_se_estima_con_el_precio_de_referencia() {
        val s = Preauthorization.settle(100.0, 8.75, reference = 1.459)!!
        assertEquals(12.77, s.total, 1e-9)
        assertTrue(s.adjusted && s.estimated)
        assertEquals(100.0, s.preauth!!, 1e-9)
    }

    @Test fun sin_referencia_no_se_puede_arreglar() {
        assertNull(Preauthorization.settle(100.0, 8.75))
    }

    @Test fun el_importe_escrito_manda() {
        val s = Preauthorization.settle(100.0, 8.75, paid = 12.76, reference = 1.9)!!
        assertEquals(12.76, s.total, 1e-9)
        assertTrue(s.adjusted)
        assertFalse(s.estimated)
        assertEquals(100.0, s.preauth!!, 1e-9)
    }

    @Test fun respuesta_con_litros_y_euros() {
        assertEquals(45.3 to null, Preauthorization.parseReply("45,3"))
        assertEquals(45.3 to 62.10, Preauthorization.parseReply("45,3 62,10"))
        assertEquals(45.3 to 62.10, Preauthorization.parseReply("45,3 L 62,10 €"))
        assertEquals(45.3 to 62.10, Preauthorization.parseReply("62,10€ 45,3l"))
        assertEquals(32.5 to 47.4, Preauthorization.parseReply("32.5 litros 47.40 euros"))
        assertNull(Preauthorization.parseReply("mucho"))
        assertNull(Preauthorization.parseReply(""))
    }

    @Test fun el_extracto_liquida_el_repostaje_de_la_notificacion() {
        val r = refuel("n", today, null, pending = true, source = "NOTIFICATION", total = 100.0)
        assertTrue(Preauthorization.isSettlementOf(r, today + 1, 12.76, "Low Cost"))
        // Estimado a 12,77 y el banco dice 12,76.
        assertTrue(Preauthorization.isSettlementOf(r.copy(total = 12.77), today, 12.76, "Low Cost"))
        // Otra gasolinera, otro día o un repostaje puesto a mano: no.
        assertFalse(Preauthorization.isSettlementOf(r, today, 12.76, "Repsol"))
        assertFalse(Preauthorization.isSettlementOf(r, today + 3, 12.76, "Low Cost"))
        assertFalse(Preauthorization.isSettlementOf(r.copy(source = "MANUAL"), today, 12.76, "Low Cost"))
        // Un cargo mayor que lo guardado es otro repostaje.
        assertFalse(Preauthorization.isSettlementOf(r.copy(total = 20.0), today, 60.0, "Low Cost"))
        // Un repostaje normal (45,30 € a 1,51 €/L) no se rebaja con otro cargo menor del mismo día.
        val normal = r.copy(total = 45.30, liters = 30.0, pricePerLiter = 1.51, pending = false)
        assertFalse(Preauthorization.isSettlementOf(normal, today, 20.0, "Low Cost"))
        assertTrue(Preauthorization.isSettlementOf(normal, today, 45.30, "Low Cost"))
    }
}
