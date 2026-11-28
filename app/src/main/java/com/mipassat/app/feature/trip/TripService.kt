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
import android.os.IBinder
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
 * Modo viaje: servicio en primer plano con el GPS que mide la distancia recorrida. Al terminar
 * guarda el viaje, suma los km al cuentakilómetros y deja el coche aparcado donde acaba.
 */
@AndroidEntryPoint
class TripService : Service(), LocationListener {

    @Inject lateinit var repo: GarageRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var last: Location? = null
    private var lastSaved = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopTrip()
            else -> startTrip()
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startTrip() {
        ensureChannel(this)
        if (TripTracker.live.value == null) {
            // Si había uno a medias (la app se cerró), se continúa; si no, uno nuevo.
            TripTracker.live.value = TripTracker.load(this) ?: LiveTrip(System.currentTimeMillis())
            TripTracker.save(this, TripTracker.live.value)
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
        if (!Locator.hasPermission(this)) return
        val lm = getSystemService(LocationManager::class.java)
        runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 5f, this, mainLooper) }
    }

    override fun onLocationChanged(loc: Location) {
        val t = TripTracker.live.value ?: return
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
        )
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
        if (loc.time - lastSaved > 10_000) { TripTracker.save(this, TripTracker.live.value); lastSaved = loc.time }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit

    private fun stopTrip() {
        runCatching { getSystemService(LocationManager::class.java).removeUpdates(this) }
        // Terminar un viaje que quedó a medias: se toma del archivo.
        val t = TripTracker.live.value ?: TripTracker.load(this)
        TripTracker.save(this, null)
        TripTracker.live.value = null
        last = null
        if (t != null) {
            val km = t.distanceM / 1000.0
            val trip = TripEntity(
                id = "", garageId = "", startedAt = t.startedAt, endedAt = System.currentTimeMillis(), distanceKm = km,
                startLat = t.startLat, startLng = t.startLng, endLat = t.lastLat, endLng = t.lastLng, source = "GPS", updatedAt = 0,
            )
            TripTracker.finished.value = trip
            scope.launch {
                repo.saveTrip(trip)
                if (km >= 0.5) repo.addKm(km)
                if (t.lastLat != null && t.lastLng != null) repo.saveParking(t.lastLat, t.lastLng, null, "TRIP")
            }
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(): android.app.Notification {
        val t = TripTracker.live.value
        val open = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 4, Intent(this, TripService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val km = (t?.distanceM ?: 0.0) / 1000.0
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Modo viaje · ${Format.one(km)} km")
            .setContentText(if (t?.hasFix == true) t.speedKmh?.let { "${it.toInt()} km/h" } ?: "Midiendo…" else "Buscando GPS…")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Terminar viaje", stop)
            .build()
    }

    override fun onDestroy() {
        runCatching { getSystemService(LocationManager::class.java).removeUpdates(this) }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "viaje"
        private const val NOTIFICATION_ID = 7_001
        private const val ACTION_STOP = "com.mipassat.app.TERMINAR_VIAJE"

        fun ensureChannel(ctx: Context) {
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Modo viaje", NotificationManager.IMPORTANCE_LOW).apply { description = "Viaje en curso con GPS" },
            )
        }

        fun start(ctx: Context) = ContextCompat.startForegroundService(ctx, Intent(ctx, TripService::class.java))
        fun stop(ctx: Context) = ctx.startService(Intent(ctx, TripService::class.java).setAction(ACTION_STOP))
    }
}
