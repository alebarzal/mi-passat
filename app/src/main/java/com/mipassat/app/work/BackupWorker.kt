package com.mipassat.app.work

import android.content.Context
import android.net.Uri
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mipassat.app.data.backup.BackupManager
import com.mipassat.app.data.settings.SettingsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Copia de seguridad automática: una vez al día escribe el garaje en la carpeta elegida en Ajustes
 * (mi-passat-copia-AAAA-MM-DD.json, se guardan las 7 últimas). Sin carpeta elegida no hace nada.
 */
@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val backup: BackupManager,
    private val settings: SettingsRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val folder = settings.settings.first().backupFolder ?: return Result.success()
        return runCatching { backup.writeToFolder(Uri.parse(folder)) }
            .fold(
                onSuccess = { settings.setLastBackupAt(System.currentTimeMillis()); Result.success() },
                // La carpeta puede haber desaparecido o perdido el permiso: se reintenta más tarde.
                onFailure = { if (runAttemptCount < 3) Result.retry() else Result.failure() },
            )
    }

    companion object {
        private const val PERIODIC = "copia-diaria"
        private const val NOW = "copia-ahora"

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.DAYS).build(),
            )
        }

        /** Una copia ya (al elegir carpeta o con el botón "Copiar ahora"). */
        fun runNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<BackupWorker>().build())
        }
    }
}
