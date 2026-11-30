package ua.kpi.tv32.reservecontrol.data.telemetry

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.OutageProgress
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.repository.EngineEvent
import ua.kpi.tv32.reservecontrol.domain.repository.JournalRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.domain.repository.TelemetryRepository
import kotlin.math.roundToInt

/** Зв'язує телеметрію з реєстром і журналом: змінює стан об'єкта, записує відключення та рівні палива й заряду. */
class OutageRecorder(
    private val telemetry: TelemetryRepository,
    private val sites: SiteRepository,
    private val journal: JournalRepository,
) {
    fun start(scope: CoroutineScope) = scope.launch {
        telemetry.events.collect { event ->
            when (event) {
                is EngineEvent.StageChanged -> onStage(event)
                is EngineEvent.LevelsChanged -> sites.updateLevels(event.facilityId, round1(event.fuelL), round1(event.socPercent))
                is EngineEvent.OutageFinished -> onFinished(event)
            }
        }
    }

    private suspend fun onStage(event: EngineEvent.StageChanged) {
        val current = sites.find(event.facilityId)?.facility?.status ?: return
        // Ручні стани «ТО» й «Аварія» встановлює оператор, автоматика їх не змінює
        val next = when {
            current == PowerStatus.GRID && event.stage.source != SupplySource.GRID -> PowerStatus.RESERVE
            current == PowerStatus.RESERVE && event.stage.source == SupplySource.GRID -> PowerStatus.GRID
            else -> return
        }
        sites.updateStatus(event.facilityId, next)
    }

    private suspend fun onFinished(event: EngineEvent.OutageFinished) {
        sites.updateLevels(event.facilityId, round1(event.state.fuelL), round1(event.state.socPercent))
        journal.add(toEvent(event.facilityId, event.progress))
    }

    companion object {
        private fun round1(value: Double) = (value * 10).roundToInt() / 10.0

        fun toEvent(facilityId: String, p: OutageProgress): OutageEvent {
            val minutes = p.modelMinutes.roundToInt().coerceAtLeast(1)
            val source = when {
                p.gensetMinutes > 0 -> SupplySource.GENSET
                p.energyKwh > 0 -> SupplySource.UPS
                else -> SupplySource.NONE
            }
            return OutageEvent(
                facilityId = facilityId,
                startedAt = p.startedAt,
                durationMin = minutes,
                source = source,
                cause = if (p.test) OutageCause.TEST else OutageCause.GRID_FAILURE,
                loadKw = round1(p.energyKwh / (p.modelMinutes / 60).coerceAtLeast(1.0 / 60)),
                fuelL = if (source == SupplySource.GENSET) round1(p.fuelL) else 0.0,
                status = when {
                    p.failed -> OutageStatus.FAILED
                    p.maxStartAttempt > 1 -> OutageStatus.DELAYED
                    else -> OutageStatus.OK
                },
                note = when {
                    p.failed && p.maxStartAttempt > 0 -> "ДГУ не запустився за ${p.maxStartAttempt} спроби"
                    p.failed -> "ДГУ недоступний"
                    p.maxStartAttempt > 1 -> "Пуск ДГУ з ${p.maxStartAttempt}-ї спроби"
                    else -> "Записано автоматично"
                },
            )
        }
    }
}
