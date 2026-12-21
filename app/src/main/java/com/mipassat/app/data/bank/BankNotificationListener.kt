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
import com.mipassat.app.data.prices.Fuel
import com.mipassat.app.data.prices.PriceHistory
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.data.repository.RefuelCompletion
import com.mipassat.app.data.settings.FuelType
import com.mipassat.app.data.settings.SettingsRepository
import com.mipassat.app.domain.Preauthorization
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

/**
 * Lee las notificaciones de las apps de los bancos (con el permiso de "Acceso a notificaciones"
 * que se da en Ajustes de Android). Si es un pago en una gasolinera (lo confirma el GPS con la
 * lista del Ministerio, ver [StationCheck]), guarda el repostaje con los litros pendientes y
 * pregunta los litros con una notificación que se contesta sin abrir la app.
 * Parking y peajes se guardan como gasto directamente. No se envía nada fuera del móvil.
 */
@AndroidEntryPoint
class BankNotificationListener : NotificationListenerService() {

    @Inject lateinit var repo: GarageRepository
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var stationCheck: StationCheck

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val recording = Mutex()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName || sbn.isOngoing || sbn.packageName in NOT_BANK_APPS) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        val byText = BankParser.parseNotification(title, text)
        // Un cargo sin comercio reconocible solo cuenta si el GPS te pone en una gasolinera.
        val candidate = byText ?: BankParser.parseUnknownPayment(title, text) ?: return
        scope.launch {
            if (!settings.settings.first().bankAlerts) return@launch
            val move = confirm(byText, candidate) ?: return@launch
            // El GPS tarda unos segundos: si el banco repite el aviso, que el segundo vea el primero ya guardado.
            val id = recording.withLock { repo.recordBankMove(move, "NOTIFICATION") } ?: return@launch
            notifyDetected(this@BankNotificationListener, id, move)
        }
    }

    /**
     * Parking y peajes se quedan como dice el texto. Para el combustible manda el GPS: en una
     * gasolinera se guarda (con su nombre si el texto no lo traía); con buen fijo y lejos de
     * cualquiera se descarta (era un pago de otra cosa, p. ej. la luz de Repsol); sin GPS se fía
     * del texto, y un cargo sin comercio reconocible se descarta.
     */
    private suspend fun confirm(byText: BankMove?, candidate: BankMove): BankMove? {
        if (byText != null && byText.kind != BankKind.FUEL) return byText
        return when (val at = stationCheck.check()) {
            is AtStation.Yes -> if (candidate.merchant == "Gasolinera") {
                candidate.copy(merchant = BankParser.stationName(at.station.brand))
            } else candidate
            AtStation.No -> null
            AtStation.Unknown -> byText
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

        /** Mensajería, correo y redes: hablan de dinero y gasolina, pero no son avisos del banco. */
        private val NOT_BANK_APPS = setOf(
            "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.telegram.messenger.web",
            "org.thoughtcrime.securesms", "com.facebook.orca", "com.facebook.katana", "com.instagram.android",
            "com.discord", "com.twitter.android", "com.zhiliaoapp.musically", "com.snapchat.android",
            "com.google.android.gm", "com.microsoft.office.outlook", "com.yahoo.mobile.client.android.mail",
            "ch.protonmail.android", "com.samsung.android.email.provider", "com.google.android.apps.dynamite",
            "com.microsoft.teams", "com.Slack", "com.linkedin.android", "com.wallapop", "com.amazon.mShop.android.shopping",
        )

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
                val preauth = Preauthorization.looksLikePreauth(m.amount)
                val text = if (preauth) {
                    "Parece una preautorización: el banco retiene ${Format.eur(m.amount)} y luego cobra lo echado. " +
                        "Escribe litros y euros, p. ej. «32,5 47,40» (si solo pones litros, lo estimo con tu último precio)."
                } else {
                    "¿Cuántos litros has echado? Contesta aquí mismo (puedes añadir los euros: «32,5 47,40»)."
                }
                b.setContentTitle("Repostaje en ${m.merchant}: ${Format.eur(m.amount)}")
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .addAction(litersAction(ctx, id, full = true, "Litros (lleno)", preauth))
                    .addAction(litersAction(ctx, id, full = false, "Litros (parcial)", preauth))
            } else {
                b.setContentTitle("${m.kind.label} guardado: ${Format.eur(m.amount)}")
                    .setContentText("${m.merchant}. Puedes cambiarlo en Combustible > Gastos.")
            }
            runCatching { NotificationManagerCompat.from(ctx).notify(notificationId(id), b.build()) }
        }

        private fun litersAction(ctx: Context, id: String, full: Boolean, label: String, preauth: Boolean): NotificationCompat.Action {
            val intent = Intent(ctx, LitersReplyReceiver::class.java).setAction(ACTION_LITERS)
                .putExtra(EXTRA_ID, id).putExtra(EXTRA_FULL, full)
            val pi = PendingIntent.getBroadcast(
                ctx, notificationId(id) * 2 + if (full) 1 else 0, intent,
                // La respuesta escrita llega en el intent: tiene que ser mutable.
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val hint = if (preauth) "Litros y €, p. ej. 32,5 47,40" else "Litros, p. ej. 45,3 (y € si quieres)"
            val input = RemoteInput.Builder(KEY_LITERS).setLabel(hint).build()
            return NotificationCompat.Action.Builder(R.drawable.ic_launcher_foreground, label, pi)
                .addRemoteInput(input).setAllowGeneratedReplies(false).build()
        }

        fun notifySaved(ctx: Context, id: String, text: String, title: String = "Repostaje completado", timeoutMs: Long = 6_000) {
            if (!canNotify(ctx)) return
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setTimeoutAfter(timeoutMs)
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
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var history: PriceHistory

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(BankNotificationListener.EXTRA_ID) ?: return
        val full = intent.getBooleanExtra(BankNotificationListener.EXTRA_FULL, false)
        val typed = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(BankNotificationListener.KEY_LITERS)?.toString()
        val reply = Preauthorization.parseReply(typed)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (reply == null) {
                    BankNotificationListener.notifySaved(context, id, "No he entendido «${typed ?: ""}». Ábrelo en Combustible para poner los litros.")
                } else {
                    val (liters, paid) = reply
                    val c = repo.completeRefuel(id, liters, full, paid, fallbackPrice())
                    if (c != null) {
                        val (title, text) = summary(c, liters, full)
                        BankNotificationListener.notifySaved(context, id, text, title, 12_000)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    /** Precio del día en el histórico (favorita o mínimo de la zona) por si no hay repostajes recientes. */
    private suspend fun fallbackPrice(): Double? = runCatching {
        val fuel = if (settings.settings.first().fuelType == FuelType.DIESEL) Fuel.DIESEL else Fuel.G95
        history.days(fuel).lastOrNull { it.favorite != null || it.areaMin != null }?.let { it.favorite ?: it.areaMin }
    }.getOrNull()

    private fun summary(c: RefuelCompletion, liters: Double, full: Boolean): Pair<String, String> {
        val es = java.util.Locale.forLanguageTag("es-ES")
        val head = "${Format.one(liters)} L${if (full) " (lleno)" else ""}"
        val s = c.settlement
            ?: return "Falta el importe real" to
                "$head. El banco retuvo ${Format.eur(c.charged)} y no tengo un precio para estimarlo: pon el importe en Combustible."
        val price = c.refuel.pricePerLiter?.let { " · " + String.format(es, "%.3f €/L", it) } ?: ""
        val total = when {
            s.estimated -> " · total ${Format.eur(s.total)} estimado (el banco retuvo ${Format.eur(s.preauth ?: c.charged)}; corrígelo en Combustible si no cuadra)"
            s.preauth != null -> " · total ${Format.eur(s.total)} (el banco retuvo ${Format.eur(s.preauth)})"
            s.adjusted -> " · total ${Format.eur(s.total)}"
            else -> ""
        }
        return "Repostaje completado" to "$head$price$total"
    }
}
