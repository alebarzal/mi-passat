package com.mipassat.app.domain

/** Zona del coche donde se dibuja cada mantenimiento en el modelo 3D. */
enum class CarZone { TIRES, ENGINE, BRAKES, FUEL, DOCUMENTS, GENERAL }

/**
 * Tipos de mantenimiento con intervalos por defecto razonables para un Passat B8 2.0 TDI de 2015
 * (plan de VW con servicio fijo). Se pueden cambiar en Ajustes > Intervalos.
 * `null` = ese criterio no aplica.
 */
enum class MaintenanceType(
    val label: String,
    val defaultKm: Int?,
    val defaultMonths: Int?,
    val zone: CarZone,
    /** Se controla por fecha de vencimiento introducida (ITV, seguro, impuesto). */
    val byDueDate: Boolean = false,
) {
    ACEITE("Aceite y filtro de aceite", 15_000, 12, CarZone.ENGINE),
    FILTRO_AIRE("Filtro de aire", 30_000, 24, CarZone.ENGINE),
    FILTRO_HABITACULO("Filtro de habitáculo", 15_000, 12, CarZone.ENGINE),
    FILTRO_COMBUSTIBLE("Filtro de combustible", 30_000, 24, CarZone.ENGINE),
    NEUMATICOS_DELANTEROS("Neumáticos delanteros", 40_000, 60, CarZone.TIRES),
    NEUMATICOS_TRASEROS("Neumáticos traseros", 50_000, 60, CarZone.TIRES),
    PASTILLAS_FRENO("Pastillas de freno", 30_000, null, CarZone.BRAKES),
    DISCOS_FRENO("Discos de freno", 60_000, null, CarZone.BRAKES),
    LIQUIDO_FRENOS("Líquido de frenos", null, 24, CarZone.BRAKES),
    BATERIA("Batería", null, 60, CarZone.ENGINE),
    DISTRIBUCION("Correa de distribución", 210_000, 120, CarZone.ENGINE),
    REFRIGERANTE("Líquido refrigerante", null, 60, CarZone.ENGINE),
    /** Rellenar el depósito del limpiaparabrisas (en invierno, con anticongelante). */
    LIMPIAPARABRISAS("Líquido limpiaparabrisas", null, 6, CarZone.ENGINE),
    /** Correa poly-V del alternador y el compresor del aire acondicionado. */
    CORREA_ACCESORIOS("Correa de accesorios", 120_000, 96, CarZone.ENGINE),
    /** Calentadores (bujías de precalentamiento) del diésel. */
    CALENTADORES("Calentadores", 120_000, null, CarZone.ENGINE),
    /** Mirar aceite, refrigerante, frenos y limpiaparabrisas con el capó abierto. */
    NIVELES("Revisión de niveles", null, 3, CarZone.ENGINE),
    ESCOBILLAS("Escobillas del limpiaparabrisas", null, 12, CarZone.GENERAL),
    REVISION("Revisión general", 30_000, 24, CarZone.GENERAL),
    /** Diagnosis, chequeos y controles de niveles: cuentan en el gasto, sin intervalo ni avisos. */
    CHEQUEOS("Chequeos y controles", null, null, CarZone.GENERAL),
    ITV("ITV", null, 12, CarZone.DOCUMENTS, byDueDate = true),
    SEGURO("Seguro", null, 12, CarZone.DOCUMENTS, byDueDate = true),
    IMPUESTO("Impuesto de circulación", null, 12, CarZone.DOCUMENTS, byDueDate = true);

    companion object {
        fun from(name: String): MaintenanceType? = entries.firstOrNull { it.name == name }
    }
}

/** Semáforo de estado: verde al día, ámbar se acerca, rojo vencido. */
enum class Status { OK, SOON, OVERDUE, UNKNOWN }
