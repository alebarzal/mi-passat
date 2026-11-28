package com.mipassat.app.data.backup

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import com.mipassat.app.BuildConfig
import com.mipassat.app.data.local.AppDatabase
import com.mipassat.app.data.local.ExpenseEntity
import com.mipassat.app.data.local.MaintenanceEntity
import com.mipassat.app.data.local.MaintenanceIntervalEntity
import com.mipassat.app.data.local.OdometerEntity
import com.mipassat.app.data.local.RefuelEntity
import com.mipassat.app.data.settings.FuelType
import com.mipassat.app.data.settings.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Copia completa del garaje: todas las tablas, los ajustes del coche y las fotos de tickets. */
@Serializable
data class Backup(
    val format: Int = FORMAT,
    val app: String = BuildConfig.VERSION_NAME,
    val exportedAt: Long,
    val garageId: String,
    val settings: BackupSettings,
    val refuels: List<RefuelEntity>,
    val maintenance: List<MaintenanceEntity>,
    val intervals: List<MaintenanceIntervalEntity>,
    val expenses: List<ExpenseEntity>,
    val odometer: List<OdometerEntity>,
    val trips: List<com.mipassat.app.data.local.TripEntity> = emptyList(),
    val parking: List<com.mipassat.app.data.local.ParkingEntity> = emptyList(),
    val documents: List<com.mipassat.app.data.local.DocumentEntity> = emptyList(),
    /** Archivos de la guantera: nombre -> Base64. */
    val gloveboxFiles: Map<String, String> = emptyMap(),
    /** Fotos de tickets: nombre de archivo -> contenido en Base64. */
    val tickets: Map<String, String> = emptyMap(),
) {
    companion object { const val FORMAT = 1 }
}

@Serializable
data class BackupSettings(
    val plate: String,
    val fuelType: String,
    val tankCapacityL: Double,
    val fuelAnchorLevel: Double? = null,
    val fuelAnchorDate: Long? = null,
)

/** Resumen de una copia para enseñarlo antes de restaurar. */
data class BackupSummary(val exportedAt: Long, val app: String, val maintenance: Int, val refuels: Int, val expenses: Int, val tickets: Int)

/**
 * Exporta e importa el garaje en un JSON legible. Al restaurar se sustituye lo que hay en el móvil
 * por lo de la copia (en el garaje actual), incluidos los ajustes del coche y las fotos de tickets.
 */
@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val garage: com.mipassat.app.data.repository.GarageRepository,
) {
    private val ticketsDir get() = File(context.filesDir, "tickets")
    private val gloveboxDir get() = File(context.filesDir, "guantera")

    suspend fun create(): Backup = withContext(Dispatchers.IO) {
        val g = settings.ensureGarageId()
        val s = settings.settings.first()
        Backup(
            exportedAt = System.currentTimeMillis(),
            garageId = g,
            settings = BackupSettings(s.plate, s.fuelType.name, s.tankCapacityL, s.fuelAnchorLevel, s.fuelAnchorDate),
            // changedSince(-1) = todas las filas, también las borradas (así la copia es fiel).
            refuels = db.refuelDao().changedSince(g, -1),
            maintenance = db.maintenanceDao().changedSince(g, -1),
            intervals = db.maintenanceDao().observeIntervals(g).first(),
            expenses = db.expenseDao().changedSince(g, -1),
            odometer = db.odometerDao().changedSince(g, -1),
            trips = db.tripDao().changedSince(g, -1),
            parking = db.parkingDao().changedSince(g, -1),
            documents = db.documentDao().changedSince(g, -1),
            gloveboxFiles = gloveboxDir.listFiles().orEmpty().filter { it.isFile }
                .associate { it.name to Base64.encodeToString(it.readBytes(), Base64.NO_WRAP) },
            tickets = ticketsDir.listFiles().orEmpty().filter { it.isFile }
                .associate { it.name to Base64.encodeToString(it.readBytes(), Base64.NO_WRAP) },
        )
    }

    fun encode(b: Backup): String = json.encodeToString(Backup.serializer(), b)
    fun decode(text: String): Backup = json.decodeFromString(Backup.serializer(), text)

    fun summary(b: Backup) = BackupSummary(
        b.exportedAt, b.app, b.maintenance.count { !it.deleted }, b.refuels.count { !it.deleted },
        b.expenses.count { !it.deleted }, b.tickets.size,
    )

    suspend fun exportTo(uri: Uri) = withContext(Dispatchers.IO) {
        val text = encode(create())
        context.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { it.write(text) }
    }

    suspend fun read(uri: Uri): Backup = withContext(Dispatchers.IO) {
        decode(context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })
    }

    /** Sustituye los datos del móvil por los de la copia (pasados al garaje actual). */
    suspend fun restore(b: Backup) = withContext(Dispatchers.IO) {
        require(b.format <= Backup.FORMAT) { "La copia es de una versión más nueva de la app: actualiza primero." }
        val g = settings.ensureGarageId()
        val now = System.currentTimeMillis()
        db.withTransaction {
            // Lo que hay se marca como borrado (así se borra también en el servidor si hay
            // sincronización) y luego se escribe lo de la copia, que gana por ser más reciente.
            garage.softDeleteAll(g)
            // updatedAt = ahora: si hay sincronización, lo restaurado es lo más reciente y se sube.
            val now = now + 1   // por encima de las marcas de borrado de arriba
            db.refuelDao().upsertAll(b.refuels.map { it.copy(garageId = g, updatedAt = now) })
            db.maintenanceDao().upsertAll(b.maintenance.map { it.copy(garageId = g, updatedAt = now) })
            b.intervals.forEach { db.maintenanceDao().upsertInterval(it.copy(garageId = g, updatedAt = now)) }
            db.expenseDao().upsertAll(b.expenses.map { it.copy(garageId = g, updatedAt = now) })
            b.odometer.forEach { db.odometerDao().upsert(it.copy(garageId = g, updatedAt = now)) }
            db.tripDao().upsertAll(b.trips.map { it.copy(garageId = g, updatedAt = now) })
            db.parkingDao().upsertAll(b.parking.map { it.copy(garageId = g, updatedAt = now) })
            db.documentDao().upsertAll(b.documents.map { it.copy(garageId = g, updatedAt = now) })
        }
        settings.setPlate(b.settings.plate)
        runCatching { FuelType.valueOf(b.settings.fuelType) }.getOrNull()?.let { settings.setFuelType(it) }
        settings.setTankCapacity(b.settings.tankCapacityL)
        val level = b.settings.fuelAnchorLevel; val day = b.settings.fuelAnchorDate
        if (level != null && day != null) settings.setFuelAnchor(level, day) else settings.clearFuelAnchor()
        gloveboxDir.mkdirs()
        b.gloveboxFiles.forEach { (name, data) ->
            if (name.isNotBlank() && !name.contains('/') && !name.contains('\\') && name != "..") {
                File(gloveboxDir, name).writeBytes(Base64.decode(data, Base64.NO_WRAP))
            }
        }
        ticketsDir.mkdirs()
        ticketsDir.listFiles()?.forEach { it.delete() }
        b.tickets.forEach { (name, data) ->
            // Solo nombres simples: una copia manipulada no puede escribir fuera de la carpeta.
            if (name.isNotBlank() && !name.contains('/') && !name.contains('\\') && name != "..") {
                File(ticketsDir, name).writeBytes(Base64.decode(data, Base64.NO_WRAP))
            }
        }
    }

    /**
     * Copia automática en la carpeta elegida (Ajustes): un archivo por día, se guardan las [KEEP]
     * más recientes. Devuelve el nombre del archivo escrito.
     */
    suspend fun writeToFolder(tree: Uri): String = withContext(Dispatchers.IO) {
        val dir = DocumentFile.fromTreeUri(context, tree) ?: error("No se puede abrir la carpeta")
        val name = "$PREFIX${LocalDate.now()}.json"
        dir.findFile(name)?.delete()
        val file = dir.createFile("application/json", name) ?: error("No se puede escribir en la carpeta")
        val text = encode(create())
        context.contentResolver.openOutputStream(file.uri, "wt")!!.bufferedWriter().use { it.write(text) }
        dir.listFiles().filter { it.name?.startsWith(PREFIX) == true }.sortedByDescending { it.name }
            .drop(KEEP).forEach { it.delete() }
        file.name ?: name
    }

    companion object {
        const val PREFIX = "mi-passat-copia-"
        const val KEEP = 7
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
        fun fileName() = "mi-passat-${LocalDate.now()}.json"
    }
}
