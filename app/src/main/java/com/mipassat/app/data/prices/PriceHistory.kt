package com.mipassat.app.data.prices

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Precio de un día: el de la gasolinera favorita y el mínimo y la media de la zona buscada. */
@Serializable
data class DayPrice(val day: Long, val favorite: Double? = null, val areaMin: Double? = null, val areaAvg: Double? = null)

@Serializable
private data class HistoryFile(
    /** Combustible -> días (epochDay) ordenados. */
    val byFuel: Map<String, List<DayPrice>> = emptyMap(),
    /** Último precio de la favorita del que se avisó (para no repetir). */
    val lastAlerted: Map<String, Double> = emptyMap(),
)

/**
 * Histórico de precios guardado en el móvil (un año como mucho): se apunta un punto al día cada vez
 * que se buscan gasolineras y en la comprobación diaria de la favorita.
 */
@Singleton
class PriceHistory @Inject constructor(@ApplicationContext private val context: Context) {
    private val file get() = File(context.filesDir, "historial-precios.json")
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun read(): HistoryFile = runCatching { json.decodeFromString(HistoryFile.serializer(), file.readText()) }.getOrDefault(HistoryFile())
    private fun write(h: HistoryFile) = file.writeText(json.encodeToString(HistoryFile.serializer(), h))

    suspend fun days(fuel: Fuel): List<DayPrice> = withContext(Dispatchers.IO) { mutex.withLock { read().byFuel[fuel.name].orEmpty() } }

    /** Apunta (o completa) el punto de hoy. */
    suspend fun record(fuel: Fuel, favorite: Double? = null, areaMin: Double? = null, areaAvg: Double? = null) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val h = read()
            val today = LocalDate.now().toEpochDay()
            val list = h.byFuel[fuel.name].orEmpty().toMutableList()
            val i = list.indexOfFirst { it.day == today }
            val old = if (i >= 0) list[i] else DayPrice(today)
            val new = old.copy(favorite = favorite ?: old.favorite, areaMin = areaMin ?: old.areaMin, areaAvg = areaAvg ?: old.areaAvg)
            if (i >= 0) list[i] = new else list += new
            write(h.copy(byFuel = h.byFuel + (fuel.name to list.filter { it.day > today - 366 }.sortedBy { it.day })))
        }
    }

    suspend fun lastAlerted(fuel: Fuel): Double? = withContext(Dispatchers.IO) { mutex.withLock { read().lastAlerted[fuel.name] } }
    suspend fun setLastAlerted(fuel: Fuel, price: Double) = withContext(Dispatchers.IO) {
        mutex.withLock { val h = read(); write(h.copy(lastAlerted = h.lastAlerted + (fuel.name to price))) }
    }
}
