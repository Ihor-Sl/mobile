package ua.kpi.tv32.reservecontrol.feature.autonomy

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ua.kpi.tv32.reservecontrol.core.error.runSafely
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.domain.calc.AutonomyCalculator
import ua.kpi.tv32.reservecontrol.domain.calc.AutonomyInput
import ua.kpi.tv32.reservecontrol.domain.calc.AutonomyResult
import ua.kpi.tv32.reservecontrol.domain.calc.ModeReport
import ua.kpi.tv32.reservecontrol.domain.calc.PowerModeAdvisor
import ua.kpi.tv32.reservecontrol.domain.calc.ReserveAssessor
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.repository.PlanningRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.domain.validation.AutonomyField
import ua.kpi.tv32.reservecontrol.domain.validation.AutonomyFormParser
import ua.kpi.tv32.reservecontrol.domain.validation.FormResult
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel

data class AutonomyUiState(
    val sites: List<Site> = emptyList(),
    val site: Site? = null,
    val fields: Map<AutonomyField, String> = emptyMap(),
    val errors: Map<AutonomyField, String> = emptyMap(),
    val result: AutonomyResult? = null,
    val modes: List<ModeReport> = emptyList(),
)

/** Калькулятор автономності: поля заповнюються з реєстру, результат оновлюється під час введення. */
class AutonomyViewModel(
    private val siteId: String?,
    private val repository: SiteRepository,
    private val planning: PlanningRepository,
    private val now: () -> Long = System::currentTimeMillis,
) : MessageViewModel() {
    private val _state = MutableStateFlow(AutonomyUiState())
    val state: StateFlow<AutonomyUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val sites = repository.sites.first { it.isNotEmpty() }
            _state.update { it.copy(sites = sites) }
            (sites.firstOrNull { it.id == siteId } ?: sites.first()).let(::selectSite)
        }
    }

    fun selectSite(site: Site) {
        val input = ReserveAssessor.input(site, ReserveAssessor.assess(site).loadKw)
        apply(
            site,
            mapOf(
                AutonomyField.LOAD to input.loadKw.fmt(),
                AutonomyField.BATTERY to input.batteryKwh.fmt(),
                AutonomyField.SOC to input.socPercent.fmt(),
                AutonomyField.EFFICIENCY to input.efficiencyPercent.fmt(),
                AutonomyField.GENSET to input.gensetKw.fmt(),
                AutonomyField.FUEL to input.fuelL.fmt(),
                AutonomyField.RATE to input.fullLoadLph.fmt(),
                AutonomyField.TEMPERATURE to input.temperatureC.fmt(),
                AutonomyField.TARGET to input.targetHours.fmt(),
            ),
        )
    }

    fun onField(field: AutonomyField, value: String) = apply(_state.value.site, _state.value.fields + (field to value))

    /** Навантаження як частка повного навантаження об'єкта (повзунок). */
    fun setLoadShare(share: Float) {
        val total = _state.value.site?.facility?.totalLoadKw ?: return
        onField(AutonomyField.LOAD, (total * share).coerceAtLeast(0.1).fmt())
    }

    fun criticalOnly() {
        val site = _state.value.site ?: return
        onField(AutonomyField.LOAD, site.facility.criticalLoadKw.fmt())
    }

    /** Підставляє найнижчу прогнозовану температуру за добу. */
    fun useForecastTemperature() = launchSafely {
        val min = planning.weather().data.minTemperature(now()) ?: return@launchSafely
        onField(AutonomyField.TEMPERATURE, min.fmt())
        notify("Мінімальна температура за добу: ${min.fmt()} °C")
    }

    /** Зберігає введений рівень палива та заряд у реєстр об'єкта. */
    fun saveToRegistry() = launchSafely {
        val site = _state.value.site ?: return@launchSafely
        val values = (AutonomyFormParser.parse(_state.value.fields) as? FormResult.Valid)?.value ?: return@launchSafely
        val results = runSafely {
            site.genset?.let { repository.saveUnit(it.copy(fuelL = values.getValue(AutonomyField.FUEL).coerceIn(0.0, it.tankL))) }
            site.ups?.let { repository.saveUnit(it.copy(socPercent = values.getValue(AutonomyField.SOC))) }
        }
        results.getOrThrow()
        notify("Показники об'єкта оновлено")
    }

    private fun apply(site: Site?, fields: Map<AutonomyField, String>) {
        val parsed = AutonomyFormParser.parse(fields)
        _state.update { old ->
            when (parsed) {
                is FormResult.Invalid -> old.copy(site = site, fields = fields, errors = parsed.errors, result = null)
                is FormResult.Valid -> {
                    val v = parsed.value
                    val input = AutonomyInput(
                        loadKw = v.getValue(AutonomyField.LOAD),
                        batteryKwh = v.getValue(AutonomyField.BATTERY),
                        socPercent = v.getValue(AutonomyField.SOC),
                        efficiencyPercent = v.getValue(AutonomyField.EFFICIENCY),
                        gensetKw = v.getValue(AutonomyField.GENSET),
                        fuelL = v.getValue(AutonomyField.FUEL),
                        fullLoadLph = v.getValue(AutonomyField.RATE),
                        temperatureC = v.getValue(AutonomyField.TEMPERATURE),
                        targetHours = v.getValue(AutonomyField.TARGET),
                    )
                    old.copy(
                        site = site,
                        fields = fields,
                        errors = emptyMap(),
                        result = AutonomyCalculator.calculate(input),
                        modes = site?.let { PowerModeAdvisor.evaluate(it, input.loadKw) }.orEmpty(),
                    )
                }
            }
        }
    }
}
