package ua.kpi.tv32.reservecontrol.feature.journal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.core.text.parseNumber
import ua.kpi.tv32.reservecontrol.core.time.HOUR_MS
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.calc.FuelModel
import ua.kpi.tv32.reservecontrol.domain.calc.JournalAnalytics
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.repository.JournalRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.domain.validation.EventField
import ua.kpi.tv32.reservecontrol.domain.validation.EventForm
import ua.kpi.tv32.reservecontrol.domain.validation.EventValidator
import ua.kpi.tv32.reservecontrol.domain.validation.FormResult
import ua.kpi.tv32.reservecontrol.feature.sites.EditUiState
import ua.kpi.tv32.reservecontrol.ui.common.CollectMessages
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AdaptivePanels
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.DropdownField
import ua.kpi.tv32.reservecontrol.ui.components.FormField
import ua.kpi.tv32.reservecontrol.ui.components.InfoRow
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.components.NumberField
import ua.kpi.tv32.reservecontrol.ui.components.SectionCard

class EventEditViewModel(
    private val eventId: Long,
    private val siteId: String?,
    private val journal: JournalRepository,
    private val sites: SiteRepository,
    private val now: () -> Long = System::currentTimeMillis,
) : MessageViewModel() {
    private val _state = MutableStateFlow(EditUiState<EventForm, EventField>(EventForm(), loading = true))
    val state: StateFlow<EditUiState<EventForm, EventField>> = _state.asStateFlow()
    private val _sites = MutableStateFlow<List<Site>>(emptyList())
    val siteList: StateFlow<List<Site>> = _sites.asStateFlow()
    private var base: OutageEvent? = null

    init {
        viewModelScope.launch {
            val list = sites.sites.first()
            _sites.value = list
            base = if (eventId != 0L) journal.events.first().firstOrNull { it.id == eventId } else null
            val site = list.firstOrNull { it.id == siteId } ?: list.firstOrNull()
            val form = base?.let(EventForm::of) ?: EventForm(
                facilityId = site?.id.orEmpty(),
                start = TimeText.dateTime(now() - HOUR_MS),
                duration = "60",
                load = site?.facility?.criticalLoadKw?.fmt().orEmpty(),
            )
            _state.update { it.copy(form = form, loading = false) }
        }
    }

    fun onForm(form: EventForm) = _state.update { it.copy(form = form, errors = if (it.submitted) check(form) else emptyMap()) }

    /** Розрахункова витрата палива за моделлю ДГУ вибраного об'єкта. */
    fun estimateFuel(form: EventForm): Double? {
        if (form.source != SupplySource.GENSET) return null
        val genset = _sites.value.firstOrNull { it.id == form.facilityId }?.genset ?: return null
        val load = parseNumber(form.load) ?: return null
        val minutes = parseNumber(form.duration) ?: return null
        return FuelModel.consumptionLph(genset.fullLoadLph, load, genset.ratedKw) * minutes / 60
    }

    fun save() {
        val result = EventValidator.validate(_state.value.form, base, now())
        _state.update { it.copy(errors = (result as? FormResult.Invalid)?.errors.orEmpty(), submitted = true) }
        if (result !is FormResult.Valid || _state.value.saving) return
        _state.update { it.copy(saving = true) }
        launchSafely {
            if (base == null) journal.add(result.value) else journal.update(result.value)
            _state.update { it.copy(saved = true) }
        }.invokeOnCompletion { _state.update { it.copy(saving = false) } }
    }

    private fun check(form: EventForm): Map<EventField, String> =
        (EventValidator.validate(form, base, now()) as? FormResult.Invalid)?.errors.orEmpty()
}

@Composable
fun EventEditScreen(
    eventId: Long,
    siteId: String?,
    onBack: () -> Unit,
    viewModel: EventEditViewModel = containerViewModel { EventEditViewModel(eventId, siteId, it.journal, it.sites) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val sites by viewModel.siteList.collectAsStateWithLifecycle()
    CollectMessages(viewModel)
    LaunchedEffect(state.saved) { if (state.saved) onBack() }
    AppScreen(title = if (eventId == 0L) "Нове відключення" else "Редагування запису", onBack = onBack) {
        if (state.loading || sites.isEmpty()) {
            LoadingBox()
            return@AppScreen
        }
        val f = state.form
        val e = state.errors
        AdaptivePanels(
            main = {
                SectionCard(title = "Подія") {
                    DropdownField(
                        "Об'єкт",
                        sites,
                        sites.firstOrNull { it.id == f.facilityId } ?: sites.first(),
                        { it.facility.name },
                        { viewModel.onForm(f.copy(facilityId = it.id)) },
                        error = e[EventField.FACILITY],
                    )
                    DropdownField("Причина", OutageCause.entries, f.cause, { it.label }, { viewModel.onForm(f.copy(cause = it)) })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FormField(
                            "Початок",
                            f.start,
                            { viewModel.onForm(f.copy(start = it)) },
                            Modifier.weight(1.4f),
                            error = e[EventField.START],
                            hint = "дд.мм.рррр гг:хх",
                            tag = "event_start",
                        )
                        NumberField(
                            "Тривалість",
                            f.duration,
                            { viewModel.onForm(f.copy(duration = it)) },
                            Modifier.weight(1f),
                            "хв",
                            e[EventField.DURATION],
                            tag = "event_duration",
                        )
                    }
                }
            },
            side = {
                SectionCard(title = "Живлення від резерву") {
                    DropdownField("Джерело", JournalAnalytics.SOURCES, f.source, { it.label }, { viewModel.onForm(f.copy(source = it)) })
                    NumberField(
                        "Навантаження",
                        f.load,
                        { viewModel.onForm(f.copy(load = it)) },
                        unit = "кВт",
                        error = e[EventField.LOAD],
                        tag = "event_load",
                    )
                    if (f.source == SupplySource.GENSET) {
                        NumberField(
                            "Витрата палива",
                            f.fuel,
                            { viewModel.onForm(f.copy(fuel = it)) },
                            unit = "л",
                            error = e[EventField.FUEL],
                        )
                        viewModel.estimateFuel(f)?.let { InfoRow("Розрахунок за моделлю ДГУ", "${it.fixed(1)} л") }
                    }
                    DropdownField(
                        "Спрацювання АВР",
                        OutageStatus.entries,
                        f.status,
                        { it.label },
                        { viewModel.onForm(f.copy(status = it)) },
                    )
                    FormField("Примітка", f.note, { viewModel.onForm(f.copy(note = it)) }, error = e[EventField.NOTE], singleLine = false)
                }
                Button(
                    onClick = viewModel::save,
                    enabled = !state.saving,
                    modifier = Modifier.fillMaxWidth().testTag("save"),
                ) { Text("Зберегти") }
            },
        )
    }
}
