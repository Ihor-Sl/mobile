package ua.kpi.tv32.reservecontrol.feature.sites

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import ua.kpi.tv32.reservecontrol.domain.calc.ReserveAssessment
import ua.kpi.tv32.reservecontrol.domain.calc.ReserveAssessor
import ua.kpi.tv32.reservecontrol.domain.model.AtsStage
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.ReserveUnit
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.repository.AttachmentRepository
import ua.kpi.tv32.reservecontrol.domain.repository.JournalRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.domain.repository.TelemetryRepository
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel

data class SiteDetailsUiState(
    val loading: Boolean = true,
    val site: Site? = null,
    val assessment: ReserveAssessment? = null,
    val criticalOnly: Boolean = false,
    val stage: AtsStage? = null,
    val events: List<OutageEvent> = emptyList(),
    val attachments: Int = 0,
    val deleted: Boolean = false,
)

class SiteDetailsViewModel(
    private val id: String,
    private val sites: SiteRepository,
    telemetry: TelemetryRepository,
    journal: JournalRepository,
    attachments: AttachmentRepository,
) : MessageViewModel() {
    private val criticalOnly = MutableStateFlow(false)
    private val deleted = MutableStateFlow(false)

    private val stage = telemetry.live.map { it[id]?.stage }.distinctUntilChanged()
    private val related = combine(journal.events, attachments.attachments(id)) { events, files ->
        events.filter { it.facilityId == id }.take(RECENT) to files.size
    }

    val state: StateFlow<SiteDetailsUiState> = combine(
        sites.site(id),
        criticalOnly,
        stage,
        related,
        deleted,
    ) { site, critical, st, (events, files), gone ->
        SiteDetailsUiState(
            loading = false,
            site = site,
            assessment = site?.let { ReserveAssessor.assess(it, criticalOnly = critical) },
            criticalOnly = critical,
            stage = st,
            events = events,
            attachments = files,
            deleted = gone,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteDetailsUiState())

    fun setCriticalOnly(value: Boolean) { criticalOnly.value = value }

    /** Заправлення: рівень палива збільшується до повного бака або на [liters]. */
    fun refuel(unit: ReserveUnit, liters: Double) = launchSafely {
        val level = (unit.fuelL + liters).coerceIn(0.0, unit.tankL)
        val synced = sites.saveUnit(unit.copy(fuelL = level))
        notify(if (synced) "Рівень палива оновлено" else "Збережено на пристрої, буде передано пізніше")
    }

    fun deleteUnit(unit: ReserveUnit) = launchSafely {
        sites.deleteUnit(unit)
        notify("Джерело ${unit.inventory} видалено", "Скасувати") { launchSafely { sites.saveUnit(unit.copy(id = 0)) } }
    }

    fun delete() = launchSafely {
        sites.delete(id)
        deleted.value = true
    }

    private companion object {
        const val RECENT = 5
    }
}
