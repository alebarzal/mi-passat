package com.mipassat.app.domain

import com.mipassat.app.data.local.MaintenanceEntity
import com.mipassat.app.data.local.MaintenanceIntervalEntity
import java.time.LocalDate
import kotlin.math.max

/** Estado calculado de un tipo de mantenimiento. */
data class MaintenanceStatus(
    val type: MaintenanceType,
    val last: MaintenanceEntity?,
    val intervalKm: Int?,
    val intervalMonths: Int?,
    /** 0 = recién hecho, 1 = toca ahora, >1 = pasado. Null si no hay datos para calcular. */
    val progress: Double?,
    val kmLeft: Int?,
    val dueDate: LocalDate?,
    val status: Status,
)

/**
 * Calcula cuánto falta para cada mantenimiento a partir del último registro,
 * los km actuales y el intervalo (por km y por tiempo; manda el que antes llegue).
 */
object MaintenanceCalculator {

    /** A partir de este avance se avisa en ámbar (85 % del intervalo o 30 días antes del vencimiento). */
    const val SOON_THRESHOLD = 0.85
    const val SOON_DAYS = 30L

    fun compute(
        records: List<MaintenanceEntity>,
        intervals: List<MaintenanceIntervalEntity>,
        currentKm: Int?,
        today: LocalDate = LocalDate.now(),
    ): List<MaintenanceStatus> = MaintenanceType.entries.map { type ->
        val last = records.filter { it.type == type.name }.maxByOrNull { it.date }
        val custom = intervals.firstOrNull { it.type == type.name }
        val iKm = custom?.intervalKm ?: type.defaultKm
        val iMonths = custom?.intervalMonths ?: type.defaultMonths
        statusFor(type, last, iKm, iMonths, currentKm, today)
    }

    fun statusFor(
        type: MaintenanceType,
        last: MaintenanceEntity?,
        intervalKm: Int?,
        intervalMonths: Int?,
        currentKm: Int?,
        today: LocalDate,
    ): MaintenanceStatus {
        if (last == null) {
            return MaintenanceStatus(type, null, intervalKm, intervalMonths, null, null, null, Status.UNKNOWN)
        }
        // Sin intervalo (p. ej. chequeos y controles): solo se registra, sin barra ni avisos.
        if (intervalKm == null && intervalMonths == null && last.dueDate == null) {
            return MaintenanceStatus(type, last, null, null, null, null, null, Status.OK)
        }
        val lastDate = LocalDate.ofEpochDay(last.date)
        // Fecha límite: la de vencimiento explícita (ITV, seguro) o último + intervalo en meses.
        val due: LocalDate? = last.dueDate?.let { LocalDate.ofEpochDay(it) }
            ?: intervalMonths?.let { lastDate.plusMonths(it.toLong()) }

        var progress = 0.0
        var kmLeft: Int? = null
        if (intervalKm != null && last.odometerKm != null && currentKm != null) {
            val done = (currentKm - last.odometerKm).coerceAtLeast(0)
            progress = max(progress, done.toDouble() / intervalKm)
            kmLeft = intervalKm - done
        }
        if (due != null) {
            val total = (due.toEpochDay() - lastDate.toEpochDay()).coerceAtLeast(1)
            val elapsed = today.toEpochDay() - lastDate.toEpochDay()
            progress = max(progress, elapsed.toDouble() / total)
        }

        val daysLeft = due?.let { it.toEpochDay() - today.toEpochDay() }
        val status = when {
            progress >= 1.0 || (daysLeft != null && daysLeft < 0) -> Status.OVERDUE
            progress >= SOON_THRESHOLD || (daysLeft != null && daysLeft <= SOON_DAYS) ||
                (kmLeft != null && kmLeft <= 1_000) -> Status.SOON
            else -> Status.OK
        }
        return MaintenanceStatus(type, last, intervalKm, intervalMonths, progress, kmLeft, due, status)
    }

    /** Peor estado de una zona del coche (para colorear los puntos del modelo 3D). */
    fun zoneStatus(all: List<MaintenanceStatus>, zone: CarZone): Status {
        val s = all.filter { it.type.zone == zone }.map { it.status }
        return when {
            Status.OVERDUE in s -> Status.OVERDUE
            Status.SOON in s -> Status.SOON
            Status.OK in s -> Status.OK
            else -> Status.UNKNOWN
        }
    }
}
