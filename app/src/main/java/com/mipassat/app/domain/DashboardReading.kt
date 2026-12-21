package com.mipassat.app.domain

import java.text.Normalizer
import java.util.Locale

/**
 * Lo que se lee en una foto del cuadro (la pantalla del ordenador de a bordo). Todo es opcional:
 * cada foto enseña unas cosas u otras según la página que tenga puesta el cuadro.
 */
data class DashboardReading(
    /** Kilómetros totales del cuentakilómetros. */
    val odometerKm: Int? = null,
    /** Consumo medio que marca el coche, en L/100 km (o kg/100 km en coches de gas). */
    val per100: Double? = null,
    /** true si el consumo viene en kg/100 km (GNC): no se usa para litros. */
    val per100InKg: Boolean = false,
    /** Autonomía que da el coche, en km. */
    val rangeKm: Int? = null,
    /** Km del parcial (trip). */
    val tripKm: Double? = null,
    /** Nivel del depósito (0..1) leído de la aguja en la foto (ver [FuelGaugeReader]). */
    val gaugeLevel: Double? = null,
) {
    val isEmpty get() = odometerKm == null && per100 == null && rangeKm == null && tripKm == null && gaugeLevel == null
}

/**
 * Saca los datos del texto reconocido en la foto del cuadro (OCR en el móvil). Pensado para el
 * ordenador de a bordo de VW (Passat B8 y parecidos) pero no depende del modelo: busca las unidades
 * y las palabras de cada dato. Las líneas llegan en el orden de lectura (arriba a abajo).
 */
object DashboardOcr {

    private val NUMBER = Regex("(?<![\\d.,:])\\d{1,3}(?:\\.\\d{3})+(?![\\d.,])|(?<![\\d.,:])\\d+(?:[.,]\\d+)?(?![\\d:])")
    private val PER100 = Regex("(\\d{1,2}[.,]\\d)\\s*(l|kg)\\s*/\\s*100\\s*km")
    private val RANGE_WORDS = Regex("\\b(autonomia|alcance|range|reichweite)\\b")
    private val CONSUMPTION_WORDS = Regex("\\b(consumo|verbrauch|consumption)\\b")
    private val TRIP_WORDS = Regex("\\b(trip|parcial)\\b")
    private val ODO_WORDS = Regex("\\b(km|odo|total)\\b")

    fun normalize(s: String): String = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")

    private fun toDouble(s: String) = s.replace(',', '.').toDoubleOrNull()
    private fun toInt(s: String) = s.replace(".", "").toIntOrNull()

    private data class Num(val line: Int, val text: String, val value: Double, val decimal: Boolean, val unitAfter: String)

    fun parse(lines: List<String>): DashboardReading {
        val n = lines.map { normalize(it).trim() }.filter { it.isNotEmpty() }

        // Consumo: "5,5 l/100km"; si no hay unidad, el número de la línea con "consumo" o la siguiente.
        var per100: Double? = null
        var inKg = false
        n.firstNotNullOfOrNull { PER100.find(it) }?.let { m ->
            per100 = toDouble(m.groupValues[1]); inKg = m.groupValues[2] == "kg"
        }

        val nums = n.flatMapIndexed { i, line ->
            NUMBER.findAll(line).mapNotNull { m ->
                val after = line.substring(m.range.last + 1).trimStart().take(6)
                // Hora (10:57), temperatura (2,0 °C) y marchas (D7) no son datos.
                if (after.startsWith("°") || after.startsWith("º") || after.startsWith(":")) return@mapNotNull null
                if (m.range.first > 0 && line[m.range.first - 1].isLetter()) return@mapNotNull null
                val decimal = Regex("^\\d+[.,]\\d{1,2}$").matches(m.value)
                val v = if (decimal) toDouble(m.value) else toInt(m.value)?.toDouble()
                v?.let { Num(i, m.value, it, decimal, after) }
            }.toList()
        }

        if (per100 == null) {
            val i = n.indexOfFirst { CONSUMPTION_WORDS.containsMatchIn(it) }
            if (i >= 0) per100 = nums.firstOrNull { it.line in i..i + 1 && it.decimal && it.value in 2.0..25.0 }?.value
        }

        // Autonomía: número con km en la línea de "autonomía" o la siguiente.
        val rangeLine = n.indexOfFirst { RANGE_WORDS.containsMatchIn(it) }
        val range = if (rangeLine >= 0) nums.firstOrNull { it.line in rangeLine..rangeLine + 1 && !it.decimal && it.value in 0.0..1500.0 }?.value?.toInt() else null

        // Cabecera "km  trip" y debajo "7252  4.8": el entero es el total y el decimal el parcial.
        val header = n.indexOfFirst { ODO_WORDS.containsMatchIn(it) && TRIP_WORDS.containsMatchIn(it) }
        var odo: Int? = null
        var trip: Double? = null
        if (header >= 0) {
            val below = nums.filter { it.line == header + 1 || it.line == header }
            odo = below.firstOrNull { !it.decimal && it.value >= 10 }?.value?.toInt()
            trip = below.firstOrNull { it.decimal }?.value
        }
        if (trip == null) {
            val t = n.indexOfFirst { TRIP_WORDS.containsMatchIn(it) }
            if (t >= 0) trip = nums.firstOrNull { it.line in t..t + 2 && it.decimal && it.value < 10_000 }?.value
        }
        if (odo == null) {
            // Sin cabecera: el entero más alto con "km" detrás o, si no, el más alto de la foto que no sea
            // de las esferas (la de velocidad llega a 280 y la autonomía ya está apartada).
            val ints = nums.filter { !it.decimal && it.value in 300.0..999_999.0 && it.value.toInt() != range }
            odo = (ints.filter { it.unitAfter.startsWith("km") }.maxByOrNull { it.value } ?: ints.maxByOrNull { it.value })?.value?.toInt()
        }

        return DashboardReading(
            odometerKm = odo,
            per100 = per100?.takeIf { it in 2.0..25.0 },
            per100InKg = inKg,
            rangeKm = range,
            tripKm = trip,
        )
    }
}

/** Qué cambia en la estimación del depósito al ajustar con una foto del cuadro. */
data class DashboardFix(
    /** Nivel del depósito (0..1) que pasa a ser el ancla de hoy, o null si no se puede saber. */
    val level: Double?,
    /** Litros que hay según el coche. */
    val liters: Double?,
    /** L/100 km del coche que se usarán para bajar el depósito y calcular la autonomía. */
    val per100: Double?,
)

object DashboardCalibration {
    /**
     * Con la aguja (si se indica) manda la aguja; si no, autonomía × consumo del coche da los litros.
     * El consumo en kg/100 km (gas) no sirve para litros y se descarta.
     */
    fun fix(r: DashboardReading, capacityL: Double, gaugeLevel: Double? = null): DashboardFix {
        val per100 = r.per100?.takeIf { !r.per100InKg }
        val liters = when {
            gaugeLevel != null -> gaugeLevel.coerceIn(0.0, 1.0) * capacityL
            r.rangeKm != null && per100 != null -> (r.rangeKm * per100 / 100).coerceIn(0.0, capacityL)
            else -> null
        }
        return DashboardFix(level = liters?.let { it / capacityL }, liters = liters, per100 = per100)
    }
}
