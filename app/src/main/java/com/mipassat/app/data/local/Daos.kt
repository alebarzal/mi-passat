package com.mipassat.app.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface RefuelDao {
    @Query("SELECT * FROM refuels WHERE garageId = :garageId AND deleted = 0 ORDER BY date DESC, updatedAt DESC")
    fun observe(garageId: String): Flow<List<RefuelEntity>>

    @Upsert suspend fun upsert(item: RefuelEntity)
    @Upsert suspend fun upsertAll(items: List<RefuelEntity>)

    @Query("SELECT * FROM refuels WHERE id = :id")
    suspend fun byId(id: String): RefuelEntity?

    @Query("UPDATE refuels SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun markDeleted(id: String, now: Long)

    @Query("SELECT * FROM refuels WHERE garageId = :garageId AND updatedAt > :since")
    suspend fun changedSince(garageId: String, since: Long): List<RefuelEntity>

    @Query("UPDATE refuels SET deleted = 1, updatedAt = :now WHERE garageId = :garageId AND deleted = 0")
    suspend fun markAllDeleted(garageId: String, now: Long)

    @Query("DELETE FROM refuels WHERE garageId = :garageId")
    suspend fun deleteAll(garageId: String)
}

@Dao
interface MaintenanceDao {
    @Query("SELECT * FROM maintenance WHERE garageId = :garageId AND deleted = 0 ORDER BY date DESC, updatedAt DESC")
    fun observe(garageId: String): Flow<List<MaintenanceEntity>>

    @Upsert suspend fun upsert(item: MaintenanceEntity)
    @Upsert suspend fun upsertAll(items: List<MaintenanceEntity>)

    @Query("UPDATE maintenance SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun markDeleted(id: String, now: Long)

    @Query("SELECT * FROM maintenance WHERE garageId = :garageId AND updatedAt > :since")
    suspend fun changedSince(garageId: String, since: Long): List<MaintenanceEntity>

    @Query("SELECT * FROM maintenance_intervals WHERE garageId = :garageId")
    fun observeIntervals(garageId: String): Flow<List<MaintenanceIntervalEntity>>

    @Upsert suspend fun upsertInterval(item: MaintenanceIntervalEntity)

    @Query("UPDATE maintenance SET deleted = 1, updatedAt = :now WHERE garageId = :garageId AND deleted = 0")
    suspend fun markAllDeleted(garageId: String, now: Long)

    @Query("SELECT * FROM maintenance_intervals WHERE garageId = :garageId AND updatedAt > :since")
    suspend fun intervalsChangedSince(garageId: String, since: Long): List<MaintenanceIntervalEntity>

    @Query("DELETE FROM maintenance WHERE garageId = :garageId")
    suspend fun deleteAll(garageId: String)

    @Query("DELETE FROM maintenance_intervals WHERE garageId = :garageId")
    suspend fun deleteAllIntervals(garageId: String)
}

@Dao
interface ExpenseDao {
    @Query("SELECT * FROM expenses WHERE garageId = :garageId AND deleted = 0 ORDER BY date DESC, updatedAt DESC")
    fun observe(garageId: String): Flow<List<ExpenseEntity>>

    @Upsert suspend fun upsert(item: ExpenseEntity)
    @Upsert suspend fun upsertAll(items: List<ExpenseEntity>)

    @Query("UPDATE expenses SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun markDeleted(id: String, now: Long)

    @Query("SELECT * FROM expenses WHERE garageId = :garageId AND updatedAt > :since")
    suspend fun changedSince(garageId: String, since: Long): List<ExpenseEntity>

    @Query("UPDATE expenses SET deleted = 1, updatedAt = :now WHERE garageId = :garageId AND deleted = 0")
    suspend fun markAllDeleted(garageId: String, now: Long)

    @Query("DELETE FROM expenses WHERE garageId = :garageId")
    suspend fun deleteAll(garageId: String)
}

@Dao
interface OdometerDao {
    @Query("SELECT * FROM odometer WHERE garageId = :garageId AND deleted = 0 ORDER BY date DESC, km DESC")
    fun observe(garageId: String): Flow<List<OdometerEntity>>

    @Upsert suspend fun upsert(item: OdometerEntity)

    @Query("SELECT * FROM odometer WHERE garageId = :garageId AND updatedAt > :since")
    suspend fun changedSince(garageId: String, since: Long): List<OdometerEntity>

    @Query("UPDATE odometer SET deleted = 1, updatedAt = :now WHERE garageId = :garageId AND deleted = 0")
    suspend fun markAllDeleted(garageId: String, now: Long)

    @Upsert suspend fun upsertAll(items: List<OdometerEntity>)

    @Query("DELETE FROM odometer WHERE garageId = :garageId")
    suspend fun deleteAll(garageId: String)
}

@Dao
interface TripDao {
    @Query("SELECT * FROM trips WHERE garageId = :garageId AND deleted = 0 ORDER BY startedAt DESC")
    fun observe(garageId: String): Flow<List<TripEntity>>

    @Upsert suspend fun upsert(item: TripEntity)
    @Upsert suspend fun upsertAll(items: List<TripEntity>)

    @Query("SELECT * FROM trips WHERE id = :id")
    suspend fun byId(id: String): TripEntity?

    /** Viaje por Bluetooth aún abierto (el coche sigue conectado). */
    @Query("SELECT * FROM trips WHERE garageId = :garageId AND deleted = 0 AND endedAt IS NULL AND source = 'BLUETOOTH' ORDER BY startedAt DESC LIMIT 1")
    suspend fun openBluetoothTrip(garageId: String): TripEntity?

    @Query("UPDATE trips SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun markDeleted(id: String, now: Long)

    @Query("UPDATE trips SET deleted = 1, updatedAt = :now WHERE garageId = :garageId AND deleted = 0")
    suspend fun markAllDeleted(garageId: String, now: Long)

    @Query("SELECT * FROM trips WHERE garageId = :garageId AND updatedAt > :since")
    suspend fun changedSince(garageId: String, since: Long): List<TripEntity>
}

@Dao
interface ParkingDao {
    @Query("SELECT * FROM parking WHERE garageId = :garageId AND deleted = 0 ORDER BY parkedAt DESC")
    fun observe(garageId: String): Flow<List<ParkingEntity>>

    @Upsert suspend fun upsert(item: ParkingEntity)
    @Upsert suspend fun upsertAll(items: List<ParkingEntity>)

    @Query("UPDATE parking SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun markDeleted(id: String, now: Long)

    @Query("UPDATE parking SET deleted = 1, updatedAt = :now WHERE garageId = :garageId AND deleted = 0")
    suspend fun markAllDeleted(garageId: String, now: Long)

    @Query("SELECT * FROM parking WHERE garageId = :garageId AND updatedAt > :since")
    suspend fun changedSince(garageId: String, since: Long): List<ParkingEntity>
}

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents WHERE garageId = :garageId AND deleted = 0 ORDER BY kind, title")
    fun observe(garageId: String): Flow<List<DocumentEntity>>

    @Upsert suspend fun upsert(item: DocumentEntity)
    @Upsert suspend fun upsertAll(items: List<DocumentEntity>)

    @Query("UPDATE documents SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun markDeleted(id: String, now: Long)

    @Query("UPDATE documents SET deleted = 1, updatedAt = :now WHERE garageId = :garageId AND deleted = 0")
    suspend fun markAllDeleted(garageId: String, now: Long)

    @Query("SELECT * FROM documents WHERE garageId = :garageId AND updatedAt > :since")
    suspend fun changedSince(garageId: String, since: Long): List<DocumentEntity>
}
