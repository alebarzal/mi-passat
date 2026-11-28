package com.mipassat.app.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mipassat.app.MainActivity
import com.mipassat.app.R
import com.mipassat.app.data.prices.Fuel
import com.mipassat.app.data.prices.FuelPrices
import com.mipassat.app.data.prices.PriceHistory
import com.mipassat.app.data.settings.FuelType
import com.mipassat.app.data.settings.SettingsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Cada 6 horas mira el precio de la gasolinera favorita (combustible del coche), lo apunta en el
 * histórico y avisa si ha bajado al menos [DROP] €/L desde el último aviso o el último precio visto.
 */
@HiltWorker
class PriceWatchWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val prices: FuelPrices,
    private val history: PriceHistory,
    private val settings: SettingsRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val s = settings.settings.first()
        val id = s.favStationId ?: return Result.success()
        val lat = s.favStationLat ?: return Result.success()
        val lng = s.favStationLng ?: return Result.success()
        val fuel = if (s.fuelType == FuelType.DIESEL) Fuel.DIESEL else Fuel.G95
        val station = runCatching { prices.station(id, lat, lng) }.getOrElse { return Result.retry() } ?: return Result.success()
        val price = station.prices[fuel] ?: return Result.success()
        val previous = history.days(fuel).lastOrNull { it.favorite != null && it.day < java.time.LocalDate.now().toEpochDay() }?.favorite
        history.record(fuel, favorite = price)
        val reference = history.lastAlerted(fuel) ?: previous
        if (reference != null && reference - price >= DROP) {
            notify(applicationContext, s.favStationName ?: station.brand, price, reference - price, fuel)
            history.setLastAlerted(fuel, price)
        } else if (reference != null && price > reference) {
            // Si sube, la referencia sube con él: se avisará de la próxima bajada desde ahí.
            history.setLastAlerted(fuel, price)
        }
        return Result.success()
    }

    companion object {
        const val DROP = 0.02
        private const val CHANNEL = "precios"
        private val es = Locale.forLanguageTag("es-ES")

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "precio-favorita", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PriceWatchWorker>(6, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build(),
            )
        }

        private fun notify(ctx: Context, name: String, price: Double, drop: Double, fuel: Fuel) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Precio de tu gasolinera", NotificationManager.IMPORTANCE_DEFAULT),
            )
            val open = PendingIntent.getActivity(ctx, 5, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Ha bajado el ${fuel.label.lowercase(es)} en $name")
                .setContentText(String.format(es, "%.3f €/L (%.3f € menos)", price, drop))
                .setContentIntent(open).setAutoCancel(true).build()
            runCatching { NotificationManagerCompat.from(ctx).notify(9_001, n) }
        }
    }
}
