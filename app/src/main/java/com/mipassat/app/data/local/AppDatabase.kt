package com.mipassat.app.data.local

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
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun refuelDao(): RefuelDao
    abstract fun maintenanceDao(): MaintenanceDao
    abstract fun expenseDao(): ExpenseDao
    abstract fun odometerDao(): OdometerDao
}
