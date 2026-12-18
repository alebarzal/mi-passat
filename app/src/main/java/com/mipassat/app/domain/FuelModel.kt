package com.mipassat.app.domain

import com.mipassat.app.data.local.RefuelEntity
import com.mipassat.app.data.local.TripEntity
import java.time.Instant
import java.time.ZoneId
import kotlin.math.pow

/** Km recorridos en un día (suma de los viajes medidos con GPS). */
data class DriveDay(val day: Long, val km: Double)

/** Resultado del modelo de combustible. */
data class FuelEstimate(
    val capacityL: Double,
    /** Litros estimados hoy en el depósito. Null si aún no hay ningún dato. */
    val litersNow: Double?,
    val levelNow: Double?,          // 0..1
    /** Gasto diario previsto (con viajes: km diarios recientes × consumo). */
    val litersPerDay: Double,
    /** L/100 km medido entre llenados con km, o calibrado con los viajes; null sin datos suficientes. */
    val litersPer100Km: Double?,
    val rangeKm: Int?,
    /** Día (epochDay) en que probablemente toque repostar (reserva ~12 %). */
    val nextRefuelDay: Long?,
    val avgDaysBetweenRefuels: Double?,
    val avgLitersPerRefuel: Double?,
    val avgEurosPerRefuel: Double?,
    val avgPricePerLiter: Double?,
    /** Curva diaria estimada del depósito: (epochDay, litros). */
    val curve: List<Pair<Long, Double>>,
    /** Litros por cada 100 km de viaje medido: con esto baja el depósito y se calcula el gasto de cada viaje. */
    val tripLitersPer100: Double = 0.0,
    /** true si el depósito se está calculando con los km de los viajes (Bluetooth + GPS). */
    val fromTrips: Boolean = false,
    /** Km diarios de media en las últimas 4 semanas con viajes medidos. */
    val kmPerDay: Double? = null,
)

/**
 * Modelo de consumo que aprende con el histórico.
 *
 * Con viajes medidos (al conectar el Bluetooth del coche se enciende el GPS hasta que se aparca):
 * - El depósito baja cada día lo que se ha conducido: km del día × litros/100 km.
 * - Los litros/100 km se calibran con los repostajes: litros que entran / km medidos desde el
 *   repostaje anterior. Si algún trayecto no se mide (otro conductor, móvil sin batería), el
 *   calibrado sube y lo compensa, así el nivel no se desvía.
 * - Si pasan más de [TRACKING_GAP_DAYS] días sin ningún viaje medido, se vuelve a la media diaria
 *   (puede que se haya dejado de medir).
 *
 * Sin viajes (o antes del primero):
 * - Consumo diario: litros que entran en cada repostaje / días desde el anterior,
 *   combinados con una media móvil ponderada (cada dato anterior pesa un 25 % menos).
 *
 * Siempre: el nivel parte del ancla (nivel indicado a mano) o del primer repostaje, un "depósito
 * lleno" lo devuelve a la capacidad y los repostajes pendientes (sin litros) se estiman con el precio medio.
 */
object FuelModel {

    private const val DECAY = 0.75
    private const val RESERVE = 0.12
    private const val CURVE_DAYS = 90
    /** Días sin viajes medidos tras los que se deja de confiar en ellos. */
    const val TRACKING_GAP_DAYS = 10
    /** Km medidos mínimos entre repostajes para calibrar. */
    private const val MIN_CALIBRATION_KM = 80.0

    /** Agrupa los viajes terminados con km por el día en que empezaron. */
    fun driveDays(trips: List<TripEntity>, zone: ZoneId = ZoneId.systemDefault()): List<DriveDay> =
        trips.filter { !it.deleted && it.endedAt != null && (it.distanceKm ?: 0.0) > 0.0 }
            .groupBy { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate().toEpochDay() }
            .map { (day, list) -> DriveDay(day, list.sumOf { it.distanceKm!! }) }
            .sortedBy { it.day }

    fun estimate(
        refuels: List<RefuelEntity>,
        capacityL: Double,
        anchorLevel: Double?,
        anchorDay: Long?,
        today: Long,
        defaultLitersPer100: Double,
        defaultLitersPerDay: Double = 1.8,
        drives: List<DriveDay> = emptyList(),
        /**
         * Consumo medio que marca el coche (foto del cuadro). Si está, manda sobre lo calculado:
         * con él baja el depósito por km y se da la autonomía, igual que hace el ordenador de a bordo.
         */
        dashboardPer100: Double? = null,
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
        val litersPerDayHistoric = weighted(dailyRates) ?: defaultLitersPerDay

        // L/100 km entre dos llenados con kilómetros.
        val fulls = sorted.filter { it.fullTank && it.odometerKm != null }
        val per100 = fulls.zipWithNext().mapNotNull { (a, b) ->
            val km = b.odometerKm!! - a.odometerKm!!
            if (km <= 50) return@mapNotNull null
            val liters = sorted.filter { it.date > a.date && it.date <= b.date && it !== a }.sumOf { litersOf(it) }
            if (liters > 0) liters / km * 100 else null
        }.filter { it in 2.0..25.0 }
        val litersPer100 = weighted(per100)

        // --- Viajes medidos ---------------------------------------------------------------------
        val kmByDay = drives.filter { it.day <= today }.associate { it.day to it.km }
        val firstDrive = kmByDay.keys.minOrNull()
        val lastDrive = kmByDay.keys.maxOrNull()
        /** Días en los que el depósito baja por km (entre el primer viaje y poco después del último). */
        fun tracked(day: Long) = firstDrive != null && day >= firstDrive && day <= lastDrive!! + TRACKING_GAP_DAYS
        fun kmBetween(from: Long, untilExclusive: Long) = kmByDay.entries.filter { it.key >= from && it.key < untilExclusive }.sumOf { it.value }

        // Calibrado: litros que entran en cada repostaje / km medidos desde el anterior.
        // Media ponderada de sumas (no de cocientes) para que los intervalos cortos no manden.
        val calibration = if (firstDrive == null) emptyList() else sorted.zipWithNext().mapNotNull { (a, b) ->
            if (a.date < firstDrive || !tracked(b.date)) return@mapNotNull null
            val km = kmBetween(a.date, b.date)
            val liters = litersOf(b)
            if (km < 20 || liters <= 0) null else liters to km
        }
        val calibrated = run {
            if (calibration.sumOf { it.second } < MIN_CALIBRATION_KM) return@run null
            var l = 0.0; var k = 0.0
            calibration.forEachIndexed { i, (liters, km) ->
                val w = DECAY.pow(calibration.size - 1 - i)
                l += liters * w; k += km * w
            }
            (l / k * 100).takeIf { it in 2.0..40.0 }
        }
        val tripPer100 = dashboardPer100 ?: calibrated ?: litersPer100 ?: defaultLitersPer100

        // Previsión: km diarios de las últimas 4 semanas (si hay al menos una de viajes medidos).
        val fromTrips = tracked(today)
        val kmPerDay = if (firstDrive != null && fromTrips) {
            val from = maxOf(firstDrive, today - 27)
            val days = (today - from + 1).toInt()
            if (days >= 7) kmBetween(from, today + 1) / days else null
        } else null
        val litersPerDay = kmPerDay?.let { it * tripPer100 / 100 } ?: litersPerDayHistoric

        // --- Simulación del nivel día a día -----------------------------------------------------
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
                // Con viajes, lo conducido ese día (hoy incluido); sin ellos, la media diaria al pasar el día.
                if (tracked(day)) level = (level - (kmByDay[day] ?: 0.0) * tripPer100 / 100).coerceAtLeast(0.0)
                if (day > today - CURVE_DAYS) curve += day to level
                if (day == today) break
                if (!tracked(day)) level = (level - litersPerDayHistoric).coerceAtLeast(0.0)
                day++
            }
            liters = level
        }

        val l100 = dashboardPer100 ?: litersPer100 ?: calibrated ?: defaultLitersPer100
        val range = liters?.let { (it / l100 * 100).toInt() }
        val nextDay = liters?.takeIf { litersPerDay > 0.05 }?.let { today + ((it - capacityL * RESERVE).coerceAtLeast(0.0) / litersPerDay).toLong() }
        val gaps = sorted.zipWithNext().map { (a, b) -> (b.date - a.date).toDouble() }.filter { it >= 1 }

        return FuelEstimate(
            capacityL = capacityL,
            litersNow = liters,
            levelNow = liters?.let { (it / capacityL).coerceIn(0.0, 1.0) },
            litersPerDay = litersPerDay,
            litersPer100Km = litersPer100 ?: calibrated ?: dashboardPer100,
            rangeKm = range,
            nextRefuelDay = nextDay,
            avgDaysBetweenRefuels = weighted(gaps),
            avgLitersPerRefuel = weighted(sorted.map { litersOf(it) }.filter { it > 0 }),
            avgEurosPerRefuel = weighted(sorted.map { it.total }),
            avgPricePerLiter = avgPrice,
            curve = curve,
            tripLitersPer100 = tripPer100,
            fromTrips = fromTrips,
            kmPerDay = kmPerDay,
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
