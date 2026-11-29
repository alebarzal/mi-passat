package com.mipassat.app.feature.trip

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.mipassat.app.MainActivity
import com.mipassat.app.R
import com.mipassat.app.core.util.Format
import com.mipassat.app.data.local.TripEntity
import com.mipassat.app.data.location.Locator
import com.mipassat.app.data.repository.GarageRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** Estado del viaje en curso (lo lee la pantalla del modo viaje). */
@kotlinx.serialization.Serializable
data class LiveTrip(
    val startedAt: Long,
    val distanceM: Double = 0.0,
    val speedKmh: Double? = null,
    val maxSpeedKmh: Double = 0.0,
    val hasFix: Boolean = false,
    val startLat: Double? = null,
    val startLng: Double? = null,
    val lastLat: Double? = null,
    val lastLng: Double? = null,
    val lastAccuracyM: Double? = null,
    /** GPS (empezado a mano) o BLUETOOTH (al conectar el coche). */
    val source: String = "GPS",
    /** Hora en que se desconectó el Bluetooth del coche: aparcado, el viaje se cierra si no vuelve. */
    val parkedAt: Long? = null,
)

object TripTracker {
    internal val live = MutableStateFlow<LiveTrip?>(null)
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    /**
     * El viaje en curso se guarda en un archivo cada poco: si Android cierra la app a mitad de viaje,
     * al volver el servicio sigue sumando desde ahí (o se puede terminar y guardar).
     */
    private fun file(ctx: Context) = java.io.File(ctx.filesDir, "viaje-en-curso.json")
    internal fun save(ctx: Context, t: LiveTrip?) = runCatching {
        if (t == null) file(ctx).delete() else file(ctx).writeText(json.encodeToString(LiveTrip.serializer(), t))
    }
    internal fun load(ctx: Context): LiveTrip? = runCatching {
        file(ctx).takeIf { it.exists() }?.readText()?.let { json.decodeFromString(LiveTrip.serializer(), it) }
    }.getOrNull()

    /** Viaje que quedó a medias (la app se cerró y el servicio no sigue). */
    fun interrupted(ctx: Context): LiveTrip? = if (live.value == null) load(ctx) else null
    val state: StateFlow<LiveTrip?> = live.asStateFlow()
    /** Resultado del último viaje terminado (para enseñarlo en la pantalla). */
    val finished = MutableStateFlow<TripEntity?>(null)
}

/**
 * Viaje con GPS en un servicio en primer plano. Se empieza a mano (modo viaje) o solo al conectarse
 * el Bluetooth del coche. Mide la distancia recorrida; al desconectarse el Bluetooth el coche queda
 * aparcado en el último punto del GPS y, si no se vuelve a conectar en [PARK_GRACE_MS], el viaje se
 * cierra: se guarda, suma los km al cuentakilómetros y el depósito baja con esos km (FuelModel).
 */
@AndroidEntryPoint
class TripService : Service(), LocationListener {

    @Inject lateinit var repo: GarageRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handler = Handler(Looper.getMainLooper())
    private val finishParked = Runnable { stopTrip() }
    private var last: Location? = null
    private var lastSaved = 0L
    private var listening = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Siempre en primer plano lo primero (Android da 5 s tras startForegroundService).
        if (!goForeground()) {
            // Android no deja usar el GPS en primer plano ahora: al menos se apunta la salida.
            if (intent?.action == ACTION_START_CAR) scope.launch {
                if (repo.openBluetoothTrip() == null) {
                    val loc = withTimeoutOrNull(7_000) { Locator.current(this@TripService, 6_000) }
                    repo.saveTrip(TripEntity("", "", System.currentTimeMillis(), null, null, loc?.latitude, loc?.longitude, source = "BLUETOOTH", updatedAt = 0))
                }
            }
            stopSelf(); return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> stopTrip()
            ACTION_PARK -> park()
            ACTION_START_CAR -> startTrip("BLUETOOTH")
            ACTION_START -> startTrip("GPS")
            else -> restore() // Android ha vuelto a crear el servicio
        }
        return START_STICKY
    }

    private fun goForeground(): Boolean = runCatching {
        ensureChannel(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
    }.isSuccess

    private fun startTrip(source: String) {
        val current = TripTracker.live.value ?: TripTracker.load(this)
        TripTracker.live.value = when {
            current == null -> LiveTrip(System.currentTimeMillis(), source = source)
            // Se vuelve a conectar el coche poco después de aparcar: sigue el mismo viaje. Lo andado
            // entre medias no cuenta (el siguiente punto del GPS empieza de nuevo).
            current.parkedAt != null -> { last = null; current.copy(parkedAt = null) }
            // El Bluetooth se conecta con un viaje a mano en marcha: lo cerrará el Bluetooth.
            source == "BLUETOOTH" -> current.copy(source = source)
            else -> current
        }
        handler.removeCallbacks(finishParked)
        TripTracker.save(this, TripTracker.live.value)
        listen()
        refreshNotification()
    }

    private fun restore() {
        val t = TripTracker.live.value ?: TripTracker.load(this)
        if (t == null) { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf(); return }
        TripTracker.live.value = t
        if (t.parkedAt != null) scheduleFinish(t.parkedAt) else listen()
        refreshNotification()
    }

    @SuppressLint("MissingPermission")
    private fun listen() {
        if (listening || !Locator.hasPermission(this)) return
        val lm = getSystemService(LocationManager::class.java)
        listening = runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 5f, this, mainLooper) }.isSuccess
    }

    private fun stopListening() {
        runCatching { getSystemService(LocationManager::class.java).removeUpdates(this) }
        listening = false
    }

    /**
     * El Bluetooth del coche se ha desconectado: el coche está aparcado donde se recibió el último
     * punto del GPS. Se deja de medir (no se suman los pasos andando) y se guarda el aparcamiento ya.
     */
    private fun park() {
        val t = TripTracker.live.value ?: TripTracker.load(this)
        if (t == null) { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf(); return }
        if (t.parkedAt != null) { TripTracker.live.value = t; scheduleFinish(t.parkedAt); return }
        stopListening()
        val now = System.currentTimeMillis()
        val parked = t.copy(parkedAt = now, speedKmh = null)
        TripTracker.live.value = parked
        TripTracker.save(this, parked)
        refreshNotification()
        scheduleFinish(now)
        scope.launch {
            // Sin punto reciente (sin GPS dentro del coche), se pide la posición actual.
            val recent = last?.takeIf { now - it.time < 120_000 }
            val lat = recent?.latitude ?: parked.lastLat
            val lng = recent?.longitude ?: parked.lastLng
            if (lat != null && lng != null && recent != null) {
                repo.saveParking(lat, lng, parked.lastAccuracyM, "BLUETOOTH", at = now)
            } else {
                val loc = withTimeoutOrNull(9_000) { Locator.current(this@TripService, 8_000) }
                when {
                    loc != null -> repo.saveParking(loc.latitude, loc.longitude, loc.accuracy.toDouble(), "BLUETOOTH", at = now)
                    lat != null && lng != null -> repo.saveParking(lat, lng, parked.lastAccuracyM, "BLUETOOTH", at = now)
                }
            }
        }
    }

    private fun scheduleFinish(parkedAt: Long) {
        handler.removeCallbacks(finishParked)
        val wait = (parkedAt + PARK_GRACE_MS - System.currentTimeMillis()).coerceAtLeast(0)
        handler.postDelayed(finishParked, wait)
    }

    override fun onLocationChanged(loc: Location) {
        val t = TripTracker.live.value ?: return
        if (t.parkedAt != null) return
        // Puntos con mala precisión (túneles, edificios) se ignoran para no inflar la distancia.
        if (loc.hasAccuracy() && loc.accuracy > 35f) return
        val prev = last
        var add = 0.0
        if (prev != null) {
            val d = prev.distanceTo(loc).toDouble()
            val dt = (loc.time - prev.time) / 1000.0
            // Saltos imposibles (>250 km/h) o parado con ruido (<3 m) no suman.
            if (dt > 0 && d / dt < 70 && d >= 3) add = d
        }
        last = loc
        val speed = if (loc.hasSpeed()) loc.speed * 3.6 else null
        TripTracker.live.value = t.copy(
            distanceM = t.distanceM + add,
            speedKmh = speed,
            maxSpeedKmh = maxOf(t.maxSpeedKmh, speed ?: 0.0),
            hasFix = true,
            startLat = t.startLat ?: loc.latitude, startLng = t.startLng ?: loc.longitude,
            lastLat = loc.latitude, lastLng = loc.longitude,
            lastAccuracyM = if (loc.hasAccuracy()) loc.accuracy.toDouble() else null,
        )
        refreshNotification()
        if (loc.time - lastSaved > 10_000) { TripTracker.save(this, TripTracker.live.value); lastSaved = loc.time }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit

    private fun stopTrip() {
        handler.removeCallbacks(finishParked)
        stopListening()
        // Terminar un viaje que quedó a medias: se toma del archivo.
        val t = TripTracker.live.value ?: TripTracker.load(this)
        TripTracker.save(this, null)
        TripTracker.live.value = null
        last = null
        if (t != null) {
            val km = t.distanceM / 1000.0
            val trip = TripEntity(
                id = "", garageId = "", startedAt = t.startedAt, endedAt = t.parkedAt ?: System.currentTimeMillis(), distanceKm = km,
                startLat = t.startLat, startLng = t.startLng, endLat = t.lastLat, endLng = t.lastLng, source = t.source, updatedAt = 0,
            )
            TripTracker.finished.value = trip
            scope.launch {
                repo.saveTrip(trip)
                if (km >= 0.5) repo.addKm(km)
                // Aparcado por Bluetooth: el aparcamiento ya se guardó al desconectar.
                if (t.parkedAt == null && t.lastLat != null && t.lastLng != null) repo.saveParking(t.lastLat, t.lastLng, t.lastAccuracyM, "TRIP")
            }
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun refreshNotification() {
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification()) }
    }

    private fun notification(): android.app.Notification {
        val t = TripTracker.live.value
        val open = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 4, Intent(this, TripService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val km = (t?.distanceM ?: 0.0) / 1000.0
        val title = if (t?.source == "BLUETOOTH") "Viaje con el Passat" else "Modo viaje"
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("$title · ${Format.one(km)} km")
            .setContentText(
                when {
                    t?.parkedAt != null -> "Aparcado · se guarda el viaje si no vuelves a arrancar"
                    t?.hasFix == true -> t.speedKmh?.let { "${it.toInt()} km/h" } ?: "Midiendo…"
                    else -> "Buscando GPS…"
                },
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Terminar viaje", stop)
            .build()
    }

    override fun onDestroy() {
        handler.removeCallbacks(finishParked)
        stopListening()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "viaje"
        private const val NOTIFICATION_ID = 7_001
        private const val ACTION_START = "com.mipassat.app.EMPEZAR_VIAJE"
        private const val ACTION_START_CAR = "com.mipassat.app.COCHE_CONECTADO"
        private const val ACTION_PARK = "com.mipassat.app.COCHE_APARCADO"
        private const val ACTION_STOP = "com.mipassat.app.TERMINAR_VIAJE"
        /** Si el Bluetooth vuelve antes de esto (parada corta, corte del Bluetooth), sigue el mismo viaje. */
        const val PARK_GRACE_MS = 3 * 60_000L

        fun ensureChannel(ctx: Context) {
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Modo viaje", NotificationManager.IMPORTANCE_LOW).apply { description = "Viaje en curso con GPS" },
            )
        }

        private fun send(ctx: Context, action: String) =
            ContextCompat.startForegroundService(ctx, Intent(ctx, TripService::class.java).setAction(action))

        fun start(ctx: Context) = send(ctx, ACTION_START)
        /** Bluetooth del coche conectado. Lanza una excepción si Android no deja empezar el servicio. */
        fun startFromCar(ctx: Context) = send(ctx, ACTION_START_CAR)
        /** Bluetooth del coche desconectado. */
        fun parkFromCar(ctx: Context) = send(ctx, ACTION_PARK)
        fun stop(ctx: Context) = ctx.startService(Intent(ctx, TripService::class.java).setAction(ACTION_STOP))
    }
}
