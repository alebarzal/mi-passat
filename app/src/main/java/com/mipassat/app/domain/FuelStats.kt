package com.mipassat.app.domain

import com.mipassat.app.data.local.ExpenseEntity
import com.mipassat.app.data.local.MaintenanceEntity
import com.mipassat.app.data.local.RefuelEntity
import java.time.LocalDate
import java.time.YearMonth

/** Categorías de gasto del coche, en el orden fijo de la leyenda y los colores. */
enum class SpendCategory(val label: String) {
    FUEL("Combustible"), MAINTENANCE("Mantenimiento"), PARKING("Parking"), TOLLS("Peajes"),
}

/** Gasto de un mes, por categoría. */
data class MonthSpend(val month: YearMonth, val byCategory: Map<SpendCategory, Double>) {
    val total: Double get() = byCategory.values.sum()
    operator fun get(c: SpendCategory) = byCategory[c] ?: 0.0
}

data class FuelStats(
    /** Últimos 12 meses, del más antiguo al actual. */
    val months: List<MonthSpend>,
    /** Año natural en curso. */
    val yearByCategory: Map<SpendCategory, Double>,
    val yearTotal: Double,
    /** Gasto medio mensual en los últimos 12 meses (desde el primer dato si hay menos). */
    val avgMonthly: Double?,
    /** Consumo entre dos llenados con km: (día del segundo llenado, L/100 km). */
    val consumption: List<Pair<Long, Double>>,
    /** Precio por litro de cada repostaje: (día, €/L). */
    val prices: List<Pair<Long, Double>>,
    val liters12m: Double,
    val refuels12m: Int,
)

/** Estadísticas de gasto y consumo para la pantalla de Combustible. */
object FuelStatsCalculator {

    fun compute(
        refuels: List<RefuelEntity>,
        maintenance: List<MaintenanceEntity>,
        expenses: List<ExpenseEntity>,
        today: LocalDate = LocalDate.now(),
    ): FuelStats {
        val sorted = refuels.sortedBy { it.date }
        val priced = sorted.filter { (it.liters ?: 0.0) > 0 && it.total > 0 }
        val avgPrice = FuelModel.weighted(priced.map { it.total / it.liters!! })
        fun litersOf(r: RefuelEntity) = r.liters ?: avgPrice?.let { r.total / it } ?: 0.0

        // Todos los gastos como (día, categoría, importe).
        val items = buildList {
            refuels.forEach { add(Triple(it.date, SpendCategory.FUEL, it.total)) }
            maintenance.forEach { m -> m.cost?.let { add(Triple(m.date, SpendCategory.MAINTENANCE, it)) } }
            expenses.forEach { add(Triple(it.date, if (it.category == "PEAJE") SpendCategory.TOLLS else SpendCategory.PARKING, it.amount)) }
        }
        fun ym(day: Long) = YearMonth.from(LocalDate.ofEpochDay(day))
        val current = YearMonth.from(today)
        val months = (11 downTo 0).map { back ->
            val m = current.minusMonths(back.toLong())
            MonthSpend(m, items.filter { ym(it.first) == m }.groupBy { it.second }.mapValues { (_, v) -> v.sumOf { it.third } })
        }
        val yearItems = items.filter { LocalDate.ofEpochDay(it.first).year == today.year }
        val yearByCategory = SpendCategory.entries.associateWith { c -> yearItems.filter { it.second == c }.sumOf { it.third } }

        val firstMonth = items.minOfOrNull { it.first }?.let { ym(it) }
        val windowStart = current.minusMonths(11)
        val activeMonths = when {
            firstMonth == null -> 0
            firstMonth.isAfter(windowStart) -> months.count { !it.month.isBefore(firstMonth) }
            else -> 12
        }
        val avgMonthly = if (activeMonths > 0) months.sumOf { it.total } / activeMonths else null

        val fulls = sorted.filter { it.fullTank && it.odometerKm != null }
        val consumption = fulls.zipWithNext().mapNotNull { (a, b) ->
            val km = b.odometerKm!! - a.odometerKm!!
            if (km <= 50) return@mapNotNull null
            val liters = sorted.filter { it.date > a.date && it.date <= b.date && it !== a }.sumOf { litersOf(it) }
            (liters / km * 100).takeIf { it in 2.0..25.0 }?.let { b.date to it }
        }
        val prices = priced.map { it.date to it.total / it.liters!! }

        val since = today.minusMonths(12).toEpochDay()
        val last12 = sorted.filter { it.date >= since }
        return FuelStats(
            months = months,
            yearByCategory = yearByCategory,
            yearTotal = yearByCategory.values.sum(),
            avgMonthly = avgMonthly,
            consumption = consumption,
            prices = prices,
            liters12m = last12.sumOf { litersOf(it) },
            refuels12m = last12.size,
        )
    }
}
