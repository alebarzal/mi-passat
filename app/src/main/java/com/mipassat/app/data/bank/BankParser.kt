package com.mipassat.app.data.bank

import java.text.Normalizer
import java.time.LocalDate
import java.util.Locale

/** Qué es un cargo del banco para el coche. */
enum class BankKind(val label: String) { FUEL("Combustible"), PARKING("Parking"), TOLL("Peaje") }

/** Un pago del coche detectado en una notificación o en un extracto. */
data class BankMove(
    val date: LocalDate?,
    val amount: Double,
    val merchant: String,
    val kind: BankKind,
    /** Texto original (línea del extracto o de la notificación), para revisarlo. */
    val raw: String,
)

/**
 * Reconoce pagos de gasolinera, parking y peajes en las notificaciones de las apps de los bancos
 * (y de Google Wallet) y en extractos (CSV, TXT o el texto de un PDF). Todo se analiza en el
 * móvil: nada sale de él. Para añadir una cadena o un formato nuevo, amplía las listas de abajo y
 * añade un caso en BankParserTest.
 */
object BankParser {

    /** Marcas de gasolinera (en minúsculas y sin tildes) y el nombre con que se guardan. */
    private val FUEL_BRANDS = listOf(
        "repsol" to "Repsol", "cepsa" to "Cepsa", "moeve" to "Moeve", "galp" to "Galp", "shell" to "Shell",
        "ballenoil" to "Ballenoil", "plenoil" to "Plenoil", "petroprix" to "Petroprix", "petronor" to "Petronor",
        "avia" to "Avia", "esclatoil" to "Esclatoil", "bonarea" to "bonÀrea", "disa" to "Disa", "meroil" to "Meroil",
        "campsa" to "Campsa", "valcarce" to "Valcarce", "low cost" to "Low Cost", "q8" to "Q8", "texaco" to "Texaco",
        "carrefour gasolinera" to "Carrefour", "alcampo gasolinera" to "Alcampo", "eroski gasolinera" to "Eroski",
        "costco gasolinera" to "Costco", "bp" to "BP",
    )
    private val FUEL_WORDS = Regex("\\b(estacion(es)? de servicio|est\\. ?serv|gasolinera|carburante|gasoleo|gasolina|combustible|area de servicio)\\b")
    /**
     * "E.S." / "EE.SS." solo con sus puntos: sin ellos casaba con la palabra "es" y cualquier
     * aviso del banco ("tu pago es de 20 €") acababa guardado como repostaje.
     */
    private val ES_ABBREV = Regex("(?<![a-z0-9])(e\\.\\s?s\\.|ee\\.\\s?ss\\.?)")
    /** Palabras de un cargo con tarjeta (para los pagos sin comercio conocido, que decide el GPS). */
    private val PAYMENT_WORDS = Regex("\\b(compra|pago|pagado|cargo|tarjeta|operacion|apple pay|google pay|wallet)\\b")
    private val PARKING_WORDS = Regex("\\b(parking|aparcamiento|telpark|empark|saba|indigo|easypark|elparking|zona azul|zona verde|parquimetro|apcoa|interparking)\\b")
    private val TOLL_WORDS = Regex("\\b(peaje|autopista|abertis|via-?t|bip ?& ?drive|ausol|audasa|aucat|aumar|aulesa|avasa|autopistas|ap-\\d+)\\b")
    /** Lo que no es un pago (entradas de dinero, devoluciones, avisos de saldo...). */
    private val NOT_A_PAYMENT = Regex("\\b(devolucion|abono|ingreso|recibid[oa]|reembolso|transferencia de|nomina|saldo disponible|bizum recibido)\\b")

    /** Importe: 1.234,56 · 45,30 · 45.30, con signo opcional; con € o EUR delante o detrás si viene. */
    private val AMOUNT = Regex("(?<![\\d.,])([-−]?)\\s?(\\d{1,3}(?:\\.\\d{3})+,\\d{2}|\\d{1,3}(?:,\\d{3})+\\.\\d{2}|\\d+[.,]\\d{2})(?![\\d])")
    private val CURRENCY_NEAR = Regex("(€|eur\\b)")
    private val DATE = Regex("\\b(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{2,4})\\b|\\b(\\d{4})-(\\d{2})-(\\d{2})\\b")

    fun normalize(s: String): String = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace('−', '-')

    /** Tipo de gasto y comercio según el texto, o null si no es del coche. */
    fun classify(text: String): Pair<BankKind, String>? {
        val n = normalize(text)
        FUEL_BRANDS.firstOrNull { (k, _) -> Regex("\\b${Regex.escape(k)}\\b").containsMatchIn(n) }?.let { return BankKind.FUEL to it.second }
        if (FUEL_WORDS.containsMatchIn(n) || ES_ABBREV.containsMatchIn(n)) return BankKind.FUEL to "Gasolinera"
        if (TOLL_WORDS.containsMatchIn(n)) return BankKind.TOLL to "Peaje"
        PARKING_WORDS.find(n)?.let { m -> return BankKind.PARKING to m.value.replaceFirstChar { it.uppercase() } }
        return null
    }

    fun parseAmount(s: String): Double? {
        val t = s.replace("−", "-").trim()
        val clean = when {
            Regex("^\\d{1,3}(\\.\\d{3})+,\\d{2}$").matches(t) -> t.replace(".", "").replace(',', '.')
            Regex("^\\d{1,3}(,\\d{3})+\\.\\d{2}$").matches(t) -> t.replace(",", "")
            else -> t.replace(',', '.')
        }
        return clean.toDoubleOrNull()
    }

    fun parseDate(s: String, today: LocalDate = LocalDate.now()): LocalDate? {
        val m = DATE.find(s) ?: return null
        return runCatching {
            if (m.groupValues[4].isNotEmpty()) {
                LocalDate.of(m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toInt())
            } else {
                var y = m.groupValues[3].toInt()
                if (y < 100) y += 2000
                LocalDate.of(y, m.groupValues[2].toInt(), m.groupValues[1].toInt())
            }
        }.getOrNull()?.takeIf { !it.isAfter(today.plusDays(1)) && it.isAfter(today.minusYears(15)) }
    }

    /**
     * Notificación de una app de banco: "Compra de 45,30 € en REPSOL..." → pago de combustible.
     * Exige un importe con € o EUR cerca para no confundir otros números.
     */
    fun parseNotification(title: String?, text: String?, today: LocalDate = LocalDate.now()): BankMove? {
        val full = listOfNotNull(title, text).joinToString(" · ")
        val n = normalize(full)
        if (NOT_A_PAYMENT.containsMatchIn(n)) return null
        val (kind, merchant) = classify(full) ?: return null
        val amount = notificationAmount(n) ?: return null
        return BankMove(parseDate(full, today) ?: today, amount, merchant, kind, full.trim())
    }

    /**
     * Cargo con tarjeta en un comercio que el texto no deja reconocer ("Has pagado 52,00 € en
     * COMERCIO 0231"). Sale como posible repostaje y solo se guarda si el GPS dice que estás en
     * una gasolinera. null si el texto ya es de gasolinera, parking o peaje (eso es
     * [parseNotification]) o si no parece un pago.
     */
    fun parseUnknownPayment(title: String?, text: String?, today: LocalDate = LocalDate.now()): BankMove? {
        val full = listOfNotNull(title, text).joinToString(" · ")
        val n = normalize(full)
        if (NOT_A_PAYMENT.containsMatchIn(n) || !PAYMENT_WORDS.containsMatchIn(n)) return null
        if (classify(full) != null) return null
        val amount = notificationAmount(n) ?: return null
        return BankMove(parseDate(full, today) ?: today, amount, "Gasolinera", BankKind.FUEL, full.trim())
    }

    /** Nombre para guardar a partir del rótulo del Ministerio ("REPSOL" → "Repsol", "LA RECTA" → "La Recta"). */
    fun stationName(brand: String): String {
        classify(brand)?.second?.takeIf { it != "Gasolinera" }?.let { return it }
        val es = Locale.forLanguageTag("es-ES")
        return brand.trim().lowercase(es).split(Regex("\\s+")).filter { it.isNotEmpty() }
            .joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(es) } }
            .ifBlank { "Gasolinera" }
    }

    /** Primer importe con € o EUR cerca (para no confundir otros números), de más de 0 y hasta 400 €. */
    private fun notificationAmount(n: String): Double? {
        val amount = AMOUNT.findAll(n).firstOrNull { m ->
            val around = n.substring((m.range.first - 6).coerceAtLeast(0), (m.range.last + 7).coerceAtMost(n.length))
            CURRENCY_NEAR.containsMatchIn(around)
        }?.let { parseAmount(it.groupValues[2]) } ?: return null
        return amount.takeIf { it > 0 && it <= 400 }   // un repostaje o parking no pasa de ahí
    }

    /**
     * Extracto: cada línea (o fila de CSV) con fecha, concepto e importe. De cada línea se toma el
     * primer importe negativo (el cargo); si no hay signos, el primero que aparece después del
     * concepto (el último suele ser el saldo).
     */
    fun parseStatement(text: String, today: LocalDate = LocalDate.now()): List<BankMove> {
        val out = mutableListOf<BankMove>()
        for (rawLine in text.lines()) {
            val line = rawLine.replace('\t', ' ').replace(';', ' ').replace("\"", " ").trim()
            if (line.length < 8) continue
            val n = normalize(line)
            if (NOT_A_PAYMENT.containsMatchIn(n)) continue
            val (kind, merchant) = classify(line) ?: continue
            val date = parseDate(line, today) ?: continue
            // Quita las fechas para que "12.01.2026" no cuente como importe.
            val noDates = DATE.replace(n, " ")
            val amounts = AMOUNT.findAll(noDates).map { (it.groupValues[1].isNotEmpty()) to parseAmount(it.groupValues[2]) }
                .filter { it.second != null }.toList()
            if (amounts.isEmpty()) continue
            val pick = amounts.firstOrNull { it.first } ?: amounts.first()
            val amount = pick.second!!
            if (amount <= 0 || amount > 400) continue
            out += BankMove(date, amount, merchant, kind, rawLine.trim())
        }
        // La misma fila repetida (p. ej. el PDF repite cabeceras de página) cuenta una vez.
        return out.distinctBy { Triple(it.date, it.amount, it.merchant) }
    }
}
