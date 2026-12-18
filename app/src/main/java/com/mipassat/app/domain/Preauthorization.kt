package com.mipassat.app.domain

import com.mipassat.app.data.local.RefuelEntity
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Preautorizaciones de las gasolineras automáticas (Low Cost, Ballenoil, Plenoil...): al pedir
 * «lleno» el banco avisa de una retención grande (p. ej. 100 €) y después el cargo se liquida con
 * lo que de verdad se ha echado, sin otra notificación. Aquí está la lógica para no guardar la
 * retención como si fuera el total del repostaje. Todo es puro para poder probarlo.
 */
object Preauthorization {
    /** Ningún gasóleo ni gasolina en España baja ni sube de aquí: fuera de ese margen el total está mal. */
    const val MIN_PRICE = 0.8
    const val MAX_PRICE = 2.5

    /** Días hacia atrás en que se busca un precio de referencia entre tus repostajes. */
    const val REFERENCE_DAYS = 60

    fun plausible(pricePerLiter: Double?) = pricePerLiter != null && pricePerLiter in MIN_PRICE..MAX_PRICE

    /** ¿Tiene pinta de retención? Importes redondos y altos (50, 90, 100, 150 €...). */
    fun looksLikePreauth(amount: Double): Boolean = amount >= 50.0 && abs(amount - amount.roundToLong()) < 0.005

    /**
     * Último €/L creíble de tus repostajes completados en los últimos [REFERENCE_DAYS] días,
     * mejor si es de la misma gasolinera.
     */
    fun referencePrice(refuels: List<RefuelEntity>, station: String?, today: Long, excludeId: String? = null): Double? {
        val usable = refuels.filter {
            !it.deleted && !it.pending && it.id != excludeId && plausible(it.pricePerLiter) &&
                it.date in (today - REFERENCE_DAYS)..today
        }.sortedByDescending { it.date }
        val sameStation = station?.let { s -> usable.firstOrNull { it.station.equals(s, ignoreCase = true) } }
        return (sameStation ?: usable.firstOrNull())?.pricePerLiter
    }

    /** Resultado de cerrar un repostaje detectado por el banco. */
    data class Settlement(
        val total: Double,
        /** El total no es el del cargo: se ha estimado o lo has escrito tú. */
        val adjusted: Boolean,
        /** El total es una estimación (litros × precio de referencia). */
        val estimated: Boolean,
        /** Lo que retuvo el banco, si no era el total real. */
        val preauth: Double?,
    )

    /**
     * Total final del repostaje. [charged] es lo que avisó el banco, [paid] lo que has escrito tú
     * (manda siempre) y [reference] un €/L para estimarlo si el cargo era una retención.
     * Devuelve null si el cargo no cuadra y no hay forma de estimarlo.
     */
    fun settle(charged: Double, liters: Double, paid: Double? = null, reference: Double? = null): Settlement? {
        if (paid != null) {
            val differs = abs(paid - charged) >= 0.01
            return Settlement(cents(paid), differs, false, if (differs && charged > paid) charged else null)
        }
        if (liters <= 0) return null
        if (charged / liters <= MAX_PRICE) return Settlement(charged, false, false, null)
        if (!plausible(reference)) return null
        return Settlement(cents(liters * reference!!), true, true, charged)
    }

    /**
     * Respuesta escrita a la notificación: litros y, si vienen, euros.
     * «45,3» · «45,3 62,10» · «45,3 L 62,10 €» · «62,10€ 45,3l». Sin marcas, el primero son litros.
     */
    fun parseReply(text: String?): Pair<Double, Double?>? {
        if (text.isNullOrBlank()) return null
        val nums = NUMBER.findAll(text.lowercase()).map { m ->
            val value = m.groupValues[1].replace(',', '.').toDoubleOrNull()
            val unit = m.groupValues[2].trim()
            value to unit
        }.filter { it.first != null }.map { it.first!! to it.second }.toList()
        if (nums.isEmpty()) return null
        val euros = nums.firstOrNull { it.second.startsWith("€") || it.second.startsWith("e") }
        val liters = nums.firstOrNull { it.second.startsWith("l") } ?: nums.firstOrNull { it !== euros }
        val l = liters?.first?.takeIf { it in 1.0..150.0 } ?: return null
        val e = (euros ?: nums.firstOrNull { it !== liters })?.first?.takeIf { it in 1.0..400.0 }
        return l to e
    }

    /**
     * ¿Es esta fila del extracto el cargo ya liquidado de un repostaje guardado por notificación?
     * Misma gasolinera, ±1 día, y el importe del banco es menor que el guardado (era una retención)
     * o casi igual (era una estimación).
     */
    fun isSettlementOf(r: RefuelEntity, day: Long, amount: Double, station: String): Boolean {
        if (r.deleted || r.source != "NOTIFICATION" || abs(r.date - day) > 1) return false
        if (!r.station.equals(station, ignoreCase = true)) return false
        val close = abs(r.total - amount) <= maxOf(0.5, r.total * 0.03)
        // Solo se baja el importe si lo guardado huele a retención; si no, es otro repostaje.
        val wasHold = r.pending || looksLikePreauth(r.total) || !plausible(r.pricePerLiter)
        return close || (amount < r.total - 0.005 && wasHold)
    }

    private val NUMBER = Regex("(\\d+(?:[.,]\\d+)?)\\s*(€|eur\\w*|l\\b|litros?)?")
    private fun cents(v: Double) = (v * 100).roundToLong() / 100.0
}
