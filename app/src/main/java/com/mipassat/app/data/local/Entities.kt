package com.mipassat.app.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/*
 * Tablas locales (Room). Son la caché sin conexión de las tablas de Supabase:
 * - Los ids son UUID generados en el móvil, así dos móviles del mismo garaje no chocan.
 * - updatedAt + deleted permiten sincronizar (gana el cambio más reciente) y borrar sin perder el rastro.
 * - Las fechas se guardan como epochDay (días desde 1970-01-01, LocalDate.toEpochDay()).
 */

/** Repostaje. `liters` puede faltar si vino de una notificación del banco y aún no se ha contestado. */
@Serializable
@Entity(tableName = "refuels", indices = [Index("garageId"), Index("date")])
data class RefuelEntity(
    @PrimaryKey val id: String,
    val garageId: String,
    val date: Long,
    val liters: Double?,
    val pricePerLiter: Double?,
    val total: Double,
    val station: String?,
    val odometerKm: Int?,
    val fullTank: Boolean,
    /** Pendiente de confirmar los litros (detectado automáticamente). */
    val pending: Boolean = false,
    /** MANUAL, NOTIFICATION, BANK_IMPORT, OBD */
    val source: String = "MANUAL",
    val updatedAt: Long,
    val deleted: Boolean = false,
)

/** Registro de mantenimiento (aceite, neumáticos, ITV...). `type` es un [com.mipassat.app.domain.MaintenanceType]. */
@Serializable
@Entity(tableName = "maintenance", indices = [Index("garageId"), Index("type")])
data class MaintenanceEntity(
    @PrimaryKey val id: String,
    val garageId: String,
    val type: String,
    val date: Long,
    val odometerKm: Int?,
    val cost: Double?,
    val workshop: String?,
    val notes: String?,
    /** Datos propios del tipo en JSON (p. ej. neumáticos: eje, marca, medida). */
    val detailsJson: String? = null,
    /** Ruta en Supabase Storage o URI local de la foto del ticket. */
    val ticketPhoto: String? = null,
    /** Para ITV, seguro e impuesto: fecha de vencimiento (epochDay). */
    val dueDate: Long? = null,
    val updatedAt: Long,
    val deleted: Boolean = false,
)

/** Gastos de parking y peajes (no se incluyen lavados). */
@Serializable
@Entity(tableName = "expenses", indices = [Index("garageId"), Index("date")])
data class ExpenseEntity(
    @PrimaryKey val id: String,
    val garageId: String,
    /** PARKING o PEAJE */
    val category: String,
    val date: Long,
    val amount: Double,
    val place: String?,
    val notes: String?,
    val pending: Boolean = false,
    val source: String = "MANUAL",
    val updatedAt: Long,
    val deleted: Boolean = false,
)

/** Lectura del cuentakilómetros (ajuste manual, viaje por Bluetooth, OBD2...). */
@Serializable
@Entity(tableName = "odometer", indices = [Index("garageId")])
data class OdometerEntity(
    @PrimaryKey val id: String,
    val garageId: String,
    val date: Long,
    val km: Int,
    /** MANUAL, TRIP, OBD */
    val source: String = "MANUAL",
    val updatedAt: Long,
    val deleted: Boolean = false,
)

/** Intervalo personalizado de un tipo de mantenimiento (si no hay fila, se usan los valores por defecto). */
@Serializable
@Entity(tableName = "maintenance_intervals", primaryKeys = ["garageId", "type"])
data class MaintenanceIntervalEntity(
    val garageId: String,
    val type: String,
    val intervalKm: Int?,
    val intervalMonths: Int?,
    val updatedAt: Long,
)

/**
 * Viaje: con el modo viaje (GPS, distancia medida) o detectado por el Bluetooth del coche (solo
 * horas y lugares de salida y llegada).
 */
@Serializable
@Entity(tableName = "trips", indices = [Index("garageId"), Index("startedAt")])
data class TripEntity(
    @PrimaryKey val id: String,
    val garageId: String,
    /** Epoch ms. */
    val startedAt: Long,
    val endedAt: Long?,
    /** Km medidos con GPS (modo viaje); null si no se midió. */
    val distanceKm: Double?,
    val startLat: Double? = null,
    val startLng: Double? = null,
    val endLat: Double? = null,
    val endLng: Double? = null,
    /** GPS (modo viaje) o BLUETOOTH. */
    val source: String = "GPS",
    val notes: String? = null,
    val updatedAt: Long,
    val deleted: Boolean = false,
)

/** Dónde se dejó el coche aparcado (al desconectar el Bluetooth, al terminar un viaje o a mano). */
@Serializable
@Entity(tableName = "parking", indices = [Index("garageId"), Index("parkedAt")])
data class ParkingEntity(
    @PrimaryKey val id: String,
    val garageId: String,
    /** Epoch ms. */
    val parkedAt: Long,
    val lat: Double,
    val lng: Double,
    /** Precisión del GPS en metros. */
    val accuracyM: Double? = null,
    /** Planta, plaza, calle... */
    val note: String? = null,
    /** MANUAL, BLUETOOTH o TRIP. */
    val source: String = "MANUAL",
    val updatedAt: Long,
    val deleted: Boolean = false,
)

/** Documento de la guantera digital (permiso de circulación, ficha técnica, seguro...). */
@Serializable
@Entity(tableName = "documents", indices = [Index("garageId")])
data class DocumentEntity(
    @PrimaryKey val id: String,
    val garageId: String,
    /** [com.mipassat.app.feature.glovebox.DocKind] */
    val kind: String,
    val title: String,
    /** Archivo en filesDir/guantera (solo en el móvil y en la copia de seguridad). */
    val fileName: String?,
    val mime: String?,
    /** Caducidad (epochDay), si tiene. */
    val expiresOn: Long? = null,
    val notes: String? = null,
    val updatedAt: Long,
    val deleted: Boolean = false,
)
