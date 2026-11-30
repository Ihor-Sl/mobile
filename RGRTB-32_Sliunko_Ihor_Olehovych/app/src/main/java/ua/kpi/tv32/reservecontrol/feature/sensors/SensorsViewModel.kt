package ua.kpi.tv32.reservecontrol.feature.sensors

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.data.device.SensorSource
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory
import ua.kpi.tv32.reservecontrol.domain.model.AlertOrigin
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.repository.AlertCenter
import ua.kpi.tv32.reservecontrol.domain.repository.SettingsRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.domain.sensor.ChannelStats
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorChannel
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorLevel
import ua.kpi.tv32.reservecontrol.domain.sensor.SensorRules
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel

data class SensorCard(
    val channel: SensorChannel,
    val available: Boolean,
    val stats: ChannelStats,
    val threshold: Double,
    val level: SensorLevel,
    val loadPercent: Double,
)

data class SensorsUiState(
    val cards: List<SensorCard> = emptyList(),
    val sites: List<Site> = emptyList(),
    val siteId: String? = null,
    /** Під час обходу перевищення порогу створює тривогу для вибраного об'єкта. */
    val inspecting: Boolean = false,
    val raised: Int = 0,
)

@OptIn(ExperimentalCoroutinesApi::class)
class SensorsViewModel(
    private val source: SensorSource,
    private val settings: SettingsRepository,
    sites: SiteRepository,
    private val center: AlertCenter,
) : MessageViewModel() {
    private val available = SensorChannel.entries.filter(source::isAvailable).toSet()
    private val control = MutableStateFlow(Control())
    private val firing = mutableSetOf<SensorChannel>()

    private data class Control(val siteId: String? = null, val inspecting: Boolean = false, val raised: Int = 0)

    private val stats: Flow<Map<SensorChannel, ChannelStats>> =
        merge(*available.map { source.samples(it).catch { } }.toTypedArray())
            .scan(emptyMap()) { acc, sample -> acc + (sample.channel to (acc[sample.channel] ?: ChannelStats()).accept(sample)) }

    val state: StateFlow<SensorsUiState> = combine(stats, settings.sensorThresholds, sites.sites, control) { all, thresholds, list, c ->
        val cards = SensorChannel.entries.map { ch ->
            val s = all[ch] ?: ChannelStats()
            val threshold = thresholds[ch] ?: ch.defaultThreshold
            SensorCard(
                ch,
                ch in available,
                s,
                threshold,
                SensorRules.level(ch, s.last, threshold),
                s.last?.let { SensorRules.loadPercent(ch, it, threshold) } ?: 0.0,
            )
        }
        SensorsUiState(cards, list, c.siteId ?: list.firstOrNull()?.id, c.inspecting, c.raised)
    }.onEach(::checkAlarms).stateIn(viewModelScope, SharingStarted.WhileSubscribed(2_000), SensorsUiState())

    fun selectSite(id: String) = control.update { it.copy(siteId = id) }

    fun setInspecting(value: Boolean) {
        firing.clear()
        control.update { it.copy(inspecting = value, raised = 0) }
    }

    fun setThreshold(channel: SensorChannel, value: Double) = launchSafely { settings.setSensorThreshold(channel, value) }

    private suspend fun checkAlarms(s: SensorsUiState) {
        if (!s.inspecting) return
        val site = s.sites.firstOrNull { it.id == s.siteId } ?: return
        s.cards.forEach { card ->
            if (card.level != SensorLevel.ALARM) {
                if (card.level == SensorLevel.NORMAL) firing -= card.channel
                return@forEach
            }
            if (!firing.add(card.channel)) return@forEach
            val alert = center.raise(
                key = "${site.id}:sensor:${card.channel.name}",
                category = AlertCategory.WARNING,
                title = site.facility.name,
                text = "${card.channel.label}: ${card.stats.last?.fmt(2)} ${card.channel.unit} (поріг ${card.threshold.fmt()})",
                origin = AlertOrigin.SENSOR,
                facilityId = site.id,
            )
            if (alert != null) control.update { it.copy(raised = it.raised + 1) }
        }
    }
}
