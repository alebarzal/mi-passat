package com.mipassat.app.data.importer

import com.mipassat.app.domain.MaintenanceType
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Concepto de la factura con su importe (IVA incluido) y el tipo de mantenimiento si se reconoce. */
data class InvoiceItem(val description: String, val amount: Double, val type: MaintenanceType?)

/** Registro de mantenimiento propuesto: uno por tipo reconocido. */
data class ProposedRecord(val type: MaintenanceType, val cost: Double, val notes: String)

/** Repostaje propuesto (ticket o factura de gasolinera). */
data class ProposedRefuel(val liters: Double?, val pricePerLiter: Double?, val total: Double, val station: String?)

data class ParsedInvoice(
    val workshop: String?,
    val date: LocalDate?,
    val plate: String?,
    val km: Int?,
    val total: Double?,
    val invoiceNumber: String?,
    val items: List<InvoiceItem>,
    /** Registros a crear en el Taller; la suma de sus importes es el total de la factura. */
    val records: List<ProposedRecord>,
    /** Si es de gasolinera, el repostaje (y [records] vacío). */
    val refuel: ProposedRefuel?,
)

/**
 * Convierte el texto de una factura de taller o de gasolinera en registros para la app.
 *
 * Funciona con el texto que sale del PDF (PdfBox), que no siempre respeta el orden de las columnas,
 * así que no depende de posiciones: busca etiquetas ("Fecha factura", "Matrícula", "Total ...
 * incluidos"), líneas de artículo (un código "123456 - DESCRIPCIÓN" y sus importes con 2 decimales,
 * el último es el total con IVA) y palabras clave para cada tipo de mantenimiento.
 *
 * Probado con facturas de Norauto. Para otro taller con otro formato, añade aquí su caso (ver
 * README, "Importar facturas").
 */
object InvoiceParser {

    private val KNOWN_WORKSHOPS = listOf(
        "Norauto", "Midas", "Feu Vert", "Euromaster", "Confortauto", "Confort Auto", "Speedy", "Carglass",
        "Bosch Car Service", "Point S", "Rodi", "Aurgi", "First Stop", "Vulco", "Talleres", "Volkswagen",
    )
    private val STATIONS = listOf("Repsol", "Cepsa", "Moeve", "BP", "Galp", "Shell", "Ballenoil", "Plenoil", "Petroprix", "Petronor", "Avia", "Carrefour", "Alcampo", "Eroski")

    /** Palabras clave por tipo (en minúsculas y sin tildes). El orden importa: lo más específico antes. */
    private val KEYWORDS: List<Pair<MaintenanceType, Regex>> = listOf(
        MaintenanceType.FILTRO_HABITACULO to Regex("habitaculo|antipolen|polen|filtro (de )?cabina"),
        MaintenanceType.FILTRO_AIRE to Regex("filtro (de )?aire"),
        MaintenanceType.FILTRO_COMBUSTIBLE to Regex("filtro (de )?(combustible|gasoil|gasoleo|gasolina)"),
        MaintenanceType.ESCOBILLAS to Regex("escobilla|limpiaparabrisas (delantero|trasero)|wiper|aerotwin"),
        MaintenanceType.CALENTADORES to Regex("calentador|bujia(s)? de (pre)?calentamiento|precalentamiento"),
        MaintenanceType.CORREA_ACCESORIOS to Regex("correa (de )?(accesorios|auxiliar|alternador|servicio|poly-?v|multipista|trapezoidal)"),
        MaintenanceType.DISTRIBUCION to Regex("distribucion|correa dentada"),
        MaintenanceType.LIMPIAPARABRISAS to Regex("liquido (de )?(limpia|lava)parabrisas|lavaparabrisas|limpiacristales"),
        MaintenanceType.LIQUIDO_FRENOS to Regex("liquido (de )?frenos?|dot ?4"),
        MaintenanceType.PASTILLAS_FRENO to Regex("pastilla"),
        MaintenanceType.DISCOS_FRENO to Regex("disco"),
        MaintenanceType.BATERIA to Regex("bateria"),
        MaintenanceType.REFRIGERANTE to Regex("refrigerante|anticongelante"),
        MaintenanceType.NEUMATICOS_TRASEROS to Regex("neumatico.*tras|tras.*neumatico"),
        MaintenanceType.NEUMATICOS_DELANTEROS to Regex("neumatico|cubierta"),
        MaintenanceType.ACEITE to Regex("aceite|lubricante|\\b[05]w-?\\d{2}\\b|filtro (de )?aceite"),
        MaintenanceType.ITV to Regex("\\bitv\\b|inspeccion tecnica"),
        MaintenanceType.CHEQUEOS to Regex("chequeo|control(es)? (de )?nivel|diagnos|revision de niveles|inspeccion visual"),
        MaintenanceType.REVISION to Regex("revision|mantenimiento (oficial|programado)"),
    )

    private val money = Regex("(?<![\\d.,])(\\d{1,5}[.,]\\d{2})(?![\\d])")
    // La descripción puede empezar por un número ("5L REPSOL ELITE...").
    private val itemCode = Regex("(\\d{3,})\\s+-\\s+(\\S[^\\n]*?)(?=\\s+\\d+[.,]\\d{2}|\\s*$)")
    private val dateRx = Regex("(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{2,4})")

    fun normalize(s: String): String = java.text.Normalizer.normalize(s.lowercase(Locale.ROOT), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")

    private fun num(s: String) = s.replace(',', '.').toDoubleOrNull()

    fun parse(text: String): ParsedInvoice {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val norm = lines.map(::normalize)

        val workshop = KNOWN_WORKSHOPS.firstOrNull { w -> norm.any { normalize(w) in it } }
        val station = STATIONS.firstOrNull { s -> norm.any { Regex("\\b${normalize(s)}\\b").containsMatchIn(it) } }

        // Fecha: la de factura o venta si está etiquetada; si no, la primera que aparezca.
        val date = (lines.indices.firstOrNull { "fecha factura" in norm[it] || "fecha venta" in norm[it] || norm[it].startsWith("fecha") }
            ?.let { dateRx.find(lines[it]) } ?: dateRx.find(text))?.let { m ->
            val (d, mo, y) = m.destructured
            runCatching { LocalDate.of(if (y.length == 2) 2000 + y.toInt() else y.toInt(), mo.toInt(), d.toInt()) }.getOrNull()
        }

        val plate = Regex("matr[ií]cula\\s*:?\\s*([0-9]{4}\\s?[A-Z]{3})", RegexOption.IGNORE_CASE).find(text)
            ?.groupValues?.get(1)?.replace(" ", "")?.uppercase()?.let { "${it.take(4)} ${it.drop(4)}" }

        // Km del coche: solo con etiqueta clara. "De 165000 KM O 11 AÑOS" es el nombre de un paquete, no los km.
        val km = lines.zip(norm).firstNotNullOfOrNull { (l, n) ->
            if ("anos" in n) return@firstNotNullOfOrNull null
            Regex("(kilometraje|km actuales|kms?\\s*:|odometro|kilometros\\s*:)\\s*([\\d.]{4,9})", RegexOption.IGNORE_CASE).find(l)
                ?.groupValues?.get(2)?.replace(".", "")?.toIntOrNull()?.takeIf { it in 1_000..999_999 }
        }

        val invoiceNumber = Regex("(?:n[°ºo]\\s*factura|factura\\s*n[°ºo]?)\\s*:?\\s*([A-Z0-9-]{5,})", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)

        // Total: "Total impuestos incluidos", "total a pagar", "importe total"... el último que aparezca.
        val totalRx = Regex("total (impuestos incluidos|iva incluido|a pagar|factura)|importe total|total ticket|^total\\b")
        fun isTaxLine(n: String) = "tva" in n || ("iva" in n && "incluid" !in n)
        val total = lines.indices.filter { totalRx.containsMatchIn(norm[it]) && "descuento" !in norm[it] && "base" !in norm[it] && !isTaxLine(norm[it]) }
            .mapNotNull { i -> money.findAll(lines[i]).lastOrNull()?.groupValues?.get(1)?.let(::num) }
            .lastOrNull()
            ?: lines.indices.filter { "total" in norm[it] && "base" !in norm[it] && "descuento" !in norm[it] }
                .mapNotNull { i -> money.findAll(lines[i]).map { num(it.groupValues[1]) ?: 0.0 }.maxOrNull() }.maxOrNull()

        // Líneas de artículo: código + descripción + importes (el último, total con IVA).
        // Si el PDF parte la fila en dos (descripción en una línea y números en la de al lado), se
        // usan los importes de la línea vecina que solo tenga números.
        val onlyNumbers = Regex("^[\\d\\s.,€%]+$")
        val items = lines.mapIndexedNotNull { i, l ->
            val m = itemCode.find(l) ?: return@mapIndexedNotNull null
            // Fuera la cantidad que a veces queda pegada al final ("... 5W30 1").
            val desc = m.groupValues[2].trim().trimEnd('-', ' ').replace(Regex("\\s+\\d{1,2}$"), "")
            val source = when {
                money.containsMatchIn(l) -> l
                i + 1 < lines.size && onlyNumbers.matches(lines[i + 1]) -> lines[i + 1]
                i > 0 && onlyNumbers.matches(lines[i - 1]) -> lines[i - 1]
                else -> return@mapIndexedNotNull null
            }
            val amount = money.findAll(source).lastOrNull()?.groupValues?.get(1)?.let(::num) ?: return@mapIndexedNotNull null
            if (amount <= 0.0) return@mapIndexedNotNull null
            val n = normalize(desc)
            InvoiceItem(desc, amount, KEYWORDS.firstOrNull { it.second.containsMatchIn(n) }?.first)
        }

        // ¿Gasolinera? Litros y precio por litro.
        val fuelText = norm.any { Regex("gasoleo|gasoil|diesel e\\+|sin plomo|efitec|\\bsp ?9[58]\\b|adblue|carburante").containsMatchIn(it) }
        val liters = Regex("(\\d{1,3}[.,]\\d{1,3})\\s*(l|lts?|litros)\\b", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.let(::num)
        val ppl = Regex("(\\d[.,]\\d{3})\\s*(€|eur)?\\s*/\\s*l", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.let(::num)
        val isRefuel = workshop == null && station != null && (fuelText || liters != null) && items.none { it.type != null }
        if (isRefuel && total != null) {
            return ParsedInvoice(null, date, plate, km, total, invoiceNumber, items, emptyList(), ProposedRefuel(liters, ppl, total, station))
        }

        // Un registro por tipo; lo que no se reconoce (chequeos, controles, envíos...) se suma al
        // principal y se apunta en sus notas, para que el gasto total cuadre con la factura.
        val recognized = items.filter { it.type != null }.groupBy { it.type!! }
        val others = items.filter { it.type == null && it.amount > 0 }
        val records = recognized.entries.sortedByDescending { e -> e.value.sumOf { it.amount } }.mapIndexed { i, (type, its) ->
            var cost = its.sumOf { it.amount }
            val notes = mutableListOf(its.joinToString(" · ") { it.description.lowercase().replaceFirstChar(Char::uppercase) })
            if (i == 0 && others.isNotEmpty()) {
                cost += others.sumOf { it.amount }
                notes += "Incluye: " + others.joinToString(", ") { "${it.description.lowercase().replaceFirstChar(Char::uppercase)} ${"%.2f".format(Locale("es", "ES"), it.amount)} €" }
            }
            ProposedRecord(type, Math.round(cost * 100) / 100.0, notes.joinToString(". "))
        }.toMutableList()

        // Si los artículos no cuadran con el total (descuentos globales, formato distinto), se ajusta
        // el registro principal; si no hay artículos reconocibles, queda como revisión con el total.
        if (records.isEmpty() && total != null) {
            records += ProposedRecord(MaintenanceType.REVISION, total, "Factura importada: revisa el tipo de mantenimiento")
        } else if (total != null) {
            val diff = total - records.sumOf { it.cost }
            if (kotlin.math.abs(diff) >= 0.05) records[0] = records[0].copy(cost = Math.round((records[0].cost + diff) * 100) / 100.0)
        }

        return ParsedInvoice(workshop, date, plate, km, total, invoiceNumber, items, records, null)
    }

    val displayDate: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale("es", "ES"))
}
