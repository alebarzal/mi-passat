package com.mipassat.app.data.bank

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class BankParserTest {
    private val today = LocalDate.of(2026, 11, 28)

    @Test fun notificacion_de_compra_en_gasolinera() {
        val m = BankParser.parseNotification("Pago con tarjeta", "Has pagado 45,30 € en E.S. REPSOL SALAMANCA con tu tarjeta ****1234", today)!!
        assertEquals(BankKind.FUEL, m.kind)
        assertEquals("Repsol", m.merchant)
        assertEquals(45.30, m.amount, 0.001)
        assertEquals(today, m.date)
    }

    @Test fun notificacion_con_eur_delante_y_gasolinera_sin_marca() {
        val m = BankParser.parseNotification("Compra aprobada", "EUR 62.10 - ESTACION DE SERVICIO LA RECTA", today)!!
        assertEquals(BankKind.FUEL, m.kind)
        assertEquals(62.10, m.amount, 0.001)
    }

    @Test fun parking_y_peaje() {
        assertEquals(BankKind.PARKING, BankParser.parseNotification("Compra", "3,45 € en TELPARK MADRID", today)!!.kind)
        assertEquals(BankKind.TOLL, BankParser.parseNotification("Compra", "Cargo de 7,90 EUR AUTOPISTA AP-6 VILLACASTIN", today)!!.kind)
    }

    @Test fun no_confunde_devoluciones_ni_otros_comercios() {
        assertNull(BankParser.parseNotification("Devolución", "Devolución de 45,30 € de REPSOL", today))
        assertNull(BankParser.parseNotification("Compra", "Has pagado 23,10 € en MERCADONA", today))
        assertNull(BankParser.parseNotification("Repsol", "Tu tarjeta Repsol tiene nuevos descuentos", today))
    }

    @Test fun extracto_csv_con_saldo() {
        val csv = """
            Fecha;Fecha valor;Concepto;Importe;Saldo
            12/11/2026;12/11/2026;COMPRA TARJ. 5402XXXX BALLENOIL VALLADOLID;-58,40;1.234,56
            13/11/2026;13/11/2026;COMPRA TARJ. 5402XXXX MERCADONA;-23,10;1.176,16
            15/11/2026;15/11/2026;COMPRA TARJ. 5402XXXX EMPARK PLAZA MAYOR;-4,20;1.171,96
            20/11/2026;20/11/2026;TRANSFERENCIA DE JUAN;150,00;1.321,96
        """.trimIndent()
        val moves = BankParser.parseStatement(csv, today)
        assertEquals(2, moves.size)
        assertEquals(BankKind.FUEL, moves[0].kind)
        assertEquals(58.40, moves[0].amount, 0.001)
        assertEquals(LocalDate.of(2026, 11, 12), moves[0].date)
        assertEquals(BankKind.PARKING, moves[1].kind)
        assertEquals(4.20, moves[1].amount, 0.001)
    }

    @Test fun extracto_de_pdf_sin_signos() {
        val text = """
            03.11.2026 CEPSA E.S. ARROYO 71,25 2.010,33
            03.11.2026 CEPSA E.S. ARROYO 71,25 2.010,33
        """.trimIndent()
        val moves = BankParser.parseStatement(text, today)
        assertEquals(1, moves.size)
        assertEquals(71.25, moves[0].amount, 0.001)
        assertEquals("Cepsa", moves[0].merchant)
    }
}
