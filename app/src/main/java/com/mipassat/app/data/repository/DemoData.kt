package com.mipassat.app.data.repository

import com.mipassat.app.data.local.ExpenseEntity
import com.mipassat.app.data.local.MaintenanceEntity
import com.mipassat.app.data.local.OdometerEntity
import com.mipassat.app.data.local.RefuelEntity
import com.mipassat.app.domain.MaintenanceType
import com.mipassat.app.feature.maintenance.TireDetails
import com.mipassat.app.feature.maintenance.toJson
import java.time.LocalDate
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Datos de ejemplo de un Passat B8 2.0 TDI de 2015 con ~148.500 km, para ver la app llena:
 * mantenimientos en todos los estados (al día, pronto, vencido y sin datos), seis meses de
 * repostajes, algunos gastos de parking y peajes, y los km actuales. Todo con fechas relativas
 * a hoy, así siempre parece reciente. Se borra con "Borrar todos los datos" en Ajustes.
 */
object DemoData {

    data class Bundle(
        val maintenance: List<MaintenanceEntity>,
        val refuels: List<RefuelEntity>,
        val expenses: List<ExpenseEntity>,
        val odometer: List<OdometerEntity>,
    )

    const val CURRENT_KM = 148_500

    fun build(garageId: String, today: LocalDate, now: Long): Bundle {
        fun id() = UUID.randomUUID().toString()
        fun ago(months: Long, days: Long = 0) = today.minusMonths(months).minusDays(days)

        fun m(
            type: MaintenanceType, date: LocalDate, km: Int?, cost: Double?, workshop: String?, notes: String? = null,
            due: LocalDate? = null, details: String? = null,
        ) = MaintenanceEntity(
            id = id(), garageId = garageId, type = type.name, date = date.toEpochDay(), odometerKm = km, cost = cost,
            workshop = workshop, notes = notes, detailsJson = details, dueDate = due?.toEpochDay(), updatedAt = now,
        )

        val taller = "Talleres Hermanos García"
        val maintenance = listOf(
            // Revisión con cambio de aceite hace 8 meses: al día.
            m(MaintenanceType.ACEITE, ago(8), 139_800, 189.0, taller, "Castrol Edge 5W-30 LL (VW 504.00/507.00), 4,7 L"),
            m(MaintenanceType.REVISION, ago(8), 139_800, 74.0, taller, "Revisión oficial de 30.000 km"),
            m(MaintenanceType.FILTRO_COMBUSTIBLE, ago(8), 139_800, 46.0, taller),
            m(MaintenanceType.ACEITE, ago(20), 125_100, 176.0, taller),
            // Filtro de aire: se acerca (ámbar).
            m(MaintenanceType.FILTRO_AIRE, ago(21, 10), 124_600, 32.0, taller),
            // Filtro de habitáculo: vencido por tiempo (rojo).
            m(MaintenanceType.FILTRO_HABITACULO, ago(13, 15), 132_000, 24.0, taller, "Filtro de carbón activo"),
            // Neumáticos.
            m(
                MaintenanceType.NEUMATICOS_DELANTEROS, ago(24), 118_000, 196.0, "Neumáticos Express",
                "Equilibrado y alineación incluidos", details = TireDetails("Michelin Primacy 4", "215/60 R16").toJson(),
            ),
            m(
                MaintenanceType.NEUMATICOS_TRASEROS, ago(40), 102_000, 188.0, "Neumáticos Express",
                details = TireDetails("Michelin Primacy 3", "215/60 R16").toJson(),
            ),
            // Frenos.
            m(MaintenanceType.PASTILLAS_FRENO, ago(14), 130_200, 145.0, taller, "Delanteras"),
            m(MaintenanceType.DISCOS_FRENO, ago(14), 130_200, 210.0, taller, "Delanteros"),
            m(MaintenanceType.LIQUIDO_FRENOS, ago(22), 123_900, 45.0, taller, "DOT 4"),
            // Batería y distribución.
            m(MaintenanceType.BATERIA, ago(36), 108_000, 139.0, "Norauto", "Varta Silver Dynamic AGM 70 Ah"),
            m(MaintenanceType.DISTRIBUCION, ago(48), 96_500, 640.0, taller, "Kit de distribución con bomba de agua"),
            m(MaintenanceType.CORREA_ACCESORIOS, ago(48), 96_500, 38.0, taller, "Cambiada con la distribución"),
            // Limpiaparabrisas: rellenado hace 5 meses y medio, toca pronto (ámbar).
            m(MaintenanceType.LIMPIAPARABRISAS, ago(5, 15), 136_000, 6.0, null, "5 L con anticongelante"),
            // Documentos: ITV pronto, seguro y impuesto al día.
            m(MaintenanceType.ITV, ago(11, 8), 137_500, 41.0, "ITV Applus", "Favorable", due = ago(11, 8).plusYears(1)),
            m(MaintenanceType.SEGURO, ago(9), null, 412.0, "Mapfre", "Todo riesgo con franquicia de 300 €", due = ago(9).plusYears(1)),
            m(MaintenanceType.IMPUESTO, ago(7), null, 86.0, "Ayuntamiento", due = ago(7).plusYears(1)),
            // Refrigerante: sin registros, para ver el estado "sin datos".
        )

        // Seis meses de repostajes de diésel, uno cada ~12 días, depósito lleno, ~5,6 L/100 km.
        val stations = listOf("Repsol", "Ballenoil", "Cepsa", "Plenoil", "BP", "Galp", "Shell")
        val refuels = mutableListOf<RefuelEntity>()
        var km = CURRENT_KM - 15 * 690 - 260
        for (i in 14 downTo 0) {
            val date = today.minusDays(4L + i * 12L + (i % 3))
            val distance = 640 + (i * 37) % 120
            km += distance
            val liters = ((distance * (5.3 + (i % 4) * 0.15) / 100) * 10).roundToInt() / 10.0
            val price = ((1.419 + (i % 5) * 0.022 + (if (i > 8) 0.04 else 0.0)) * 1000).roundToInt() / 1000.0
            refuels += RefuelEntity(
                id = id(), garageId = garageId, date = date.toEpochDay(), liters = liters, pricePerLiter = price,
                total = (liters * price * 100).roundToInt() / 100.0, station = stations[i % stations.size],
                odometerKm = km, fullTank = true, updatedAt = now,
            )
        }

        fun e(category: String, daysAgo: Long, amount: Double, place: String) = ExpenseEntity(
            id = id(), garageId = garageId, category = category, date = today.minusDays(daysAgo).toEpochDay(),
            amount = amount, place = place, notes = null, updatedAt = now,
        )
        val expenses = listOf(
            e("PARKING", 2, 3.40, "Parking Plaza Mayor"),
            e("PEAJE", 9, 7.45, "AP-7 Martorell"),
            e("PARKING", 16, 12.80, "Parking Hospital"),
            e("PEAJE", 33, 14.90, "AP-6 Villacastín"),
            e("PARKING", 47, 38.00, "Parking aeropuerto (4 días)"),
            e("PARKING", 61, 2.10, "Zona azul centro"),
        )

        val odometer = listOf(
            OdometerEntity(id(), garageId, today.toEpochDay(), CURRENT_KM, "MANUAL", now),
        )
        return Bundle(maintenance, refuels, expenses, odometer)
    }
}
