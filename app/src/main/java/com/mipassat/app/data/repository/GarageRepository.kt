package com.mipassat.app.data.repository

import com.mipassat.app.data.bank.BankKind
import com.mipassat.app.data.bank.BankMove
import com.mipassat.app.data.local.AppDatabase
import com.mipassat.app.data.local.ExpenseEntity
import com.mipassat.app.data.local.MaintenanceEntity
import com.mipassat.app.data.local.MaintenanceIntervalEntity
import com.mipassat.app.data.local.OdometerEntity
import com.mipassat.app.data.local.ParkingEntity
import com.mipassat.app.data.local.DocumentEntity
import com.mipassat.app.data.local.TripEntity
import com.mipassat.app.data.local.RefuelEntity
import com.mipassat.app.data.settings.CarSettings
import com.mipassat.app.data.settings.SettingsRepository
import com.mipassat.app.domain.Preauthorization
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
import kotlin.math.roundToInt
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
    /** Viajes (Bluetooth + GPS o modo viaje): el modelo de combustible baja el depósito con sus km. */
    val trips: List<TripEntity> = emptyList(),
) {
    /** Km por día de los viajes terminados, para [com.mipassat.app.domain.FuelModel]. */
    val drives get() = com.mipassat.app.domain.FuelModel.driveDays(trips)

    /** Km actuales: la lectura más alta entre cuentakilómetros, repostajes y mantenimientos. */
    val currentKm: Int?
        get() = listOfNotNull(
            odometer.maxOfOrNull { it.km },
            refuels.mapNotNull { it.odometerKm }.maxOrNull(),
            maintenance.mapNotNull { it.odometerKm }.maxOrNull(),
        ).maxOrNull()
}

/** Cómo ha quedado un repostaje al poner los litros; [settlement] null = el importe sigue sin cuadrar. */
data class RefuelCompletion(val refuel: RefuelEntity, val settlement: Preauthorization.Settlement?, val charged: Double)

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
                combine(
                    db.refuelDao().observe(g),
                    db.maintenanceDao().observe(g),
                    db.maintenanceDao().observeIntervals(g),
                    db.expenseDao().observe(g),
                    db.odometerDao().observe(g),
                ) { r, m, i, e, o -> GarageData(s, r, m, i, e, o) },
                db.tripDao().observe(g),
            ) { d, t -> d.copy(trips = t) }
        }

    val currentKm: Flow<Int?> = data.map { it.currentKm }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    val trips: Flow<List<TripEntity>> = settingsRepository.settings.map { it.garageId }.filter { it.isNotBlank() }
        .distinctUntilChanged().flatMapLatest { db.tripDao().observe(it) }

    /** Último aparcamiento guardado, o null. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val parking: Flow<ParkingEntity?> = settingsRepository.settings.map { it.garageId }.filter { it.isNotBlank() }
        .distinctUntilChanged().flatMapLatest { g -> db.parkingDao().observe(g).map { it.firstOrNull() } }

    suspend fun saveParking(lat: Double, lng: Double, accuracy: Double?, source: String, note: String? = null, at: Long = now()): String {
        val id = newId()
        db.parkingDao().upsert(ParkingEntity(id, garage(), at, lat, lng, accuracy, note, source, now()))
        return id
    }

    suspend fun updateParkingNote(p: ParkingEntity, note: String?) = db.parkingDao().upsert(p.copy(note = note, updatedAt = now()))
    suspend fun deleteParking(id: String) = db.parkingDao().markDeleted(id, now())

    @OptIn(ExperimentalCoroutinesApi::class)
    val documents: Flow<List<DocumentEntity>> = settingsRepository.settings.map { it.garageId }.filter { it.isNotBlank() }
        .distinctUntilChanged().flatMapLatest { db.documentDao().observe(it) }

    suspend fun saveDocument(d: DocumentEntity) = db.documentDao().upsert(d.copy(id = d.id.ifBlank { newId() }, garageId = garage(), updatedAt = now()))
    suspend fun deleteDocument(id: String) = db.documentDao().markDeleted(id, now())

    suspend fun saveTrip(t: TripEntity) = db.tripDao().upsert(t.copy(id = t.id.ifBlank { newId() }, garageId = garage(), updatedAt = now()))
    suspend fun deleteTrip(id: String) = db.tripDao().markDeleted(id, now())
    suspend fun openBluetoothTrip(): TripEntity? = db.tripDao().openBluetoothTrip(garage())

    /** Suma km al cuentakilómetros (al terminar un viaje medido con GPS). Sin km de partida no hace nada. */
    suspend fun addKm(km: Double, source: String = "TRIP") {
        val current = data.first().currentKm ?: return
        db.odometerDao().upsert(OdometerEntity(newId(), garage(), LocalDate.now().toEpochDay(), current + km.roundToInt(), source, now()))
    }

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

    suspend fun refuel(id: String): RefuelEntity? = db.refuelDao().byId(id)

    /** ¿Ya hay un repostaje o gasto de ese día con ese importe? (para no duplicar avisos y extractos). */
    suspend fun alreadyRecorded(m: BankMove): Boolean {
        val d = data.first()
        val day = (m.date ?: LocalDate.now()).toEpochDay()
        fun same(date: Long, total: Double) = kotlin.math.abs(date - day) <= 1 && kotlin.math.abs(total - m.amount) < 0.01
        return if (m.kind == BankKind.FUEL) d.refuels.any { same(it.date, it.total) } else d.expenses.any { same(it.date, it.amount) }
    }

    /**
     * Guarda un pago detectado por el banco: combustible como repostaje con los litros pendientes,
     * parking y peajes como gasto. Devuelve el id creado o null si ya estaba.
     */
    suspend fun recordBankMove(m: BankMove, source: String): String? {
        if (alreadyRecorded(m)) return null
        val id = newId()
        val date = (m.date ?: LocalDate.now()).toEpochDay()
        if (m.kind == BankKind.FUEL) {
            db.refuelDao().upsert(RefuelEntity(
                id = id, garageId = garage(), date = date, liters = null, pricePerLiter = null, total = m.amount,
                station = m.merchant, odometerKm = null, fullTank = false, pending = true, source = source, updatedAt = now(),
            ))
        } else {
            db.expenseDao().upsert(ExpenseEntity(
                id = id, garageId = garage(), category = if (m.kind == BankKind.TOLL) "PEAJE" else "PARKING", date = date,
                amount = m.amount, place = m.merchant, notes = null, source = source, updatedAt = now(),
            ))
        }
        return id
    }

    /**
     * Completa un repostaje pendiente con los litros (contestando a la notificación o en la app).
     * Si el cargo era una preautorización (Low Cost y otras automáticas retienen 100 € y luego
     * cobran lo echado), usa los euros escritos ([paid]) o estima el total con tu último €/L
     * (o [fallbackPrice], el del histórico de precios). Si no hay forma de saberlo, lo deja
     * pendiente para que pongas el importe en la app. Devuelve cómo ha quedado, o null si no existe.
     */
    suspend fun completeRefuel(
        id: String, liters: Double, fullTank: Boolean, paid: Double? = null, fallbackPrice: Double? = null,
    ): RefuelCompletion? {
        val r = db.refuelDao().byId(id) ?: return null
        val reference = Preauthorization.referencePrice(data.first().refuels, r.station, r.date, excludeId = id)
            ?: fallbackPrice
        val s = Preauthorization.settle(r.total, liters, paid, reference)
        val saved = r.copy(
            liters = liters,
            total = s?.total ?: r.total,
            pricePerLiter = if (s != null && liters > 0) s.total / liters else null,
            fullTank = fullTank, pending = s == null, updatedAt = now(),
        )
        db.refuelDao().upsert(saved)
        return RefuelCompletion(saved, s, charged = r.total)
    }

    /**
     * Filas de un extracto que son el cargo ya liquidado de un repostaje guardado por notificación
     * (la retención de 100 € que acabó en 12,76 €): corrige el total y el €/L con el importe del
     * banco. Devuelve los movimientos corregidos, para no volver a importarlos.
     */
    suspend fun settleFromStatement(moves: List<BankMove>): Set<BankMove> {
        val refuels = data.first().refuels
        val fixed = mutableSetOf<BankMove>()
        val used = mutableSetOf<String>()
        for (m in moves) {
            if (m.kind != BankKind.FUEL) continue
            val day = (m.date ?: LocalDate.now()).toEpochDay()
            val r = refuels.firstOrNull { it.id !in used && Preauthorization.isSettlementOf(it, day, m.amount, m.merchant) } ?: continue
            used += r.id
            fixed += m
            if (kotlin.math.abs(r.total - m.amount) < 0.005) continue
            val liters = r.liters
            db.refuelDao().upsert(r.copy(
                total = m.amount,
                pricePerLiter = if (liters != null && liters > 0) m.amount / liters else null,
                pending = liters == null, updatedAt = now(),
            ))
        }
        return fixed
    }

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
     * Se marca como borrado (no se elimina la fila) para que la sincronización lo lleve también
     * al servidor y al otro móvil del garaje.
     */
    suspend fun resetAll(ticketsDir: File? = null) {
        val g = garage()
        db.withTransaction { softDeleteAll(g) }
        settingsRepository.clearFuelAnchor()
        ticketsDir?.listFiles()?.forEach { it.delete() }
    }

    /** Marca todo el garaje como borrado; los intervalos vuelven a los de serie (null = por defecto). */
    suspend fun softDeleteAll(g: String) {
        val t = now()
        db.maintenanceDao().markAllDeleted(g, t)
        db.refuelDao().markAllDeleted(g, t)
        db.expenseDao().markAllDeleted(g, t)
        db.odometerDao().markAllDeleted(g, t)
        db.tripDao().markAllDeleted(g, t)
        db.parkingDao().markAllDeleted(g, t)
        db.documentDao().markAllDeleted(g, t)
        db.maintenanceDao().observeIntervals(g).first().forEach {
            db.maintenanceDao().upsertInterval(it.copy(intervalKm = null, intervalMonths = null, updatedAt = t))
        }
    }

    /**
     * Pasa todo lo de este móvil a otro garaje (al unirse al garaje compartido): se copian las filas
     * con el nuevo identificador y se marcan como cambiadas para subirlas.
     */
    suspend fun moveDataTo(newGarage: String) {
        val old = garage()
        if (old == newGarage) return
        val t = now()
        db.withTransaction {
            db.refuelDao().upsertAll(db.refuelDao().changedSince(old, -1).filter { !it.deleted }.map { it.copy(garageId = newGarage, updatedAt = t) })
            db.maintenanceDao().upsertAll(db.maintenanceDao().changedSince(old, -1).filter { !it.deleted }.map { it.copy(garageId = newGarage, updatedAt = t) })
            db.expenseDao().upsertAll(db.expenseDao().changedSince(old, -1).filter { !it.deleted }.map { it.copy(garageId = newGarage, updatedAt = t) })
            db.odometerDao().upsertAll(db.odometerDao().changedSince(old, -1).filter { !it.deleted }.map { it.copy(garageId = newGarage, updatedAt = t) })
            db.maintenanceDao().observeIntervals(old).first().forEach { db.maintenanceDao().upsertInterval(it.copy(garageId = newGarage, updatedAt = t)) }
            db.tripDao().upsertAll(db.tripDao().changedSince(old, -1).filter { !it.deleted }.map { it.copy(garageId = newGarage, updatedAt = t) })
            db.parkingDao().upsertAll(db.parkingDao().changedSince(old, -1).filter { !it.deleted }.map { it.copy(garageId = newGarage, updatedAt = t) })
            db.documentDao().upsertAll(db.documentDao().changedSince(old, -1).filter { !it.deleted }.map { it.copy(garageId = newGarage, updatedAt = t) })
        }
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
