package com.mipassat.app.data.importer

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Prueba con facturas reales que NO están en el repositorio (llevan datos personales).
 * Pon los PDF en una carpeta y pásala con la variable de entorno MIPASSAT_FACTURAS; para cada uno
 * se imprime lo que entiende el lector (en build/test-results). Sin la variable, no hace nada.
 */
class RealInvoiceTest {
    @Test fun facturas_reales() {
        val dir = System.getenv("MIPASSAT_FACTURAS")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        dir!!.listFiles { f -> f.extension.equals("pdf", true) }!!.forEach { f ->
            val text = PDDocument.load(f).use { PDFTextStripper().apply { sortByPosition = true }.getText(it) }
            val p = InvoiceParser.parse(text)
            println("== ${f.name}")
            println("taller=${p.workshop} fecha=${p.date} matricula=${p.plate} km=${p.km} total=${p.total} factura=${p.invoiceNumber}")
            p.items.forEach { println("  · ${it.description} = ${it.amount} -> ${it.type}") }
            p.records.forEach { println("  => ${it.type} ${it.cost} | ${it.notes}") }
            p.refuel?.let { println("  => repostaje $it") }
        }
    }
}
