package com.example.myapplication.pw25.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.pw25.data.OutageForecastService
import com.example.myapplication.pw25.domain.AutonomyCalculator
import com.example.myapplication.pw25.domain.AutonomyField
import com.example.myapplication.pw25.domain.AutonomyForm
import com.example.myapplication.pw25.domain.AutonomyResult
import com.example.myapplication.pw25.domain.CoverageReport
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Стан асинхронного запиту прогнозу. */
sealed interface ForecastState {
    data object Idle : ForecastState
    data object Loading : ForecastState
    data class Ready(val date: LocalDate, val report: CoverageReport) : ForecastState
    data class Failed(val message: String) : ForecastState
}

data class AutonomyUiState(
    val form: AutonomyForm = AutonomyForm(),
    val errors: Map<AutonomyField, String> = emptyMap(),
    val result: AutonomyResult? = null,
    val queue: String = "3.1",
    val forecast: ForecastState = ForecastState.Idle,
)

/**
 * ViewModel ПЗ 25. Розрахунок — синхронний і чистий; прогноз відключень — асинхронний запит
 * із таймаутом [timeoutMs]. Повторний запит скасовує попередній, тому стан не «перескакує».
 */
class AutonomyViewModel(
    private val service: OutageForecastService,
    private val today: () -> LocalDate = { LocalDate.now() },
    private val timeoutMs: Long = 5_000,
) : ViewModel() {
    private val _state = MutableStateFlow(AutonomyUiState())
    val state: StateFlow<AutonomyUiState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        calculate()
    }

    fun onFormChange(form: AutonomyForm) = _state.update { it.copy(form = form, errors = it.errors.filterKeys { f -> f !in changed(it.form, form) }) }

    fun onQueueChange(queue: String) = _state.update { it.copy(queue = queue) }

    fun calculate(): Boolean {
        val (input, errors) = AutonomyCalculator.parse(_state.value.form)
        _state.update { it.copy(errors = errors, result = input?.let(AutonomyCalculator::calculate), forecast = if (input == null) ForecastState.Idle else it.forecast) }
        return input != null
    }

    /** Прогноз на завтра і перевірка, чи покриє резерв відключення. */
    fun requestForecast() {
        if (!calculate()) return
        val result = _state.value.result ?: return
        job?.cancel()
        job = viewModelScope.launch {
            _state.update { it.copy(forecast = ForecastState.Loading) }
            val date = today().plusDays(1)
            val next = try {
                val slots = withTimeout(timeoutMs) { service.forecast(date, _state.value.queue) }
                ForecastState.Ready(date, AutonomyCalculator.coverage(result, slots))
            } catch (e: TimeoutCancellationException) {
                ForecastState.Failed("Сервер не відповів за ${timeoutMs / 1000} с")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ForecastState.Failed("Не вдалося отримати прогноз: ${e.message}")
            }
            _state.update { it.copy(forecast = next) }
        }
    }

    private fun changed(old: AutonomyForm, new: AutonomyForm) = buildSet {
        if (old.load != new.load) add(AutonomyField.LOAD)
        if (old.battery != new.battery) add(AutonomyField.BATTERY)
        if (old.soc != new.soc) add(AutonomyField.SOC)
        if (old.dod != new.dod) add(AutonomyField.DOD)
        if (old.efficiency != new.efficiency) add(AutonomyField.EFFICIENCY)
        if (old.fuel != new.fuel) add(AutonomyField.FUEL)
        if (old.target != new.target) add(AutonomyField.TARGET)
    }
}
