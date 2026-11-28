package com.mipassat.app.data.importer

import com.mipassat.app.domain.MaintenanceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * Pruebas del lector de facturas con el formato de Norauto (estructura real de sus líneas, sin
 * datos personales del cliente) y con un ticket de gasolinera.
 */
class InvoiceParserTest {

    // Las filas aparecen en los dos órdenes en que las saca el PDF: descripción antes o después de los importes.
    private val norauto = """
        Norauto
        FACTURA
        N°Factura : NORES0000P00I0000000
        Fecha venta: 30/12/2025 18:25:13
        Fecha factura: 30/12/2025 18:25:13
        Descripción del Artículo Ctd BI (€) Impuesto % PVP (€) Total Descuentos Total Impuestos Incluidos(€)
        2404140 - 5L REPSOL ELITE L.LIFE 5W30 1 38.01 21.00 45.99 2.85 43.14
        Documento: ES0000000000000000
        Matrícula: 1829JHP
        ENVIO SMS 0.00
        1 0.00 21.00 0.00 0 0.0 9194 - ENVIO SMS
        De 165000 KM O 11 AÑOS 92.85
        CAMBIO ACEITE MARCA DIESEL 36.58
        1 32.24 21.00 39.00 2.42 36.58 283988 - CAMBIO ACEITE DIESEL AC. MARCA
        CAMBIO FILTRO DE ACEITE 21.57
        1 3.32 21.00 4.01 0.25 3.76 283992 - MONTAJE FILTRO DE ACEITE
        1 15.70 21.00 18.99 1.18 17.81 2097023 - FILTRO ACEITE NORAUTO 1166
        CHEQUEO CENTRALITAS ELECTRÓNICAS 11.26
        1 9.92 21.00 12.00 0.74 11.26 9550 - CHEQUEO CENTRALITAS ELECTRONIC
        CONTROLES NIVEL 1 DIESEL 12.19
        1 10.75 21.00 13.00 0.81 12.19 284000 - CONTROL NIVEL 1 DIESEL
        CONTROLES NIVEL 2 DIESEL 11.25
        1 9.92 21.00 12.00 0.75 11.25 284002 - CONTROL NIVEL 2 DIESEL
        Métodos de pago Importe
        Visa / Mastercard 135.99 €
        Total Descuentos 9.00 €
        Total Base Imponible 112.39 €
        Total TVA IVA 21% 112.39 € 23.60 €
        Total Impuestos Incluidos 135.99 €
    """.trimIndent()

    @Test fun norauto_cabecera() {
        val p = InvoiceParser.parse(norauto)
        assertEquals("Norauto", p.workshop)
        assertEquals(LocalDate.of(2025, 12, 30), p.date)
        assertEquals("1829 JHP", p.plate)
        assertEquals(135.99, p.total!!, 0.001)
        // "De 165000 KM O 11 AÑOS" es un paquete de mantenimiento, no los km del coche.
        assertNull(p.km)
        assertNull(p.refuel)
    }

    @Test fun norauto_aceite_y_chequeos_por_separado_que_cuadran_con_el_total() {
        val p = InvoiceParser.parse(norauto)
        assertEquals(listOf(MaintenanceType.ACEITE, MaintenanceType.CHEQUEOS), p.records.map { it.type })
        assertEquals(101.29, p.records[0].cost, 0.001)   // aceite, mano de obra, filtro y montaje
        assertEquals(34.70, p.records[1].cost, 0.001)    // chequeo de centralitas y controles de nivel
        assertEquals(135.99, p.records.sumOf { it.cost }, 0.001)
        assertEquals(7, p.items.size)   // sin el envío SMS de 0 €
        // Los artículos ya suman el total: no hace falta ajustar nada.
        assertEquals(135.99, p.items.sumOf { it.amount }, 0.001)
        assertEquals(4, p.items.count { it.type == MaintenanceType.ACEITE })
    }

    @Test fun filas_partidas_en_dos_lineas() {
        val text = """
            Norauto
            Fecha factura: 02/03/2026
            2097023 - FILTRO DE AIRE MANN C30
            1 15.70 21.00 18.99 1.18 17.81
            1 20.00 21.00 24.20 0.00 24.20
            3001 - FILTRO HABITACULO CARBON ACTIVO
            Total Impuestos Incluidos 42.01 €
        """.trimIndent()
        val p = InvoiceParser.parse(text)
        assertEquals(setOf(MaintenanceType.FILTRO_AIRE, MaintenanceType.FILTRO_HABITACULO), p.records.map { it.type }.toSet())
        assertEquals(42.01, p.records.sumOf { it.cost }, 0.001)
    }

    @Test fun correa_de_accesorios_y_limpiaparabrisas_no_se_confunden_con_distribucion() {
        val text = """
            Norauto
            Fecha factura: 10/04/2026
            4410 - CORREA AUXILIAR POLY-V 6PK1153 30.50
            4420 - LIQUIDO LIMPIAPARABRISAS 5L 6.90
            Total Impuestos Incluidos 37.40 €
        """.trimIndent()
        val p = InvoiceParser.parse(text)
        assertEquals(setOf(MaintenanceType.CORREA_ACCESORIOS, MaintenanceType.LIMPIAPARABRISAS), p.records.map { it.type }.toSet())
        assertEquals(37.40, p.records.sumOf { it.cost }, 0.001)
    }

    @Test fun ticket_de_gasolinera() {
        val text = """
            REPSOL
            E.S. Salamanca Norte
            Fecha: 12/01/2026 09:14
            Gasóleo A e+  45,32 L x 1,459 €/l
            TOTAL 66,12 €
        """.trimIndent()
        val p = InvoiceParser.parse(text)
        val r = p.refuel!!
        assertEquals(45.32, r.liters!!, 0.001)
        assertEquals(1.459, r.pricePerLiter!!, 0.0001)
        assertEquals(66.12, r.total, 0.001)
        assertEquals("Repsol", r.station)
        assertEquals(LocalDate.of(2026, 1, 12), p.date)
    }
}
