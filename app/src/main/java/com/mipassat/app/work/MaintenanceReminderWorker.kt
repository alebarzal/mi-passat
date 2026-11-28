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
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mipassat.app.MainActivity
import com.mipassat.app.R
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.domain.MaintenanceCalculator
import com.mipassat.app.domain.Status
import com.mipassat.app.feature.maintenance.remainingText
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/**
 * Revisa una vez al día los mantenimientos, la ITV, el seguro y el impuesto, y avisa con una
 * notificación cuando algo pasa a "pronto" o "vencido". Cada aviso sale una sola vez por estado
 * (se recuerda en SharedPreferences), así no repite lo mismo todos los días.
 */
@HiltWorker
class MaintenanceReminderWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repo: GarageRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        // Sin garaje creado todavía (primer arranque a medias) no hay nada que revisar.
        val data = withTimeoutOrNull(15_000) { repo.data.first() } ?: return Result.success()
        val statuses = MaintenanceCalculator.compute(data.maintenance, data.intervals, data.currentKm)
        val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val edit = prefs.edit()

        for (st in statuses) {
            val key = "aviso_${st.type.name}"
            if (st.status != Status.SOON && st.status != Status.OVERDUE) { edit.remove(key); continue }
            // Un registro nuevo o un cambio de estado generan un aviso nuevo.
            val signature = "${st.status}|${st.last?.id}"
            if (prefs.getString(key, null) == signature) continue
            val title = if (st.status == Status.OVERDUE) "${st.type.label}: vencido" else "${st.type.label}: se acerca"
            if (notify(st.type.ordinal, title, remainingText(st))) edit.putString(key, signature)
        }
        edit.apply()
        // El depósito estimado baja cada día: de paso, se redibuja el widget.
        com.mipassat.app.feature.widget.MiPassatWidget.refresh(applicationContext)
        return Result.success()
    }

    private fun notify(id: Int, title: String, text: String): Boolean {
        val ctx = applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        return runCatching { NotificationManagerCompat.from(ctx).notify(NOTIFICATION_BASE + id, n); true }.getOrDefault(false)
    }

    companion object {
        private const val WORK = "avisos_mantenimiento"
        private const val PREFS = "avisos"
        const val CHANNEL = "mantenimiento"
        private const val NOTIFICATION_BASE = 1_000

        fun ensureChannel(ctx: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Mantenimiento e ITV", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "Avisos de aceite, neumáticos, ITV, seguro e impuesto"
                    }
                )
            }
        }

        /** Programa la revisión diaria (si ya estaba programada, la deja como está). */
        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<MaintenanceReminderWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
