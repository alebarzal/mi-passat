package com.mipassat.app.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "ajustes")

enum class FuelType(val label: String) { DIESEL("Diésel"), GASOLINA("Gasolina") }

/** Ajustes del coche y de la app. */
data class CarSettings(
    val garageId: String,
    val plate: String,
    val fuelType: FuelType,
    val tankCapacityL: Double,
    /** Nivel del depósito indicado a mano (0..1) y día de esa lectura: ancla de la estimación. */
    val fuelAnchorLevel: Double?,
    val fuelAnchorDate: Long?,
    val lastSeenVersionCode: Long,
    val obdEnabled: Boolean,
    /** Carpeta (árbol SAF) de la copia automática diaria, o null si está desactivada. */
    val backupFolder: String? = null,
    /** Última copia automática correcta (epoch ms). */
    val lastBackupAt: Long? = null,
    /** Detectar pagos del coche en las notificaciones del banco (si Android da el permiso). */
    val bankAlerts: Boolean = true,
    /** Proyecto de Supabase (puesto en Ajustes; si no, el de local.properties al compilar). */
    val supabaseUrl: String = "",
    val supabaseKey: String = "",
    val lastSyncAt: Long? = null,
    val lastSyncError: String? = null,
    /** Bluetooth del coche (dirección MAC y nombre) para detectar viajes y aparcar solo. */
    val carBtAddress: String? = null,
    val carBtName: String? = null,
    /** Adaptador OBD2 ELM327 emparejado. */
    val obdAddress: String? = null,
    val obdName: String? = null,
    /** Gasolinera favorita (para el histórico de precios y el aviso de bajada). */
    val favStationId: String? = null,
    val favStationName: String? = null,
    val favStationLat: Double? = null,
    val favStationLng: Double? = null,
    /** Combustible elegido en Gasolineras ([com.mipassat.app.data.prices.Fuel]); null = el del coche. */
    val stationsFuel: String? = null,
    /** Consumo medio que marca el coche (leído de una foto del cuadro) y día de la foto. */
    val dashboardPer100: Double? = null,
    val dashboardDate: Long? = null,
) {
    /** L/100 km de partida: el del cuadro si se ha leído; si no, uno típico del combustible. */
    val defaultLitersPer100: Double get() = dashboardPer100 ?: if (fuelType == FuelType.DIESEL) 5.6 else 7.2
}

@Singleton
class SettingsRepository @Inject constructor(@ApplicationContext private val context: Context) {

    private object Keys {
        val garageId = stringPreferencesKey("garage_id")
        val plate = stringPreferencesKey("plate")
        val fuelType = stringPreferencesKey("fuel_type")
        val tankCapacity = doublePreferencesKey("tank_capacity_l")
        val fuelAnchorLevel = doublePreferencesKey("fuel_anchor_level")
        val fuelAnchorDate = longPreferencesKey("fuel_anchor_date")
        val lastSeenVersion = longPreferencesKey("last_seen_version_code")
        val obdEnabled = booleanPreferencesKey("obd_enabled")
        // v2: en la 0.2.6 no se cargaban si ya había km puestos; así se ofrecen otra vez.
        val demoOffered = booleanPreferencesKey("demo_offered_v2")
        val backupFolder = stringPreferencesKey("backup_folder")
        val lastBackupAt = longPreferencesKey("last_backup_at")
        val bankAlerts = booleanPreferencesKey("bank_alerts")
        val supabaseUrl = stringPreferencesKey("supabase_url")
        val supabaseKey = stringPreferencesKey("supabase_key")
        val lastSyncAt = longPreferencesKey("last_sync_at")
        val lastSyncError = stringPreferencesKey("last_sync_error")
        val carBtAddress = stringPreferencesKey("car_bt_address")
        val carBtName = stringPreferencesKey("car_bt_name")
        val obdAddress = stringPreferencesKey("obd_address")
        val obdName = stringPreferencesKey("obd_name")
        val favStationId = stringPreferencesKey("fav_station_id")
        val favStationName = stringPreferencesKey("fav_station_name")
        val favStationLat = doublePreferencesKey("fav_station_lat")
        val favStationLng = doublePreferencesKey("fav_station_lng")
        val stationsFuel = stringPreferencesKey("stations_fuel")
        val dashboardPer100 = doublePreferencesKey("dashboard_per100")
        val dashboardDate = longPreferencesKey("dashboard_date")
    }

    /**
     * true solo la primera vez que se llama: sirve para cargar los datos de ejemplo una única vez
     * (si después se borra todo, no vuelven a aparecer solos).
     */
    suspend fun consumeDemoOffer(): Boolean {
        if (context.dataStore.data.first()[Keys.demoOffered] == true) return false
        context.dataStore.edit { it[Keys.demoOffered] = true }
        return true
    }

    val settings: Flow<CarSettings> = context.dataStore.data.map { p ->
        CarSettings(
            garageId = p[Keys.garageId] ?: "",
            plate = p[Keys.plate] ?: DEFAULT_PLATE,
            fuelType = p[Keys.fuelType]?.let { runCatching { FuelType.valueOf(it) }.getOrNull() } ?: FuelType.DIESEL,
            tankCapacityL = p[Keys.tankCapacity] ?: DEFAULT_TANK_L,
            fuelAnchorLevel = p[Keys.fuelAnchorLevel],
            fuelAnchorDate = p[Keys.fuelAnchorDate],
            lastSeenVersionCode = p[Keys.lastSeenVersion] ?: 0L,
            obdEnabled = p[Keys.obdEnabled] ?: false,
            backupFolder = p[Keys.backupFolder],
            lastBackupAt = p[Keys.lastBackupAt],
            bankAlerts = p[Keys.bankAlerts] ?: true,
            supabaseUrl = p[Keys.supabaseUrl] ?: com.mipassat.app.BuildConfig.SUPABASE_URL,
            supabaseKey = p[Keys.supabaseKey] ?: com.mipassat.app.BuildConfig.SUPABASE_ANON_KEY,
            lastSyncAt = p[Keys.lastSyncAt],
            lastSyncError = p[Keys.lastSyncError],
            carBtAddress = p[Keys.carBtAddress],
            carBtName = p[Keys.carBtName],
            obdAddress = p[Keys.obdAddress],
            obdName = p[Keys.obdName],
            favStationId = p[Keys.favStationId],
            favStationName = p[Keys.favStationName],
            favStationLat = p[Keys.favStationLat],
            favStationLng = p[Keys.favStationLng],
            stationsFuel = p[Keys.stationsFuel],
            dashboardPer100 = p[Keys.dashboardPer100],
            dashboardDate = p[Keys.dashboardDate],
        )
    }

    /** Devuelve el identificador de garaje, creándolo en el primer arranque. */
    suspend fun ensureGarageId(): String {
        val current = context.dataStore.data.first()[Keys.garageId]
        if (!current.isNullOrBlank()) return current
        val id = UUID.randomUUID().toString()
        context.dataStore.edit { it[Keys.garageId] = id }
        return id
    }

    /** Cambia de garaje (al introducir el código que comparte la pareja). */
    suspend fun setGarageId(id: String) = context.dataStore.edit { it[Keys.garageId] = id }

    suspend fun setFuelType(type: FuelType) = context.dataStore.edit { it[Keys.fuelType] = type.name }
    suspend fun setTankCapacity(liters: Double) = context.dataStore.edit { it[Keys.tankCapacity] = liters }
    suspend fun setPlate(plate: String) = context.dataStore.edit { it[Keys.plate] = plate }

    suspend fun setFuelAnchor(level: Double, epochDay: Long) = context.dataStore.edit {
        it[Keys.fuelAnchorLevel] = level.coerceIn(0.0, 1.0)
        it[Keys.fuelAnchorDate] = epochDay
    }

    /** Olvida el nivel del depósito indicado a mano (al borrar todos los datos). */
    suspend fun clearFuelAnchor() = context.dataStore.edit {
        it.remove(Keys.fuelAnchorLevel)
        it.remove(Keys.fuelAnchorDate)
        it.remove(Keys.dashboardPer100)
        it.remove(Keys.dashboardDate)
    }

    /** Consumo medio leído en la foto del cuadro. */
    suspend fun setDashboardPer100(per100: Double, epochDay: Long) = context.dataStore.edit {
        it[Keys.dashboardPer100] = per100
        it[Keys.dashboardDate] = epochDay
    }

    suspend fun setLastSeenVersion(code: Long) = context.dataStore.edit { it[Keys.lastSeenVersion] = code }
    suspend fun setObdEnabled(enabled: Boolean) = context.dataStore.edit { it[Keys.obdEnabled] = enabled }
    suspend fun setBackupFolder(uri: String?) = context.dataStore.edit { if (uri == null) it.remove(Keys.backupFolder) else it[Keys.backupFolder] = uri }
    suspend fun setSupabase(url: String, key: String) = context.dataStore.edit {
        it[Keys.supabaseUrl] = url.trim().trimEnd('/')
        it[Keys.supabaseKey] = key.trim()
    }
    suspend fun setSyncResult(ok: Boolean, error: String?) = context.dataStore.edit {
        if (ok) { it[Keys.lastSyncAt] = System.currentTimeMillis(); it.remove(Keys.lastSyncError) }
        else if (error != null) it[Keys.lastSyncError] = error
    }
    /** Marcas internas de la sincronización (última bajada por tabla, última subida). */
    suspend fun syncMark(name: String): Long = context.dataStore.data.first()[longPreferencesKey("sync_$name")] ?: 0L
    suspend fun setSyncMark(name: String, value: Long) = context.dataStore.edit { it[longPreferencesKey("sync_$name")] = value }
    suspend fun clearSyncMarks() = context.dataStore.edit { p ->
        p.asMap().keys.filter { it.name.startsWith("sync_") }.forEach { p.remove(it) }
    }
    suspend fun setCarBluetooth(address: String?, name: String?) = context.dataStore.edit {
        if (address == null) { it.remove(Keys.carBtAddress); it.remove(Keys.carBtName) }
        else { it[Keys.carBtAddress] = address; if (name != null) it[Keys.carBtName] = name }
    }
    suspend fun setObdAdapter(address: String, name: String) = context.dataStore.edit { it[Keys.obdAddress] = address; it[Keys.obdName] = name }
    suspend fun setFavStation(id: String?, name: String?, lat: Double?, lng: Double?) = context.dataStore.edit {
        if (id == null || name == null || lat == null || lng == null) {
            it.remove(Keys.favStationId); it.remove(Keys.favStationName); it.remove(Keys.favStationLat); it.remove(Keys.favStationLng)
        } else { it[Keys.favStationId] = id; it[Keys.favStationName] = name; it[Keys.favStationLat] = lat; it[Keys.favStationLng] = lng }
    }
    suspend fun setStationsFuel(fuel: String) = context.dataStore.edit { it[Keys.stationsFuel] = fuel }
    suspend fun setBankAlerts(on: Boolean) = context.dataStore.edit { it[Keys.bankAlerts] = on }
    suspend fun setLastBackupAt(ms: Long) = context.dataStore.edit { it[Keys.lastBackupAt] = ms }

    companion object {
        const val DEFAULT_PLATE = "1829 JHP"
        /** El prompt pide 70 L por defecto (el depósito del B8 es de 66 L; se puede cambiar en Ajustes). */
        const val DEFAULT_TANK_L = 70.0
    }
}
