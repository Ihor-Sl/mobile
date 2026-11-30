package ua.kpi.tv32.reservecontrol.feature.sites

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.domain.validation.FacilityField
import ua.kpi.tv32.reservecontrol.domain.validation.FacilityForm
import ua.kpi.tv32.reservecontrol.domain.validation.FacilityValidator
import ua.kpi.tv32.reservecontrol.domain.validation.FormResult
import ua.kpi.tv32.reservecontrol.domain.validation.UnitField
import ua.kpi.tv32.reservecontrol.domain.validation.UnitForm
import ua.kpi.tv32.reservecontrol.domain.validation.UnitValidator
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel

data class EditUiState<F, E>(
    val form: F,
    val errors: Map<E, String> = emptyMap(),
    val submitted: Boolean = false,
    val loading: Boolean = false,
    val saving: Boolean = false,
    val saved: Boolean = false,
)

class SiteEditViewModel(
    private val id: String?,
    private val sites: SiteRepository,
    private val now: () -> Long = System::currentTimeMillis,
) : MessageViewModel() {
    private val _state = MutableStateFlow(EditUiState<FacilityForm, FacilityField>(FacilityForm(), loading = id != null))
    val state: StateFlow<EditUiState<FacilityForm, FacilityField>> = _state.asStateFlow()

    init {
        if (id != null) viewModelScope.launch {
            val site = sites.find(id)
            _state.update { it.copy(form = site?.let { s -> FacilityForm.of(s.facility) } ?: it.form, loading = false) }
        }
    }

    fun onForm(form: FacilityForm) = _state.update { it.copy(form = form, errors = if (it.submitted) check(form) else emptyMap()) }

    fun save() {
        val form = _state.value.form
        val errors = check(form)
        _state.update { it.copy(errors = errors, submitted = true) }
        if (errors.isNotEmpty() || _state.value.saving) return
        _state.update { it.copy(saving = true) }
        launchSafely {
            val result = FacilityValidator.validate(form, id ?: sites.nextId(), now())
            if (result is FormResult.Valid) {
                // «На резерві» встановлює автоматика: поки форму редагували, стан міг змінитися
                val facility = result.value
                val status = if (facility.status == PowerStatus.RESERVE) id?.let { sites.find(it) }?.facility?.status ?: PowerStatus.GRID else facility.status
                sites.save(facility.copy(status = status))
                _state.update { it.copy(saved = true) }
            }
        }.invokeOnCompletion { _state.update { it.copy(saving = false) } }
    }

    private fun check(form: FacilityForm): Map<FacilityField, String> =
        (FacilityValidator.validate(form, id.orEmpty(), now()) as? FormResult.Invalid)?.errors.orEmpty()
}

class UnitEditViewModel(
    private val siteId: String,
    private val unitId: Long,
    private val sites: SiteRepository,
    private val now: () -> Long = System::currentTimeMillis,
) : MessageViewModel() {
    private val _state = MutableStateFlow(EditUiState<UnitForm, UnitField>(UnitForm(), loading = unitId != 0L))
    val state: StateFlow<EditUiState<UnitForm, UnitField>> = _state.asStateFlow()

    init {
        if (unitId != 0L) viewModelScope.launch {
            val unit = sites.find(siteId)?.units?.firstOrNull { it.id == unitId }
            _state.update { it.copy(form = unit?.let(UnitForm::of) ?: it.form, loading = false) }
        }
    }

    fun onForm(form: UnitForm) = _state.update { it.copy(form = form, errors = if (it.submitted) check(form) else emptyMap()) }

    fun save() {
        val form = _state.value.form
        val result = UnitValidator.validate(form, unitId, siteId, now())
        _state.update { it.copy(errors = (result as? FormResult.Invalid)?.errors.orEmpty(), submitted = true) }
        if (result !is FormResult.Valid || _state.value.saving) return
        _state.update { it.copy(saving = true) }
        launchSafely {
            // Унікальність перевіряється асинхронно: номер може належати джерелу іншого об'єкта
            if (sites.inventoryTaken(result.value.inventory, unitId)) {
                _state.update { it.copy(errors = mapOf(UnitField.INVENTORY to "Номер уже використовується")) }
            } else {
                sites.saveUnit(result.value)
                _state.update { it.copy(saved = true) }
            }
        }.invokeOnCompletion { _state.update { it.copy(saving = false) } }
    }

    private fun check(form: UnitForm): Map<UnitField, String> =
        (UnitValidator.validate(form, unitId, siteId, now()) as? FormResult.Invalid)?.errors.orEmpty()
}
