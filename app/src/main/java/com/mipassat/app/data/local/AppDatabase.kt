package com.mipassat.app.data.local

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * Base de datos local. Al cambiar tablas: sube `version` y añade una Migration
 * (el esquema exportado queda en app/schemas para comparar versiones).
 */
@Database(
    entities = [
        RefuelEntity::class,
        MaintenanceEntity::class,
        ExpenseEntity::class,
        OdometerEntity::class,
        MaintenanceIntervalEntity::class,
        TripEntity::class,
        ParkingEntity::class,
        DocumentEntity::class,
    ],
    version = 3,
    exportSchema = true,
    // 1 -> 2: tablas nuevas de viajes y aparcamiento (no cambia nada de lo que había).
    // 2 -> 3: guantera digital.
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun refuelDao(): RefuelDao
    abstract fun maintenanceDao(): MaintenanceDao
    abstract fun expenseDao(): ExpenseDao
    abstract fun odometerDao(): OdometerDao
    abstract fun tripDao(): TripDao
    abstract fun parkingDao(): ParkingDao
    abstract fun documentDao(): DocumentDao
}
