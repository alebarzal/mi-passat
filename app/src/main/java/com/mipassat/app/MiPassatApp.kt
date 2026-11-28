package com.mipassat.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.mipassat.app.work.MaintenanceReminderWorker
import com.mipassat.app.work.UpdateCheckWorker
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

/**
 * Punto de entrada de la aplicación. Inicializa Hilt y configura WorkManager
 * para que los Workers (recordatorios, sincronización) reciban dependencias inyectadas.
 */
@HiltAndroidApp
class MiPassatApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        MaintenanceReminderWorker.ensureChannel(this)
        MaintenanceReminderWorker.schedule(this)
        UpdateCheckWorker.schedule(this)
    }
}
