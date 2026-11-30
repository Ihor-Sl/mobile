package ua.kpi.tv32.reservecontrol.data.telemetry

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import ua.kpi.tv32.reservecontrol.data.local.TelemetryDao
import ua.kpi.tv32.reservecontrol.data.local.toDomain
import ua.kpi.tv32.reservecontrol.data.local.toEntity
import ua.kpi.tv32.reservecontrol.domain.calc.AtsSimulator
import ua.kpi.tv32.reservecontrol.domain.calc.EnergyHour
import ua.kpi.tv32.reservecontrol.domain.model.AtsStage
import ua.kpi.tv32.reservecontrol.domain.model.LiveState
import ua.kpi.tv32.reservecontrol.domain.model.OutageProgress
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.model.SiteConfig
import ua.kpi.tv32.reservecontrol.domain.model.TelemetryReading
import ua.kpi.tv32.reservecontrol.domain.repository.EngineEvent
import ua.kpi.tv32.reservecontrol.domain.repository.TelemetryRepository
import kotlin.math.abs

/**
 * Джерело живої телеметрії: крокує модель АВР кожного об'єкта й публікує стан як StateFlow.
 * Цикл «холодний» — працює, лише поки є підписники, тому у фоні застосунок не витрачає заряд.
 * Щоб підключити справжні контролери (REST або MQTT), достатньо іншої реалізації [TelemetryRepository].
 */
class TelemetryEngine(
    scope: CoroutineScope,
    sites: Flow<List<Site>>,
    private val dao: TelemetryDao,
    private val simulator: AtsSimulator,
    private val now: () -> Long = System::currentTimeMillis,
    private val tickMs: Long = 200,
    private val sampleMs: Long = 20_000,
) : TelemetryRepository {
    private val states = MutableStateFlow<Map<String, LiveState>>(emptyMap())
    private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 64)
    override val events: SharedFlow<EngineEvent> = _events.asSharedFlow()

    override val configs: StateFlow<Map<String, SiteConfig>> =
        sites.map { list -> list.associate { it.id to AtsSimulator.configOf(it) } }
            .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    override val live: StateFlow<Map<String, LiveState>> = flow {
        var sampledAt = now()
        while (true) {
            tick()
            emit(states.value)
            if (now() - sampledAt >= sampleMs) {
                sampledAt = now()
                sample()
            }
            delay(tickMs)
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyMap())

    private suspend fun tick() {
        val time = now()
        val sites = configs.value
        val emitted = mutableListOf<EngineEvent>()
        states.update { current ->
            emitted.clear()
            sites.mapValues { (id, config) ->
                val before = current[id]?.let { simulator.adopt(it, config) } ?: simulator.initial(config, time)
                val result = simulator.step(before, config, tickMs / 1000.0, time)
                val state = result.state
                if (state.stage != before.stage) {
                    emitted += EngineEvent.StageChanged(id, state.stage, (state.outage ?: result.finished)?.test == true)
                }
                result.finished?.let { emitted += EngineEvent.OutageFinished(id, it, state) }
                state
            }
        }
        emitted.forEach { _events.emit(it) }
    }

    private suspend fun sample() {
        val readings = states.value.values.map { s ->
            val m = s.metrics
            TelemetryReading(
                s.facilityId, s.timeMs, s.loadKw, s.averageVoltage, s.currents.a.rms, s.frequency, m.powerFactor, s.stage.source, s.socPercent, s.fuelL,
            )
        }
        if (readings.isNotEmpty()) dao.insertAll(readings.map { it.toEntity() })
        // Рівні палива й заряду передаються в реєстр лише тоді, коли вони помітно змінились
        states.value.values.forEach { s ->
            if (abs(s.fuelL - s.registryFuelL) >= LEVEL_STEP || abs(s.socPercent - s.registrySoc) >= LEVEL_STEP) {
                _events.emit(EngineEvent.LevelsChanged(s.facilityId, s.fuelL, s.socPercent))
            }
        }
    }

    override fun cutGrid(facilityId: String, test: Boolean) = change(facilityId) { s ->
        if (s.stage != AtsStage.GRID && s.stage != AtsStage.RETURN_WAIT) s
        else s.copy(gridAvailable = false, outage = s.outage ?: OutageProgress(now(), test))
    }

    override fun restoreGrid(facilityId: String) = change(facilityId) { it.copy(gridAvailable = true) }

    override fun setUnbalanced(facilityId: String, value: Boolean) = change(facilityId) { it.copy(unbalanced = value) }

    private fun change(id: String, transform: (LiveState) -> LiveState) =
        states.update { all -> all[id]?.let { all + (id to transform(it)) } ?: all }

    override fun history(facilityId: String, from: Long): Flow<List<TelemetryReading>> =
        dao.observe(facilityId, from).map { list -> list.map { it.toDomain() } }

    override fun energy(facilityId: String?, from: Long): Flow<List<EnergyHour>> =
        dao.observeEnergy(facilityId, from).map { list -> list.map { it.toDomain() } }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
        const val LEVEL_STEP = 1.0
    }
}
