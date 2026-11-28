package com.mipassat.app.data.prices

import android.content.Context
import com.mipassat.app.data.location.Locator
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.cos
import kotlin.math.sqrt

/** Combustibles que publica el Ministerio y que interesan para un coche. */
enum class Fuel(val label: String) {
    DIESEL("Gasóleo A"), DIESEL_PREMIUM("Gasóleo Premium"), G95("Gasolina 95"), G95_PREMIUM("Gasolina 95 Premium"),
    G98("Gasolina 98"), GLP("GLP"), ADBLUE("AdBlue"),
}

/** Gasolinera con sus precios. */
data class Station(
    val id: String,
    val brand: String,
    val address: String,
    val town: String,
    val schedule: String,
    val lat: Double,
    val lng: Double,
    val prices: Map<Fuel, Double>,
) {
    val diesel get() = prices[Fuel.DIESEL]
    val gasoline95 get() = prices[Fuel.G95]
}

/** Fila tal cual la da la API del Ministerio (precios y coordenadas con coma decimal). */
@Serializable
private data class ApiStation(
    @SerialName("IDEESS") val id: String = "",
    @SerialName("Rótulo") val brand: String = "",
    @SerialName("Dirección") val address: String = "",
    @SerialName("Localidad") val town: String = "",
    @SerialName("Horario") val schedule: String = "",
    @SerialName("Latitud") val lat: String = "",
    @SerialName("Longitud (WGS84)") val lng: String = "",
    @SerialName("Precio Gasoleo A") val diesel: String = "",
    @SerialName("Precio Gasolina 95 E5") val gasoline95: String = "",
    @SerialName("Precio Gasoleo Premium") val dieselPremium: String = "",
    @SerialName("Precio Gasolina 95 E5 Premium") val g95Premium: String = "",
    @SerialName("Precio Gasolina 98 E5") val g98: String = "",
    @SerialName("Precio Gases licuados del petróleo") val glp: String = "",
    @SerialName("Precio Adblue") val adblue: String = "",
)

@Serializable
private data class ApiResponse(
    @SerialName("Fecha") val date: String = "",
    @SerialName("ListaEESSPrecio") val stations: List<ApiStation> = emptyList(),
)

/**
 * Precios oficiales de las gasolineras (Ministerio para la Transición Ecológica, datos abiertos,
 * se actualizan cada media hora). Se descargan solo las provincias más cercanas y se guardan una
 * hora en caché.
 */
@Singleton
class FuelPrices @Inject constructor(@ApplicationContext private val context: Context) {

    /** Gasolineras a menos de [radiusKm] de la posición, con su distancia en km. */
    suspend fun near(lat: Double, lng: Double, radiusKm: Double): List<Pair<Station, Double>> = coroutineScope {
        val provinces = nearestProvinces(lat, lng, 3)
        val all = provinces.map { async(Dispatchers.IO) { province(it) } }.awaitAll().flatten().distinctBy { it.id }
        all.map { it to Locator.distanceM(lat, lng, it.lat, it.lng) / 1000.0 }.filter { it.second <= radiusKm }
    }

    /** Una gasolinera concreta (la favorita) buscándola en las provincias de su zona. */
    suspend fun station(id: String, lat: Double, lng: Double): Station? = coroutineScope {
        nearestProvinces(lat, lng, 2).map { async(Dispatchers.IO) { province(it) } }.awaitAll().flatten().firstOrNull { it.id == id }
    }

    private suspend fun province(id: String): List<Station> = withContext(Dispatchers.IO) {
        val cache = File(context.cacheDir, "precios-$id.json")
        val text = if (cache.exists() && System.currentTimeMillis() - cache.lastModified() < CACHE_MS) cache.readText() else {
            runCatching { download(id) }.onSuccess { cache.writeText(it) }
                .getOrElse { e -> if (cache.exists()) cache.readText() else throw e }   // sin red: lo último que hubiera
        }
        parse(text)
    }

    private fun download(id: String): String {
        val conn = URL("$BASE/FiltroProvincia/$id").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 45_000
            conn.setRequestProperty("Accept", "application/json")
            check(conn.responseCode == 200) { "El servicio de precios respondió ${conn.responseCode}" }
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val BASE = "https://sedeaplicaciones.minetur.gob.es/ServiciosRESTCarburantes/PreciosCarburantes/EstacionesTerrestres"
        private const val CACHE_MS = 60 * 60 * 1000L
        private val json = Json { ignoreUnknownKeys = true }

        private fun num(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it != 0.0 }

        fun parse(text: String): List<Station> = json.decodeFromString(ApiResponse.serializer(), text).stations.mapNotNull { a ->
            val lat = num(a.lat) ?: return@mapNotNull null
            val lng = num(a.lng) ?: return@mapNotNull null
            val prices = listOf(
                Fuel.DIESEL to a.diesel, Fuel.DIESEL_PREMIUM to a.dieselPremium, Fuel.G95 to a.gasoline95,
                Fuel.G95_PREMIUM to a.g95Premium, Fuel.G98 to a.g98, Fuel.GLP to a.glp, Fuel.ADBLUE to a.adblue,
            ).mapNotNull { (f, v) -> num(v)?.let { f to it } }.toMap()
            Station(a.id, a.brand.trim(), a.address.trim(), a.town.trim(), a.schedule.trim(), lat, lng, prices)
        }

        /** Capitales de provincia (código INE): sirven para saber qué provincias descargar. */
        private val CAPITALS = mapOf(
            "01" to (42.85 to -2.67), "02" to (38.99 to -1.86), "03" to (38.35 to -0.48), "04" to (36.84 to -2.46),
            "05" to (40.66 to -4.70), "06" to (38.88 to -6.97), "07" to (39.57 to 2.65), "08" to (41.39 to 2.17),
            "09" to (42.34 to -3.70), "10" to (39.47 to -6.37), "11" to (36.53 to -6.29), "12" to (39.99 to -0.05),
            "13" to (38.98 to -3.93), "14" to (37.89 to -4.78), "15" to (43.36 to -8.41), "16" to (40.07 to -2.14),
            "17" to (41.98 to 2.82), "18" to (37.18 to -3.60), "19" to (40.63 to -3.17), "20" to (43.32 to -1.98),
            "21" to (37.26 to -6.95), "22" to (42.14 to -0.41), "23" to (37.78 to -3.79), "24" to (42.60 to -5.57),
            "25" to (41.62 to 0.62), "26" to (42.47 to -2.45), "27" to (43.01 to -7.56), "28" to (40.42 to -3.70),
            "29" to (36.72 to -4.42), "30" to (37.99 to -1.13), "31" to (42.81 to -1.64), "32" to (42.34 to -7.86),
            "33" to (43.36 to -5.85), "34" to (42.01 to -4.53), "35" to (28.12 to -15.43), "36" to (42.43 to -8.64),
            "37" to (40.97 to -5.66), "38" to (28.46 to -16.25), "39" to (43.46 to -3.81), "40" to (40.95 to -4.12),
            "41" to (37.39 to -5.98), "42" to (41.76 to -2.46), "43" to (41.12 to 1.25), "44" to (40.34 to -1.11),
            "45" to (39.86 to -4.02), "46" to (39.47 to -0.38), "47" to (41.65 to -4.72), "48" to (43.26 to -2.93),
            "49" to (41.50 to -5.75), "50" to (41.65 to -0.89), "51" to (35.89 to -5.32), "52" to (35.29 to -2.94),
        )

        /** Las [n] provincias con la capital más cerca (aproximación plana, de sobra para elegir). */
        fun nearestProvinces(lat: Double, lng: Double, n: Int): List<String> = CAPITALS.entries.sortedBy { (_, c) ->
            val dx = (c.second - lng) * cos(Math.toRadians(lat)); val dy = c.first - lat
            sqrt(dx * dx + dy * dy)
        }.take(n).map { it.key }
    }
}
