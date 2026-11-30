package ua.kpi.tv32.reservecontrol.feature.journal

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import ua.kpi.tv32.reservecontrol.data.files.ExportFormat
import ua.kpi.tv32.reservecontrol.data.files.JournalCodec
import ua.kpi.tv32.reservecontrol.data.files.ParseIssue
import ua.kpi.tv32.reservecontrol.domain.calc.JournalAnalytics
import ua.kpi.tv32.reservecontrol.domain.calc.JournalQuery
import ua.kpi.tv32.reservecontrol.domain.calc.JournalStats
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.repository.JournalRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel

data class JournalUiState(
    val loading: Boolean = true,
    val query: JournalQuery = JournalQuery(),
    val events: List<OutageEvent> = emptyList(),
    val total: Int = 0,
    val stats: JournalStats? = null,
    val sites: List<Site> = emptyList(),
) {
    fun siteName(id: String) = sites.firstOrNull { it.id == id }?.facility?.name ?: id
}

/** Підсумок імпорту з переліком відхилених рядків. */
data class ImportReport(val added: Int, val duplicates: Int, val issues: List<ParseIssue>)

class JournalViewModel(
    private val journal: JournalRepository,
    sites: SiteRepository,
    private val now: () -> Long = System::currentTimeMillis,
) : MessageViewModel() {
    private val query = MutableStateFlow(JournalQuery())

    val state: StateFlow<JournalUiState> = combine(journal.events, sites.sites, query) { all, list, q ->
        val names = list.associate { it.id to it.facility.name }
        val filtered = JournalAnalytics.filter(all, q, now()) { names[it] ?: it }
        JournalUiState(false, q, filtered, all.size, JournalAnalytics.stats(filtered), list)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JournalUiState())

    private val _importing = MutableStateFlow(false)
    val importing: StateFlow<Boolean> = _importing

    private val _report = MutableStateFlow<ImportReport?>(null)
    val report: StateFlow<ImportReport?> = _report

    fun onQuery(value: JournalQuery) { query.value = value }

    fun onText(text: String) = query.update { it.copy(text = text) }

    fun delete(event: OutageEvent) = launchSafely {
        journal.delete(event.id)
        notify("Запис видалено", "Скасувати") { launchSafely { journal.restore(event) } }
    }

    fun importScada() {
        if (_importing.value) return
        _importing.value = true
        launchSafely {
            val added = journal.importFromScada()
            notify(if (added == 0) "Нових подій SCADA немає" else "Імпортовано подій SCADA: $added")
        }.invokeOnCompletion { _importing.value = false }
    }

    /** Імпорт CSV або JSON; записи для невідомих об'єктів відхиляються з поясненням. */
    fun importText(text: String) = launchSafely {
        val parsed = JournalCodec.decode(text)
        val known = state.value.sites.map { it.id }.toSet()
        val (valid, unknown) = parsed.events.partition { it.facilityId in known }
        val added = journal.import(valid)
        val issues = parsed.issues + unknown.map { ParseIssue(0, "невідомий об'єкт «${it.facilityId}»") }
        _report.value = ImportReport(added, valid.size - added, issues)
    }

    fun closeReport() { _report.value = null }

    fun export(format: ExportFormat): String = JournalCodec.encode(state.value.events, format)

    fun onExported(count: Int) = notify("Експортовано записів: $count")
}
