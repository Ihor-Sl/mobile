package ua.kpi.tv32.reservecontrol.domain.usecase

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile
import ua.kpi.tv32.reservecontrol.core.error.runSafely
import ua.kpi.tv32.reservecontrol.domain.model.AtsStage
import ua.kpi.tv32.reservecontrol.domain.model.LiveState
import ua.kpi.tv32.reservecontrol.domain.model.SiteConfig
import ua.kpi.tv32.reservecontrol.domain.repository.AuthRepository
import ua.kpi.tv32.reservecontrol.domain.repository.TelemetryRepository

/** Крок випробування автоматичного вводу резерву. */
enum class TestStep(val label: String) {
    GRID_OFF("Відключення вводу мережі"),
    UPS_PICKUP("ДБЖ підхоплює навантаження"),
    GENSET_START("Пуск ДГУ"),
    TRANSFER("Переведення навантаження на ДГУ"),
    GRID_RETURN("Повернення на мережу"),
}

sealed interface AtsTestState {
    data object Idle : AtsTestState
    data class Running(val step: TestStep, val attempt: Int) : AtsTestState
    data class Passed(val seconds: Double, val attempts: Int) : AtsTestState
    data class Failed(val step: TestStep, val reason: String) : AtsTestState
}

/** Сценарій випробування АВР: від відключення вводу до повернення на мережу зі звітом диспетчерському серверу. */
class AtsTestRunner(
    private val telemetry: TelemetryRepository,
    private val auth: AuthRepository,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Причина, через яку випробування зараз неможливе, або null. */
    fun blockedReason(state: LiveState?, config: SiteConfig?): String? = when {
        state == null || config == null -> "Немає телеметрії об'єкта"
        config.gensetKw <= 0 -> "На об'єкті немає ДГУ"
        state.stage != AtsStage.GRID -> "Об'єкт уже живиться від резерву"
        config.tankL > 0 && state.fuelL / config.tankL < MIN_FUEL_SHARE -> "Палива менше ${(MIN_FUEL_SHARE * 100).toInt()} % бака"
        else -> null
    }

    fun run(facilityId: String): Flow<AtsTestState> = flow {
        val startedAt = now()
        var leftGrid = false
        var failure: AtsTestState.Failed? = null
        var attempts = 0
        emit(AtsTestState.Running(TestStep.GRID_OFF, 0))
        telemetry.cutGrid(facilityId, test = true)
        try {
            telemetry.live.map { it[facilityId] }.transformWhile { s ->
                if (s == null) return@transformWhile true
                attempts = maxOf(attempts, s.startAttempt)
                when (s.stage) {
                    AtsStage.GRID -> if (leftGrid) return@transformWhile false
                    AtsStage.OUTAGE -> emit(AtsTestState.Running(TestStep.UPS_PICKUP, 0))
                    AtsStage.GENSET_START -> emit(AtsTestState.Running(TestStep.GENSET_START, s.startAttempt))
                    AtsStage.GENSET -> {
                        emit(AtsTestState.Running(TestStep.TRANSFER, s.startAttempt))
                        if (s.stageTime >= HOLD_SEC) telemetry.restoreGrid(facilityId)
                    }
                    AtsStage.RETURN_WAIT -> emit(AtsTestState.Running(TestStep.GRID_RETURN, s.startAttempt))
                    AtsStage.START_FAILED, AtsStage.BLACKOUT -> {
                        val reason = if (s.startAttempt > 0) "ДГУ не запустився за ${s.startAttempt} спроби" else "ДГУ недоступний"
                        failure = AtsTestState.Failed(TestStep.GENSET_START, reason)
                        telemetry.restoreGrid(facilityId)
                    }
                }
                if (s.stage != AtsStage.GRID) leftGrid = true
                true
            }.collect { emit(it) }
        } finally {
            // Якщо екран закрито посеред випробування, мережа обов'язково повертається
            telemetry.restoreGrid(facilityId)
        }
        val seconds = (now() - startedAt) / 1000.0
        emit(failure ?: AtsTestState.Passed(seconds, attempts))
        runSafely { auth.reportAtsTest(facilityId, failure == null, seconds) }
    }

    companion object {
        const val MIN_FUEL_SHARE = 0.1
        const val HOLD_SEC = 3.0
    }
}
