package com.mipassat.app.feature.fuel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mipassat.app.data.local.ExpenseEntity
import com.mipassat.app.data.local.RefuelEntity
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.data.settings.FuelType
import com.mipassat.app.domain.FuelEstimate
import com.mipassat.app.domain.FuelModel
import com.mipassat.app.domain.FuelStats
import com.mipassat.app.domain.FuelStatsCalculator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

data class FuelUi(
    /** Del más reciente al más antiguo. */
    val refuels: List<RefuelEntity>,
    val expenses: List<ExpenseEntity>,
    val estimate: FuelEstimate,
    val stats: FuelStats,
    val currentKm: Int?,
    val fuelType: FuelType,
    /** Gasolineras ya usadas, de la más frecuente a la menos (sugerencias del formulario). */
    val stations: List<String>,
    /** Último repostaje con km: para avisar si se teclean menos km que entonces. */
    val lastKm: Int?,
)

@HiltViewModel
class FuelViewModel @Inject constructor(private val repo: GarageRepository) : ViewModel() {

    val ui: StateFlow<FuelUi?> = repo.data.map { d ->
        val today = LocalDate.now()
        val estimate = FuelModel.estimate(
            refuels = d.refuels,
            capacityL = d.settings.tankCapacityL,
            anchorLevel = d.settings.fuelAnchorLevel,
            anchorDay = d.settings.fuelAnchorDate,
            today = today.toEpochDay(),
            defaultLitersPer100 = d.settings.defaultLitersPer100, dashboardPer100 = d.settings.dashboardPer100,
            drives = d.drives,
        )
        FuelUi(
            refuels = d.refuels.sortedWith(compareByDescending<RefuelEntity> { it.date }.thenByDescending { it.updatedAt }),
            expenses = d.expenses.sortedByDescending { it.date },
            estimate = estimate,
            stats = FuelStatsCalculator.compute(d.refuels, d.maintenance, d.expenses, today),
            currentKm = d.currentKm,
            fuelType = d.settings.fuelType,
            stations = d.refuels.mapNotNull { it.station?.trim()?.takeIf(String::isNotEmpty) }
                .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key },
            lastKm = d.refuels.mapNotNull { it.odometerKm }.maxOrNull(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun saveRefuel(r: RefuelEntity) = viewModelScope.launch { repo.saveRefuel(r) }
    fun deleteRefuel(r: RefuelEntity) = viewModelScope.launch { repo.deleteRefuel(r.id) }
    fun saveExpense(e: ExpenseEntity) = viewModelScope.launch { repo.saveExpense(e) }
    fun deleteExpense(e: ExpenseEntity) = viewModelScope.launch { repo.deleteExpense(e.id) }
}
