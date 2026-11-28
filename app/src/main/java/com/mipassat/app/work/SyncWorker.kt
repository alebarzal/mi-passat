package com.mipassat.app.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mipassat.app.data.sync.SyncException
import com.mipassat.app.data.sync.SyncManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/** Sincroniza con Supabase: cada 30 min con conexión y poco después de cada cambio en el móvil. */
@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sync: SyncManager,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!sync.isConfigured()) return Result.success()
        return runCatching { sync.sync() }.fold(
            onSuccess = { Result.success() },
            // Un error del servidor (clave, tablas) no se arregla reintentando; la red sí.
            onFailure = { if (it is SyncException || runAttemptCount >= 5) Result.failure() else Result.retry() },
        )
    }

    companion object {
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "sincronizar", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES).setConstraints(online).build(),
            )
        }

        /** Sincroniza pronto (tras un cambio, con un pequeño margen para agrupar varios). */
        fun soon(context: Context, delaySeconds: Long = 5) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "sincronizar-ya", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online)
                    .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build(),
            )
        }
    }
}
