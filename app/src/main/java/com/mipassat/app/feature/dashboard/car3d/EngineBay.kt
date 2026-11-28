package com.mipassat.app.feature.dashboard.car3d

import com.mipassat.app.domain.MaintenanceType

/**
 * Lo que se revisa con el capó abierto. Cada pieza está modelada en el vano motor
 * (tools/passat-model/engine-bay.mjs) y su punto va en el JSON del HUD con la clave [key]; si el
 * modelo no lo trae, se usa [fallback] (mismas coordenadas: metros, X adelante, Y arriba, Z derecha).
 */
enum class EnginePart(
    val key: String,
    /** Rótulo corto para la etiqueta del 3D. */
    val short: String,
    val type: MaintenanceType,
    /** Qué mirar y cómo, en una frase. */
    val check: String,
    val fallback: FloatArray,
) {
    OIL(
        "bay_oil", "Aceite", MaintenanceType.ACEITE,
        "Nivel entre MIN y MAX en la varilla, en llano y con el motor frío. Aceite VW 507.00 (5W-30).",
        floatArrayOf(1.62f, 0.845f, -0.05f),
    ),
    COOLANT(
        "bay_coolant", "Refrigerante", MaintenanceType.REFRIGERANTE,
        "Nivel entre MIN y MAX del vaso de expansión, en frío. G13 (rosa). No lo abras con el motor caliente.",
        floatArrayOf(1.415f, 0.84f, 0.49f),
    ),
    BRAKE_FLUID(
        "bay_brake", "Frenos", MaintenanceType.LIQUIDO_FRENOS,
        "Nivel cerca de MAX. DOT 4. Si baja, revisa el desgaste de las pastillas o si hay fugas.",
        floatArrayOf(1.35f, 0.8f, -0.29f),
    ),
    WASHER(
        "bay_washer", "Limpiaparabrisas", MaintenanceType.LIMPIAPARABRISAS,
        "Tapón azul. Rellena con líquido limpiaparabrisas; en invierno, con anticongelante.",
        floatArrayOf(1.985f, 0.735f, -0.56f),
    ),
    BATTERY(
        "bay_battery", "Batería", MaintenanceType.BATERIA,
        "Bornes limpios y bien apretados. Con Start/Stop va AGM; si el Start/Stop deja de actuar, revísala.",
        floatArrayOf(1.51f, 0.765f, -0.54f),
    ),
    AIR_FILTER(
        "bay_air", "Filtro de aire", MaintenanceType.FILTRO_AIRE,
        "Caja del filtro de aire. Cámbialo antes si circulas a menudo por caminos con polvo.",
        floatArrayOf(1.8f, 0.755f, -0.54f),
    ),
    FUEL_FILTER(
        "bay_fuel_filter", "Filtro de gasoil", MaintenanceType.FILTRO_COMBUSTIBLE,
        "Retiene el agua y la suciedad del gasóleo. Si el motor tironea o cuesta arrancar en frío, revísalo.",
        floatArrayOf(1.78f, 0.765f, 0.5f),
    ),
    TIMING_BELT(
        "bay_timing", "Distribución", MaintenanceType.DISTRIBUCION,
        "Correa dentada tras la tapa negra: no se ve. Se cambia por km o años, con la bomba de agua.",
        floatArrayOf(1.68f, 0.78f, 0.33f),
    ),
    ACCESSORY_BELT(
        "bay_belt", "Correa accesorios", MaintenanceType.CORREA_ACCESORIOS,
        "Sin grietas ni bordes deshilachados. Si chirría al arrancar o con el aire puesto, revísala.",
        floatArrayOf(1.83f, 0.6f, 0.395f),
    ),
}

fun CarHudModel.position(p: EnginePart): FloatArray = file.hotspots[p.key]?.toFloatArray() ?: p.fallback
