package com.mipassat.app.feature.dashboard.car3d

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Cámara orbital propia: la app decide dónde está la cámara (en vez del manipulador de SceneView)
 * para poder animar la entrada, la rotación automática y los zooms a cada zona, y para que el HUD
 * proyecte sus líneas con exactamente la misma matriz que usa Filament.
 */
class OrbitCamera {
    var yaw = 0.95f          // radianes alrededor del eje Y (0 = mirando de lado derecho)
    var pitch = 0.14f        // radianes por encima del horizonte
    var distance = 9.4f      // metros (igual que HOME_DISTANCE en CarViewer)
    val target = floatArrayOf(0f, 0.6f, 0f)

    /**
     * Límites de giro mientras se mira una zona (ruedas, capó...): solo se puede mover un poco
     * alrededor de la pose de enfoque, no dar la vuelta entera al coche. null = libre.
     */
    var limits: Pose? = null

    fun eye(): FloatArray {
        val cp = cos(pitch)
        return floatArrayOf(
            target[0] + distance * cp * sin(yaw),
            target[1] + distance * sin(pitch),
            target[2] + distance * cp * cos(yaw),
        )
    }

    fun clamp() {
        pitch = pitch.coerceIn(0.03f, 1.15f)
        distance = distance.coerceIn(3.2f, 12f)
        val twoPi = (2 * PI).toFloat()
        limits?.let { l ->
            // Diferencia de ángulo en (-π, π] para no saltar al cruzar 0.
            var d = ((yaw - l.yaw) % twoPi + twoPi) % twoPi
            if (d > PI) d -= twoPi
            yaw = l.yaw + d.coerceIn(-FOCUS_YAW, FOCUS_YAW)
            pitch = pitch.coerceIn((l.pitch - FOCUS_PITCH).coerceAtLeast(0.03f), l.pitch + FOCUS_PITCH)
            distance = distance.coerceIn(l.distance * 0.8f, l.distance * 1.25f)
        }
        yaw = ((yaw % twoPi) + twoPi) % twoPi
    }

    /** Pose de cámara para enfocar una zona: (yaw, pitch, distancia, objetivo). */
    data class Pose(val yaw: Float, val pitch: Float, val distance: Float, val target: FloatArray)

    companion object {
        /**
         * Distancia mínima (desde la de [base]) a la que todos los [points] caen en la franja central
         * de la pantalla: |x| <= [halfFrac] de la mitad del ancho. [tanHalfH] = tan(FOV horizontal / 2).
         * Sirve para que las piezas del vano queden entre las dos columnas de tarjetas.
         */
        fun fitDistance(base: Pose, points: List<FloatArray>, tanHalfH: Float, halfFrac: Float): Float {
            var d = base.distance
            while (d < 12f) {
                val cp = cos(base.pitch)
                val eye = floatArrayOf(base.target[0] + d * cp * sin(base.yaw), base.target[1] + d * sin(base.pitch), base.target[2] + d * cp * cos(base.yaw))
                // Ejes de la cámara: adelante (al objetivo) y derecha (adelante × arriba).
                val f = FloatArray(3) { base.target[it] - eye[it] }.let { v -> val l = kotlin.math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); FloatArray(3) { v[it] / l } }
                val r = floatArrayOf(-f[2], 0f, f[0]).let { v -> val l = kotlin.math.sqrt(v[0] * v[0] + v[2] * v[2]); floatArrayOf(v[0] / l, 0f, v[2] / l) }
                val fits = points.all { p ->
                    val rel = FloatArray(3) { p[it] - eye[it] }
                    val x = rel[0] * r[0] + rel[2] * r[2]
                    val z = rel[0] * f[0] + rel[1] * f[1] + rel[2] * f[2]
                    z > 0f && kotlin.math.abs(x / (z * tanHalfH)) <= halfFrac
                }
                if (fits) return d
                d += 0.1f
            }
            return d
        }

        /** Margen de giro con una zona enfocada: ±25° a los lados y ±11° arriba/abajo. */
        const val FOCUS_YAW = 0.44f
        const val FOCUS_PITCH = 0.2f

        /**
         * Poses de zoom por punto interactivo. yaw: 0 = lado derecho (+Z), π/2 = frontal (+X),
         * π = lado izquierdo, 3π/2 = trasera.
         */
        fun poseFor(h: Hotspot, p: FloatArray): Pose = when (h) {
            Hotspot.WHEEL_FL -> Pose(2.45f, 0.12f, 4.6f, p)
            Hotspot.WHEEL_FR -> Pose(0.70f, 0.12f, 4.6f, p)
            Hotspot.WHEEL_RL -> Pose(3.75f, 0.12f, 4.6f, p)
            Hotspot.WHEEL_RR -> Pose(5.75f, 0.12f, 4.6f, p)
            // Desde delante y arriba para ver el vano motor con el capó abierto.
            Hotspot.HOOD -> Pose(1.25f, 0.62f, 4.9f, floatArrayOf(1.65f, 0.75f, 0f))
            Hotspot.FUEL -> Pose(5.95f, 0.18f, 4.4f, p)
            // Trasera algo elevada para ver dentro del maletero abierto.
            Hotspot.PLATE -> Pose(4.75f, 0.42f, 5.2f, floatArrayOf(p[0] + 0.3f, p[1] + 0.15f, p[2]))
            // Desde atrás a la izquierda, mirando hacia dentro por la puerta abierta.
            Hotspot.INTERIOR -> Pose(3.6f, 0.24f, 4.4f, floatArrayOf(0.25f, 0.8f, -0.5f))
        }
    }
}

/**
 * Instantánea de la matriz vista-proyección de Filament (column-major) y tamaño del visor.
 * El HUD la usa para convertir puntos 3D en píxeles.
 */
class Projection(
    private val vp: DoubleArray,
    val width: Float,
    val height: Float,
    val eye: FloatArray,
    /** Desplazamiento vertical de la escena respecto a lo que se ve (la escena es más alta y va centrada). */
    private val offsetY: Float = 0f,
) {

    /** Proyecta un punto del mundo a píxeles; null si está detrás de la cámara. */
    fun toScreen(x: Float, y: Float, z: Float): Offset? {
        val cx = vp[0] * x + vp[4] * y + vp[8] * z + vp[12]
        val cy = vp[1] * x + vp[5] * y + vp[9] * z + vp[13]
        val cw = vp[3] * x + vp[7] * y + vp[11] * z + vp[15]
        if (cw <= 1e-4) return null
        val nx = cx / cw; val ny = cy / cw
        return Offset(((nx * 0.5 + 0.5) * width).toFloat(), ((1.0 - (ny * 0.5 + 0.5)) * height).toFloat() + offsetY)
    }

    fun toScreen(p: FloatArray) = toScreen(p[0], p[1], p[2])

    /** ¿La cara del punto mira hacia la cámara? */
    fun faces(p: FloatArray, normal: FloatArray): Boolean {
        val dx = eye[0] - p[0]; val dy = eye[1] - p[1]; val dz = eye[2] - p[2]
        return dx * normal[0] + dy * normal[1] + dz * normal[2] > 0f
    }

    companion object {
        /** vp = proyección × vista (ambas column-major, 4x4). */
        fun multiply(p: DoubleArray, v: DoubleArray): DoubleArray {
            val r = DoubleArray(16)
            for (c in 0 until 4) for (row in 0 until 4) {
                var s = 0.0
                for (k in 0 until 4) s += p[k * 4 + row] * v[c * 4 + k]
                r[c * 4 + row] = s
            }
            return r
        }
    }
}
