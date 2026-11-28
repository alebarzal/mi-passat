package com.mipassat.app.feature.maintenance

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mipassat.app.data.local.MaintenanceEntity
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.domain.MaintenanceCalculator
import com.mipassat.app.domain.MaintenanceStatus
import com.mipassat.app.domain.Status
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import javax.inject.Inject

data class MaintenanceUi(
    /** Ordenados por urgencia: vencidos, próximos, al día y sin datos. */
    val statuses: List<MaintenanceStatus>,
    val records: List<MaintenanceEntity>,
    val currentKm: Int?,
)

/** Datos propios de los neumáticos (el eje va en el tipo: delanteros o traseros). */
@Serializable
data class TireDetails(val brand: String? = null, val size: String? = null)

private val json = Json { ignoreUnknownKeys = true }
fun TireDetails.toJson(): String = json.encodeToString(TireDetails.serializer(), this)
fun tireDetailsOf(e: MaintenanceEntity): TireDetails? =
    e.detailsJson?.let { runCatching { json.decodeFromString(TireDetails.serializer(), it) }.getOrNull() }

@HiltViewModel
class MaintenanceViewModel @Inject constructor(
    private val repo: GarageRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    val ui: StateFlow<MaintenanceUi?> = repo.data.map { d ->
        val order = listOf(Status.OVERDUE, Status.SOON, Status.OK, Status.UNKNOWN)
        MaintenanceUi(
            statuses = MaintenanceCalculator.compute(d.maintenance, d.intervals, d.currentKm)
                .sortedWith(compareBy({ order.indexOf(it.status) }, { -(it.progress ?: 0.0) })),
            records = d.maintenance,
            currentKm = d.currentKm,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun save(item: MaintenanceEntity) = viewModelScope.launch { repo.saveMaintenance(item) }

    fun delete(item: MaintenanceEntity) = viewModelScope.launch {
        repo.deleteMaintenance(item.id)
    }

    fun saveInterval(type: String, km: Int?, months: Int?) = viewModelScope.launch { repo.saveInterval(type, km, months) }

    /**
     * Copia la foto del ticket a la carpeta privada de la app (sobrevive aunque se borre de la galería
     * y en la fase 5 se sube a Supabase Storage). Devuelve la ruta del archivo.
     */
    suspend fun importTicket(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.filesDir, "tickets").apply { mkdirs() }
            val out = File(dir, "${UUID.randomUUID()}.jpg")
            context.contentResolver.openInputStream(uri)!!.use { input -> out.outputStream().use { input.copyTo(it) } }
            out.absolutePath
        }.getOrNull()
    }
}
