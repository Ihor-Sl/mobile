package ua.kpi.tv32.reservecontrol.data.telemetry

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import ua.kpi.tv32.reservecontrol.domain.calc.AlarmEvaluator
import ua.kpi.tv32.reservecontrol.domain.model.AlarmLevel
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory
import ua.kpi.tv32.reservecontrol.domain.model.AlertOrigin
import ua.kpi.tv32.reservecontrol.domain.model.LiveState
import ua.kpi.tv32.reservecontrol.domain.model.Thresholds
import ua.kpi.tv32.reservecontrol.domain.repository.AlertCenter
import ua.kpi.tv32.reservecontrol.domain.repository.SettingsRepository
import ua.kpi.tv32.reservecontrol.domain.repository.TelemetryRepository

/**
 * Перетворює порушення порогів на тривоги. Тривога створюється один раз — у момент появи порушення;
 * доки воно триває, повторних сповіщень немає.
 */
class AlertMonitor(
    private val telemetry: TelemetryRepository,
    private val settings: SettingsRepository,
    private val center: AlertCenter,
    /** Моніторинг працює, лише поки застосунок на екрані. */
    private val active: Flow<Boolean>,
    private val periodMs: Long = 1_000,
) {
    private val firing = mutableSetOf<String>()

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    fun start(scope: CoroutineScope) = scope.launch {
        active.flatMapLatest { on -> if (on) telemetry.live else emptyFlow() }
            .sample(periodMs)
            .combine(settings.thresholds) { live, thresholds -> live to thresholds }
            .collect { (live, thresholds) -> check(live, thresholds) }
    }

    suspend fun check(live: Map<String, LiveState>, thresholds: Thresholds) {
        val current = mutableSetOf<String>()
        live.values.forEach { state ->
            val config = telemetry.configs.value[state.facilityId] ?: return@forEach
            AlarmEvaluator.evaluate(state, config, thresholds).forEach { alarm ->
                val key = "${state.facilityId}:${alarm.code}:${alarm.level.name}"
                current += key
                if (key !in firing) {
                    center.raise(
                        key = key,
                        category = if (alarm.level == AlarmLevel.CRITICAL) AlertCategory.ALARM else AlertCategory.WARNING,
                        title = config.name,
                        text = alarm.message,
                        origin = AlertOrigin.TELEMETRY,
                        facilityId = state.facilityId,
                    )
                }
            }
        }
        firing.clear()
        firing += current
    }
}
