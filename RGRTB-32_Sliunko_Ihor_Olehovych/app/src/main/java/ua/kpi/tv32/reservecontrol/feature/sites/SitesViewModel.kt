package ua.kpi.tv32.reservecontrol.feature.sites

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import ua.kpi.tv32.reservecontrol.data.device.LocationSource
import ua.kpi.tv32.reservecontrol.domain.calc.SiteFilter
import ua.kpi.tv32.reservecontrol.domain.calc.SiteItem
import ua.kpi.tv32.reservecontrol.domain.calc.SiteQuery
import ua.kpi.tv32.reservecontrol.domain.model.GeoPoint
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.Readiness
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel

data class SitesUiState(
    val loading: Boolean = true,
    val items: List<SiteItem> = emptyList(),
    val total: Int = 0,
    val pending: Int = 0,
    val query: SiteQuery = SiteQuery(),
    val selectedId: String? = null,
    val location: GeoPoint? = null,
    val locationError: Boolean = false,
    /** Найближчий об'єкт із працездатним резервом. */
    val nearest: SiteItem? = null,
)

data class SyncUiState(val running: Boolean = false, val retry: String? = null)

@OptIn(ExperimentalCoroutinesApi::class)
class SitesViewModel(private val sites: SiteRepository, private val locationSource: LocationSource) : MessageViewModel() {
    private val query = MutableStateFlow(SiteQuery())
    private val selected = MutableStateFlow<String?>(null)
    private val granted = MutableStateFlow(false)

    private data class Position(val point: GeoPoint? = null, val error: Boolean = false)

    // Геолокація запитується лише після надання дозволу; збій GPS не зупиняє екран
    private val position: Flow<Position> = granted.flatMapLatest { ok ->
        if (!ok) flowOf(Position())
        else locationSource.updates().map { Position(it) }.onStart { emit(Position()) }.catch { emit(Position(error = true)) }
    }

    val state: StateFlow<SitesUiState> = combine(sites.sites, query, selected, position) { all, q, sel, pos ->
        val items = SiteFilter.items(all, pos.point)
        val filtered = SiteFilter.apply(items, q)
        SitesUiState(
            loading = false,
            items = filtered,
            total = all.size,
            pending = all.count { it.facility.pendingSync },
            query = q,
            selectedId = sel?.takeIf { id -> filtered.any { it.site.id == id } },
            location = pos.point,
            locationError = pos.error,
            nearest = items.filter { it.distanceKm != null && it.facility.status != PowerStatus.FAULT && it.assessment.readiness != Readiness.CRITICAL }
                .minByOrNull { it.distanceKm!! },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SitesUiState())

    private val _sync = MutableStateFlow(SyncUiState())
    val sync: StateFlow<SyncUiState> = _sync

    fun onQuery(value: SiteQuery) { query.value = value }

    fun onText(text: String) = query.update { it.copy(text = text) }

    fun select(id: String?) { selected.value = id }

    fun onPermission(value: Boolean) { granted.value = value }

    fun synchronize() {
        if (_sync.value.running) return
        _sync.value = SyncUiState(running = true)
        launchSafely(onError = { notify("${it.title}: ${it.message}", "Повторити", ::synchronize) }) {
            val report = sites.sync { r -> _sync.value = SyncUiState(true, "Спроба ${r.attempt} з ${r.maxAttempts}: ${r.error.title}. Повтор через ${r.delayMs / 1000} с") }
            notify("Синхронізовано: надіслано ${report.pushed}, додано ${report.added}, оновлено ${report.updated}")
        }.invokeOnCompletion { _sync.value = SyncUiState() }
    }
}
