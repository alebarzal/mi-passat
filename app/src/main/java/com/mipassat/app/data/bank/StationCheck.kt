package com.mipassat.app.data.bank

import android.content.Context
import com.mipassat.app.data.location.Locator
import com.mipassat.app.data.prices.FuelPrices
import com.mipassat.app.data.prices.Station
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Qué dice el GPS en el momento del pago. */
sealed interface AtStation {
    /** Estás en (o junto a) esta gasolinera. */
    data class Yes(val station: Station, val distanceM: Double) : AtStation
    /** Hay un fijo bueno y no hay ninguna gasolinera cerca: el pago no es un repostaje. */
    data object No : AtStation
    /** Sin permiso, sin señal, fijo malo o sin lista de gasolineras: no se sabe. */
    data object Unknown : AtStation
}

/**
 * Comprueba con el GPS si el pago que acaba de avisar el banco se ha hecho en una gasolinera,
 * usando la lista de gasolineras del Ministerio (la misma que la pantalla de precios, con caché
 * de una hora). Todo en el móvil.
 */
@Singleton
class StationCheck @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prices: FuelPrices,
) {
    suspend fun check(): AtStation {
        val loc = runCatching { Locator.current(context, timeoutMs = 15_000) }.getOrNull() ?: return AtStation.Unknown
        val accuracy = if (loc.hasAccuracy()) loc.accuracy.toDouble() else null
        val near = withTimeoutOrNull(30_000) {
            runCatching { prices.near(loc.latitude, loc.longitude, SEARCH_KM) }.getOrNull()
        } ?: return AtStation.Unknown
        val closest = near.minByOrNull { it.second }
        return verdict(closest?.first, closest?.second?.times(1000), accuracy)
    }

    companion object {
        private const val SEARCH_KM = 2.0
        /** Margen por las coordenadas del Ministerio y por moverse un poco hasta que llega el aviso. */
        const val BASE_RADIUS_M = 250.0
        /** Con un fijo peor que esto no se descarta nada (dentro de un edificio, solo red...). */
        const val MAX_ACCURACY_M = 400.0

        /** Decisión a partir de la gasolinera más cercana ([distanceM] en metros) y la precisión del fijo. */
        fun verdict(closest: Station?, distanceM: Double?, accuracyM: Double?): AtStation {
            val acc = accuracyM ?: MAX_ACCURACY_M
            if (closest != null && distanceM != null && distanceM <= BASE_RADIUS_M + acc.coerceAtMost(MAX_ACCURACY_M)) {
                return AtStation.Yes(closest, distanceM)
            }
            return if (acc <= MAX_ACCURACY_M) AtStation.No else AtStation.Unknown
        }
    }
}
