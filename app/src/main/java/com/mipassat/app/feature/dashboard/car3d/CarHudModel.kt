package com.mipassat.app.feature.dashboard.car3d

import android.content.Context
import com.mipassat.app.domain.CarZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Datos del HUD que acompañan al modelo 3D: polilíneas del wireframe y puntos interactivos,
 * todo en coordenadas del modelo (metros; X adelante, Y arriba, Z lado derecho).
 *
 * Se generan con tools/passat-model/generate.mjs. Si existe models/passat_hud_custom.json
 * (para un modelo comprado), se usa ese en su lugar.
 */
@Serializable
data class CarHudFile(
    val bounds: Bounds,
    val lines: List<List<List<Float>>>,
    val hotspots: Map<String, List<Float>>,
    /**
     * true si el modelo ya viene en las coordenadas de la app (lo genera tools/passat-model/import.mjs):
     * se carga tal cual, sin reescalar ni recentrar (si no, SceneView lo desplaza y no casa con el HUD).
     */
    val baked: Boolean = false,
) {
    @Serializable
    data class Bounds(val length: Float, val width: Float, val height: Float)
}

/** Punto interactivo del coche, con la normal hacia fuera para saber si mira a la cámara. */
enum class Hotspot(val key: String, val zone: CarZone, val normal: FloatArray) {
    WHEEL_FL("wheel_FL", CarZone.TIRES, floatArrayOf(0f, 0f, -1f)),
    WHEEL_FR("wheel_FR", CarZone.TIRES, floatArrayOf(0f, 0f, 1f)),
    WHEEL_RL("wheel_RL", CarZone.TIRES, floatArrayOf(0f, 0f, -1f)),
    WHEEL_RR("wheel_RR", CarZone.TIRES, floatArrayOf(0f, 0f, 1f)),
    HOOD("hood", CarZone.ENGINE, floatArrayOf(0.5f, 0.85f, 0f)),
    FUEL("fuel", CarZone.FUEL, floatArrayOf(0f, 0.2f, 1f)),
    PLATE("plate", CarZone.DOCUMENTS, floatArrayOf(-1f, 0f, 0f)),
    /** Ventanilla del conductor (izquierda): abre la puerta y enseña el interior. */
    INTERIOR("interior", CarZone.GENERAL, floatArrayOf(0f, 0f, -1f)),
}

class CarHudModel(val file: CarHudFile) {
    val lines: List<FloatArray> = file.lines.map { pl -> FloatArray(pl.size * 3) { i -> pl[i / 3][i % 3] } }
    fun position(h: Hotspot): FloatArray = file.hotspots[h.key]?.toFloatArray() ?: floatArrayOf(0f, 0.6f, 0f)

    companion object {
        const val MODEL_DEFAULT = "models/passat_b8.glb"
        const val MODEL_CUSTOM = "models/passat_b8_custom.glb"
        const val FLOOR = "models/hud_floor.glb"
        private const val HUD_DEFAULT = "models/passat_hud.json"
        private const val HUD_CUSTOM = "models/passat_hud_custom.json"

        private val json = Json { ignoreUnknownKeys = true }

        fun exists(context: Context, path: String): Boolean =
            runCatching { context.assets.open(path).close(); true }.getOrDefault(false)

        /** Ruta del modelo a cargar: el comprado si está, si no el aproximado. */
        fun modelPath(context: Context): String = if (exists(context, MODEL_CUSTOM)) MODEL_CUSTOM else MODEL_DEFAULT

        fun load(context: Context): CarHudModel {
            val path = if (exists(context, HUD_CUSTOM)) HUD_CUSTOM else HUD_DEFAULT
            val text = context.assets.open(path).bufferedReader().use { it.readText() }
            return CarHudModel(json.decodeFromString(CarHudFile.serializer(), text))
        }
    }
}
