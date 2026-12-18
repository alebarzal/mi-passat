package com.mipassat.app.feature.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mipassat.app.core.util.Format
import com.mipassat.app.data.repository.GarageData
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.data.settings.FuelType
import com.mipassat.app.data.settings.SettingsRepository
import com.mipassat.app.domain.CarZone
import com.mipassat.app.domain.FuelEstimate
import com.mipassat.app.domain.FuelModel
import com.mipassat.app.domain.MaintenanceCalculator
import com.mipassat.app.domain.MaintenanceStatus
import com.mipassat.app.domain.MaintenanceType
import com.mipassat.app.domain.Status
import com.mipassat.app.feature.dashboard.car3d.Callout
import com.mipassat.app.feature.dashboard.car3d.EnginePart
import com.mipassat.app.feature.dashboard.car3d.Hotspot
import com.mipassat.app.feature.maintenance.remainingText
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject

data class DashboardState(
    val loading: Boolean = true,
    val plate: String = SettingsRepository.DEFAULT_PLATE,
    val currentKm: Int? = null,
    val fuel: FuelEstimate? = null,
    val nextMaintenance: MaintenanceStatus? = null,
    val monthSpend: Double = 0.0,
    val zoneStatus: Map<CarZone, Status> = emptyMap(),
    val callouts: List<Callout> = emptyList(),
    val needsSetup: Boolean = false,
    val focused: Hotspot? = null,
    val refuelSweep: Int = 0,
    /** Lo que se enseña al abrir la puerta del conductor: filtro de habitáculo y revisión general. */
    val interior: List<Pair<String, Status>> = emptyList(),
    /** Lo que se revisa con el capó abierto, pieza a pieza. */
    val engineBay: List<BayItem> = emptyList(),
    /** Pieza del vano elegida (en el 3D o en la lista), o null. */
    val selectedPart: EnginePart? = null,
    /** Neumáticos de la tarjeta (los últimos cambiados) para abrir su ficha. */
    val tireType: MaintenanceType? = null,
    /** Documento que antes vence (ITV, seguro, impuesto) para la tarjeta de la matrícula. */
    val nextDocumentType: MaintenanceType? = null,
)

/** Una pieza del vano motor con el estado de su mantenimiento. */
data class BayItem(val part: EnginePart, val status: MaintenanceStatus)

@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val repo: GarageRepository,
    private val settings: SettingsRepository,
) : ViewModel() {

    private val focused = MutableStateFlow<Hotspot?>(null)
    private val sweep = MutableStateFlow(0)
    private val part = MutableStateFlow<EnginePart?>(null)
    private var lastRefuelCount = -1

    init {
        viewModelScope.launch {
            settings.ensureGarageId()
            // Primera vez con esta versión y la app vacía: datos de ejemplo para verla llena.
            if (settings.consumeDemoOffer() && repo.isEmpty()) repo.loadDemo()
        }
    }

    val state: StateFlow<DashboardState> = combine(repo.data, focused, sweep, part) { data, f, s, p -> build(data, f, s, p) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardState())

    fun focus(h: Hotspot) { focused.value = h; part.value = null }
    fun clearFocus() { focused.value = null; part.value = null }

    /** Elige una pieza del vano (abre el capó si no lo estaba); tocar la misma la suelta. */
    fun selectPart(p: EnginePart?) {
        if (p != null) focused.value = Hotspot.HOOD
        part.value = if (p == part.value) null else p
    }

    /** Datos iniciales: km actuales y nivel aproximado del depósito. */
    fun saveSetup(km: Int?, fuelLevel: Float) = viewModelScope.launch {
        // Los km son opcionales: se pueden poner después en Ajustes.
        km?.let { repo.setOdometer(it) }
        settings.setFuelAnchor(fuelLevel.toDouble(), LocalDate.now().toEpochDay())
    }

    private fun build(d: GarageData, f: Hotspot?, s: Int, p: EnginePart?): DashboardState {
        val today = LocalDate.now()
        val km = d.currentKm
        val defaultL100 = d.settings.defaultLitersPer100
        val fuel = FuelModel.estimate(
            refuels = d.refuels,
            capacityL = d.settings.tankCapacityL,
            anchorLevel = d.settings.fuelAnchorLevel,
            anchorDay = d.settings.fuelAnchorDate,
            today = today.toEpochDay(),
            defaultLitersPer100 = defaultL100,
            drives = d.drives,
            dashboardPer100 = d.settings.dashboardPer100,
        )
        val statuses = MaintenanceCalculator.compute(d.maintenance, d.intervals, km, today)
        val next = statuses.filter { it.progress != null }.maxByOrNull { it.progress!! }

        val monthStart = today.withDayOfMonth(1).toEpochDay()
        val monthSpend = d.refuels.filter { it.date >= monthStart }.sumOf { it.total } +
            d.maintenance.filter { it.date >= monthStart }.sumOf { it.cost ?: 0.0 } +
            d.expenses.filter { it.date >= monthStart }.sumOf { it.amount }

        val fuelStatus = when {
            fuel.levelNow == null -> Status.UNKNOWN
            fuel.levelNow < 0.12 -> Status.OVERDUE
            fuel.levelNow < 0.25 -> Status.SOON
            else -> Status.OK
        }
        val bay = EnginePart.entries.map { part -> BayItem(part, statuses.first { it.type == part.type }) }
        val zones = CarZone.entries.associateWith { MaintenanceCalculator.zoneStatus(statuses, it) }
            .toMutableMap().apply {
                this[CarZone.FUEL] = fuelStatus
                // El punto del capó resume todo el vano (el líquido de frenos también se mira ahí).
                this[CarZone.ENGINE] = worst(bay.map { it.status.status } + getValue(CarZone.ENGINE))
            }

        // Lanza el barrido de luz cuando aparece un repostaje nuevo.
        if (lastRefuelCount >= 0 && d.refuels.size > lastRefuelCount) sweep.value = s + 1
        lastRefuelCount = d.refuels.size

        return DashboardState(
            loading = false,
            plate = d.settings.plate,
            currentKm = km,
            fuel = fuel,
            nextMaintenance = next,
            monthSpend = monthSpend,
            zoneStatus = zones,
            callouts = callouts(statuses, fuel, fuelStatus, km, d.settings.plate),
            needsSetup = km == null && fuel.levelNow == null,
            focused = f,
            refuelSweep = s,
            engineBay = bay,
            tireType = statuses.filter { it.type.zone == CarZone.TIRES && it.last != null }.maxByOrNull { it.last!!.date }?.type,
            nextDocumentType = statuses.filter { it.type.zone == CarZone.DOCUMENTS && it.dueDate != null }.minByOrNull { it.dueDate!! }?.type,
            selectedPart = p.takeIf { f == Hotspot.HOOD },
            interior = statuses.filter { it.type == MaintenanceType.FILTRO_HABITACULO || it.type == MaintenanceType.REVISION }
                .map { "${it.type.label}: ${remainingText(it).replaceFirstChar { c -> c.lowercase() }}" to it.status },
        )
    }

    private fun worst(s: List<Status>): Status = when {
        Status.OVERDUE in s -> Status.OVERDUE
        Status.SOON in s -> Status.SOON
        Status.OK in s -> Status.OK
        else -> Status.UNKNOWN
    }

    private fun callouts(st: List<MaintenanceStatus>, fuel: FuelEstimate, fuelStatus: Status, km: Int?, plate: String): List<Callout> {
        val tires = st.filter { it.type == MaintenanceType.NEUMATICOS_DELANTEROS || it.type == MaintenanceType.NEUMATICOS_TRASEROS }
            .filter { it.last != null }.maxByOrNull { it.last!!.date }
        val oil = st.first { it.type == MaintenanceType.ACEITE }
        return listOf(
            Callout(
                CarZone.ENGINE, "Motor · aceite",
                oil.last?.let { Format.date(it.date) } ?: "Sin registro",
                oil.kmLeft?.let { if (it >= 0) "Faltan ${Format.km(it)} km" else "Pasado ${Format.km(-it)} km" }
                    ?: oil.dueDate?.let { "Antes del ${Format.date(it)}" } ?: "Toca para añadir",
                oil.status,
            ),
            Callout(
                CarZone.TIRES, "Neumáticos",
                tires?.last?.let { Format.date(it.date) } ?: "Sin registro",
                tires?.last?.odometerKm?.let { "A los ${Format.km(it)} km" } ?: "Toca para ver historial",
                MaintenanceCalculator.zoneStatus(st, CarZone.TIRES),
            ),
            Callout(
                CarZone.FUEL, "Depósito",
                fuel.levelNow?.let { "${(it * 100).toInt()} % · ${"%.0f".format(fuel.litersNow)} L" } ?: "Sin datos",
                fuel.nextRefuelDay?.let { d ->
                    val days = ChronoUnit.DAYS.between(LocalDate.now(), LocalDate.ofEpochDay(d))
                    if (days <= 0) "Reposta hoy" else "Repostar en ~$days días"
                } ?: "Indica el nivel en Ajustes",
                fuelStatus,
            ),
            Callout(CarZone.DOCUMENTS, plate, km?.let { "${Format.km(it)} km" } ?: "— km", "VW Passat B8 · 2015", Status.UNKNOWN),
        )
    }
}
