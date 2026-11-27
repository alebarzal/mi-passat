package com.mipassat.app.domain

import com.mipassat.app.data.local.RefuelEntity
import kotlin.math.pow

/** Resultado del modelo de combustible. */
data class FuelEstimate(
    val capacityL: Double,
    /** Litros estimados hoy en el depósito. Null si aún no hay ningún dato. */
    val litersNow: Double?,
    val levelNow: Double?,          // 0..1
    val litersPerDay: Double,
    val litersPer100Km: Double?,    // medido entre llenados; null si no hay datos suficientes
    val rangeKm: Int?,
    /** Día (epochDay) en que probablemente toque repostar (reserva ~12 %). */
    val nextRefuelDay: Long?,
    val avgDaysBetweenRefuels: Double?,
    val avgLitersPerRefuel: Double?,
    val avgEurosPerRefuel: Double?,
    val avgPricePerLiter: Double?,
    /** Curva diaria estimada del depósito: (epochDay, litros). */
    val curve: List<Pair<Long, Double>>,
)

/**
 * Modelo de consumo que aprende con el histórico.
 *
 * - Consumo diario: litros que entran en cada repostaje / días desde el anterior,
 *   combinados con una media móvil ponderada (cada dato anterior pesa un 25 % menos),
 *   así los hábitos recientes mandan y la estimación mejora con cada repostaje.
 * - Nivel del depósito: simulación día a día desde el ancla (nivel indicado a mano)
 *   o desde el primer repostaje; un "depósito lleno" lo devuelve a la capacidad.
 * - Repostajes pendientes (sin litros) se estiman con el precio medio.
 */
object FuelModel {

    private const val DECAY = 0.75
    private const val RESERVE = 0.12
    private const val CURVE_DAYS = 90

    fun estimate(
        refuels: List<RefuelEntity>,
        capacityL: Double,
        anchorLevel: Double?,
        anchorDay: Long?,
        today: Long,
        defaultLitersPer100: Double,
        defaultLitersPerDay: Double = 1.8,
    ): FuelEstimate {
        val sorted = refuels.sortedWith(compareBy({ it.date }, { it.updatedAt }))
        val priced = sorted.filter { (it.liters ?: 0.0) > 0 && it.total > 0 }
        val avgPrice = weighted(priced.map { it.total / it.liters!! })
        fun litersOf(r: RefuelEntity): Double = r.liters ?: avgPrice?.let { r.total / it } ?: 0.0

        // Consumo diario a partir de los intervalos entre repostajes.
        val dailyRates = sorted.zipWithNext().mapNotNull { (a, b) ->
            val days = (b.date - a.date).toDouble()
            if (days >= 1) litersOf(b) / days else null
        }
        val litersPerDay = weighted(dailyRates) ?: defaultLitersPerDay

        // L/100 km entre dos llenados con kilómetros.
        val fulls = sorted.filter { it.fullTank && it.odometerKm != null }
        val per100 = fulls.zipWithNext().mapNotNull { (a, b) ->
            val km = b.odometerKm!! - a.odometerKm!!
            if (km <= 50) return@mapNotNull null
            val liters = sorted.filter { it.date > a.date && it.date <= b.date && it !== a }.sumOf { litersOf(it) }
            if (liters > 0) liters / km * 100 else null
        }.filter { it in 2.0..25.0 }
        val litersPer100 = weighted(per100)

        // Simulación del nivel día a día.
        data class Event(val day: Long, val apply: (Double) -> Double)
        val events = mutableListOf<Event>()
        if (anchorLevel != null && anchorDay != null) events += Event(anchorDay) { anchorLevel * capacityL }
        sorted.forEach { r -> events += Event(r.date) { lvl -> if (r.fullTank) capacityL else (lvl + litersOf(r)).coerceAtMost(capacityL) } }
        events.sortBy { it.day }

        var liters: Double? = null
        val curve = mutableListOf<Pair<Long, Double>>()
        if (events.isNotEmpty()) {
            var day = events.first().day
            var level = capacityL * 0.25 // supuesto inicial si el primer dato es un repostaje parcial
            var i = 0
            while (day <= today) {
                while (i < events.size && events[i].day == day) { level = events[i].apply(level); i++ }
                if (day > today - CURVE_DAYS) curve += day to level
                if (day == today) break
                level = (level - litersPerDay).coerceAtLeast(0.0)
                day++
            }
            liters = level
        }

        val l100 = litersPer100 ?: defaultLitersPer100
        val range = liters?.let { (it / l100 * 100).toInt() }
        val nextDay = liters?.let { today + ((it - capacityL * RESERVE).coerceAtLeast(0.0) / litersPerDay).toLong() }
        val gaps = sorted.zipWithNext().map { (a, b) -> (b.date - a.date).toDouble() }.filter { it >= 1 }

        return FuelEstimate(
            capacityL = capacityL,
            litersNow = liters,
            levelNow = liters?.let { (it / capacityL).coerceIn(0.0, 1.0) },
            litersPerDay = litersPerDay,
            litersPer100Km = litersPer100,
            rangeKm = range,
            nextRefuelDay = nextDay,
            avgDaysBetweenRefuels = weighted(gaps),
            avgLitersPerRefuel = weighted(sorted.map { litersOf(it) }.filter { it > 0 }),
            avgEurosPerRefuel = weighted(sorted.map { it.total }),
            avgPricePerLiter = avgPrice,
            curve = curve,
        )
    }

    /** Media móvil ponderada: el último valor pesa 1, el anterior 0,75, el anterior 0,56... */
    fun weighted(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        var sum = 0.0; var wsum = 0.0
        val n = values.size
        values.forEachIndexed { i, v ->
            val w = DECAY.pow(n - 1 - i)
            sum += v * w; wsum += w
        }
        return sum / wsum
    }
}
