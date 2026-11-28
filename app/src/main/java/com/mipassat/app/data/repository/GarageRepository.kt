package com.mipassat.app.data.repository

import com.mipassat.app.data.local.AppDatabase
import com.mipassat.app.data.local.ExpenseEntity
import com.mipassat.app.data.local.MaintenanceEntity
import com.mipassat.app.data.local.MaintenanceIntervalEntity
import com.mipassat.app.data.local.OdometerEntity
import com.mipassat.app.data.local.RefuelEntity
import com.mipassat.app.data.settings.CarSettings
import com.mipassat.app.data.settings.SettingsRepository
import androidx.room.withTransaction
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Todo lo que hay guardado del coche, ya filtrado por el garaje activo. */
data class GarageData(
    val settings: CarSettings,
    val refuels: List<RefuelEntity>,
    val maintenance: List<MaintenanceEntity>,
    val intervals: List<MaintenanceIntervalEntity>,
    val expenses: List<ExpenseEntity>,
    val odometer: List<OdometerEntity>,
) {
    /** Km actuales: la lectura más alta entre cuentakilómetros, repostajes y mantenimientos. */
    val currentKm: Int?
        get() = listOfNotNull(
            odometer.maxOfOrNull { it.km },
            refuels.mapNotNull { it.odometerKm }.maxOrNull(),
            maintenance.mapNotNull { it.odometerKm }.maxOrNull(),
        ).maxOrNull()
}

/**
 * Repositorio único del garaje. La fuente de verdad en el móvil es Room;
 * la sincronización con Supabase (SyncWorker) escribe aquí y sube lo cambiado.
 */
@Singleton
class GarageRepository @Inject constructor(
    private val db: AppDatabase,
    private val settingsRepository: SettingsRepository,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    val data: Flow<GarageData> = settingsRepository.settings
        .filter { it.garageId.isNotBlank() }
        .distinctUntilChanged()
        .flatMapLatest { s ->
            val g = s.garageId
            combine(
                db.refuelDao().observe(g),
                db.maintenanceDao().observe(g),
                db.maintenanceDao().observeIntervals(g),
                db.expenseDao().observe(g),
                db.odometerDao().observe(g),
            ) { r, m, i, e, o -> GarageData(s, r, m, i, e, o) }
        }

    val currentKm: Flow<Int?> = data.map { it.currentKm }.distinctUntilChanged()

    private suspend fun garage() = settingsRepository.ensureGarageId()
    private fun now() = System.currentTimeMillis()
    private fun newId() = UUID.randomUUID().toString()

    suspend fun setOdometer(km: Int, date: LocalDate = LocalDate.now()) {
        db.odometerDao().upsert(OdometerEntity(newId(), garage(), date.toEpochDay(), km, "MANUAL", now()))
    }

    suspend fun saveRefuel(item: RefuelEntity) = db.refuelDao().upsert(item.copy(
        id = item.id.ifBlank { newId() }, garageId = garage(), updatedAt = now()))

    suspend fun deleteRefuel(id: String) = db.refuelDao().markDeleted(id, now())

    suspend fun saveMaintenance(item: MaintenanceEntity) = db.maintenanceDao().upsert(item.copy(
        id = item.id.ifBlank { newId() }, garageId = garage(), updatedAt = now()))

    suspend fun deleteMaintenance(id: String) = db.maintenanceDao().markDeleted(id, now())

    suspend fun saveInterval(type: String, km: Int?, months: Int?) = db.maintenanceDao().upsertInterval(
        MaintenanceIntervalEntity(garage(), type, km, months, now()))

    suspend fun saveExpense(item: ExpenseEntity) = db.expenseDao().upsert(item.copy(
        id = item.id.ifBlank { newId() }, garageId = garage(), updatedAt = now()))

    suspend fun deleteExpense(id: String) = db.expenseDao().markDeleted(id, now())

    /**
     * ¿Está el garaje sin historial (ni mantenimientos ni repostajes)? Los km o el nivel del
     * depósito puestos a mano no cuentan: con solo eso la app sigue "vacía".
     */
    suspend fun isEmpty(): Boolean {
        val d = data.first()
        return d.maintenance.isEmpty() && d.refuels.isEmpty()
    }

    /**
     * Pone todo a cero: borra mantenimientos, intervalos, repostajes, gastos, km y el nivel del
     * depósito de este garaje, y las fotos de tickets guardadas en el móvil. No se puede deshacer.
     * (Borrado real: la sincronización con Supabase todavía no existe; cuando llegue, habrá que
     * borrar también en el servidor.)
     */
    suspend fun resetAll(ticketsDir: File? = null) {
        val g = garage()
        db.withTransaction {
            db.maintenanceDao().deleteAll(g)
            db.maintenanceDao().deleteAllIntervals(g)
            db.refuelDao().deleteAll(g)
            db.expenseDao().deleteAll(g)
            db.odometerDao().deleteAll(g)
        }
        settingsRepository.clearFuelAnchor()
        ticketsDir?.listFiles()?.forEach { it.delete() }
    }

    /** Sustituye todo por los datos de ejemplo de [DemoData]. */
    suspend fun loadDemo(ticketsDir: File? = null) {
        resetAll(ticketsDir)
        val g = garage()
        val demo = DemoData.build(g, LocalDate.now(), now())
        db.withTransaction {
            db.maintenanceDao().upsertAll(demo.maintenance)
            db.refuelDao().upsertAll(demo.refuels)
            demo.expenses.forEach { db.expenseDao().upsert(it) }
            demo.odometer.forEach { db.odometerDao().upsert(it) }
        }
    }
}
