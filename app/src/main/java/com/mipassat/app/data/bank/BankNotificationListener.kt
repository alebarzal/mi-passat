package com.mipassat.app.data.bank

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.mipassat.app.MainActivity
import com.mipassat.app.R
import com.mipassat.app.core.util.Format
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.data.settings.SettingsRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Lee las notificaciones de las apps de los bancos (con el permiso de "Acceso a notificaciones"
 * que se da en Ajustes de Android). Si es un pago en una gasolinera, guarda el repostaje con los
 * litros pendientes y pregunta los litros con una notificación que se contesta sin abrir la app.
 * Parking y peajes se guardan como gasto directamente. No se envía nada fuera del móvil.
 */
@AndroidEntryPoint
class BankNotificationListener : NotificationListenerService() {

    @Inject lateinit var repo: GarageRepository
    @Inject lateinit var settings: SettingsRepository

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName || sbn.isOngoing) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        val move = BankParser.parseNotification(title, text) ?: return
        scope.launch {
            if (!settings.settings.first().bankAlerts) return@launch
            val id = repo.recordBankMove(move, "NOTIFICATION") ?: return@launch
            notifyDetected(this@BankNotificationListener, id, move)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "pagos"
        const val KEY_LITERS = "litros"
        const val EXTRA_ID = "id"
        const val EXTRA_FULL = "lleno"
        const val ACTION_LITERS = "com.mipassat.app.LITROS"

        fun isEnabled(context: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

        fun component(context: Context) = ComponentName(context, BankNotificationListener::class.java)

        private fun canNotify(ctx: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        fun ensureChannel(ctx: Context) {
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Pagos detectados", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Repostajes, parkings y peajes que llegan por las notificaciones del banco"
                },
            )
        }

        private fun notificationId(id: String) = 40_000 + (id.hashCode() and 0xFFFF)

        fun notifyDetected(ctx: Context, id: String, m: BankMove) {
            if (!canNotify(ctx)) return
            ensureChannel(ctx)
            val open = PendingIntent.getActivity(
                ctx, 2, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val b = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentIntent(open)
                .setAutoCancel(true)
            if (m.kind == BankKind.FUEL) {
                b.setContentTitle("Repostaje en ${m.merchant}: ${Format.eur(m.amount)}")
                    .setContentText("¿Cuántos litros has echado? Contesta aquí mismo.")
                    .addAction(litersAction(ctx, id, full = true, "Litros (lleno)"))
                    .addAction(litersAction(ctx, id, full = false, "Litros (parcial)"))
            } else {
                b.setContentTitle("${m.kind.label} guardado: ${Format.eur(m.amount)}")
                    .setContentText("${m.merchant}. Puedes cambiarlo en Combustible > Gastos.")
            }
            runCatching { NotificationManagerCompat.from(ctx).notify(notificationId(id), b.build()) }
        }

        private fun litersAction(ctx: Context, id: String, full: Boolean, label: String): NotificationCompat.Action {
            val intent = Intent(ctx, LitersReplyReceiver::class.java).setAction(ACTION_LITERS)
                .putExtra(EXTRA_ID, id).putExtra(EXTRA_FULL, full)
            val pi = PendingIntent.getBroadcast(
                ctx, notificationId(id) * 2 + if (full) 1 else 0, intent,
                // La respuesta escrita llega en el intent: tiene que ser mutable.
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val input = RemoteInput.Builder(KEY_LITERS).setLabel("Litros, p. ej. 45,3").build()
            return NotificationCompat.Action.Builder(R.drawable.ic_launcher_foreground, label, pi)
                .addRemoteInput(input).setAllowGeneratedReplies(false).build()
        }

        fun notifySaved(ctx: Context, id: String, text: String) {
            if (!canNotify(ctx)) return
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Repostaje completado")
                .setContentText(text)
                .setTimeoutAfter(6_000)
                .setAutoCancel(true)
                .build()
            runCatching { NotificationManagerCompat.from(ctx).notify(notificationId(id), n) }
        }
    }
}

/** Recibe los litros escritos en la notificación y completa el repostaje. */
@AndroidEntryPoint
class LitersReplyReceiver : BroadcastReceiver() {
    @Inject lateinit var repo: GarageRepository

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(BankNotificationListener.EXTRA_ID) ?: return
        val full = intent.getBooleanExtra(BankNotificationListener.EXTRA_FULL, false)
        val typed = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(BankNotificationListener.KEY_LITERS)?.toString()
        val liters = typed?.replace(',', '.')?.filter { it.isDigit() || it == '.' }?.toDoubleOrNull()?.takeIf { it in 1.0..150.0 }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (liters == null) {
                    BankNotificationListener.notifySaved(context, id, "No he entendido «${typed ?: ""}». Ábrelo en Combustible para poner los litros.")
                } else {
                    repo.completeRefuel(id, liters, full)
                    val r = repo.refuel(id)
                    val price = r?.pricePerLiter?.let { " · " + String.format(java.util.Locale.forLanguageTag("es-ES"), "%.3f €/L", it) } ?: ""
                    BankNotificationListener.notifySaved(context, id, "${Format.one(liters)} L${if (full) " (lleno)" else ""}$price")
                }
            } finally {
                pending.finish()
            }
        }
    }
}
