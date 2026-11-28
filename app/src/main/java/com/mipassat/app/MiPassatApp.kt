package com.mipassat.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.feature.widget.MiPassatWidget
import com.mipassat.app.work.BackupWorker
import com.mipassat.app.work.MaintenanceReminderWorker
import com.mipassat.app.work.SyncWorker
import com.mipassat.app.work.UpdateCheckWorker
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Punto de entrada de la aplicación. Inicializa Hilt y configura WorkManager
 * para que los Workers (recordatorios, sincronización) reciban dependencias inyectadas.
 */
@HiltAndroidApp
class MiPassatApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var garage: GarageRepository

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        MaintenanceReminderWorker.ensureChannel(this)
        MaintenanceReminderWorker.schedule(this)
        UpdateCheckWorker.schedule(this)
        BackupWorker.schedule(this)
        com.mipassat.app.work.PriceWatchWorker.schedule(this)
        com.mipassat.app.data.bank.BankNotificationListener.ensureChannel(this)
        // El widget se redibuja cada vez que cambia algún dato (repostaje, mantenimiento, km...).
        scope.launch {
            MiPassatWidget.refresh(this@MiPassatApp)
            garage.data.drop(1).debounce(800).collect { MiPassatWidget.refresh(this@MiPassatApp) }
        }
        // ...y al aparcar o empezar/terminar un viaje.
        scope.launch { garage.parking.drop(1).debounce(800).collect { MiPassatWidget.refresh(this@MiPassatApp) } }
        scope.launch {
            com.mipassat.app.feature.trip.TripTracker.state.map { it != null }.distinctUntilChanged().drop(1)
                .collect { MiPassatWidget.refresh(this@MiPassatApp) }
        }
        // Sincronización con Supabase (si está configurada): al abrir, cada 30 min y tras cada cambio.
        SyncWorker.schedule(this)
        SyncWorker.soon(this, 1)
        scope.launch { garage.data.drop(1).debounce(3_000).collect { SyncWorker.soon(this@MiPassatApp) } }
    }
}
