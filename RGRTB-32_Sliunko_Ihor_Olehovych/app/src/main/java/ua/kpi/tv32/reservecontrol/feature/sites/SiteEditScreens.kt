package ua.kpi.tv32.reservecontrol.feature.sites

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ua.kpi.tv32.reservecontrol.domain.model.FacilityType
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.ReliabilityCategory
import ua.kpi.tv32.reservecontrol.domain.model.UnitKind
import ua.kpi.tv32.reservecontrol.domain.validation.FacilityField
import ua.kpi.tv32.reservecontrol.domain.validation.UnitField
import ua.kpi.tv32.reservecontrol.ui.common.CollectMessages
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AdaptivePanels
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.DropdownField
import ua.kpi.tv32.reservecontrol.ui.components.FormField
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.components.NumberField
import ua.kpi.tv32.reservecontrol.ui.components.SectionCard

@Composable
fun SiteEditScreen(id: String?, onBack: () -> Unit, viewModel: SiteEditViewModel = containerViewModel { SiteEditViewModel(id, it.sites) }) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    CollectMessages(viewModel)
    LaunchedEffect(state.saved) { if (state.saved) onBack() }
    AppScreen(title = if (id == null) "Новий об'єкт" else "Редагування об'єкта", onBack = onBack) {
        if (state.loading) {
            LoadingBox()
            return@AppScreen
        }
        val f = state.form
        val e = state.errors
        AdaptivePanels(
            main = {
                SectionCard(title = "Загальні відомості") {
                    FormField("Назва", f.name, { viewModel.onForm(f.copy(name = it)) }, error = e[FacilityField.NAME], tag = "site_name")
                    DropdownField("Тип", FacilityType.entries, f.type, { it.label }, { viewModel.onForm(f.copy(type = it)) })
                    DropdownField(
                        "Категорія надійності",
                        ReliabilityCategory.entries,
                        f.category,
                        { it.label },
                        { viewModel.onForm(f.copy(category = it)) },
                    )
                    DropdownField(
                        "Стан",
                        PowerStatus.entries.filter { it != PowerStatus.RESERVE || f.status == PowerStatus.RESERVE },
                        f.status,
                        { it.label },
                        { viewModel.onForm(f.copy(status = it)) },
                    )
                    FormField("Опис", f.description, { viewModel.onForm(f.copy(description = it)) }, singleLine = false)
                }
            },
            side = {
                SectionCard(title = "Розташування") {
                    FormField(
                        "Адреса",
                        f.address,
                        { viewModel.onForm(f.copy(address = it)) },
                        error = e[FacilityField.ADDRESS],
                        tag = "site_address",
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumberField(
                            "Широта",
                            f.latitude,
                            { viewModel.onForm(f.copy(latitude = it)) },
                            Modifier.weight(1f),
                            error = e[FacilityField.LATITUDE],
                            tag = "site_lat",
                        )
                        NumberField(
                            "Довгота",
                            f.longitude,
                            { viewModel.onForm(f.copy(longitude = it)) },
                            Modifier.weight(1f),
                            error = e[FacilityField.LONGITUDE],
                            tag = "site_lon",
                        )
                    }
                }
                SectionCard(title = "Навантаження") {
                    NumberField(
                        "Повне навантаження",
                        f.total,
                        { viewModel.onForm(f.copy(total = it)) },
                        unit = "кВт",
                        error = e[FacilityField.TOTAL],
                        tag = "site_total",
                    )
                    NumberField(
                        "Критичне навантаження",
                        f.critical,
                        { viewModel.onForm(f.copy(critical = it)) },
                        unit = "кВт",
                        error = e[FacilityField.CRITICAL],
                        tag = "site_critical",
                    )
                    FormField(
                        "Черга відключень",
                        f.queue,
                        { viewModel.onForm(f.copy(queue = it)) },
                        error = e[FacilityField.QUEUE],
                        hint = "1.1 … 6.2",
                        keyboard = KeyboardType.Decimal,
                    )
                }
                Button(
                    onClick = viewModel::save,
                    enabled = !state.saving,
                    modifier = Modifier.fillMaxWidth().testTag("save"),
                ) { Text(if (state.saving) "Збереження…" else "Зберегти") }
            },
        )
    }
}

@Composable
fun UnitEditScreen(
    siteId: String,
    unitId: Long,
    onBack: () -> Unit,
    viewModel: UnitEditViewModel = containerViewModel { UnitEditViewModel(siteId, unitId, it.sites) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    CollectMessages(viewModel)
    LaunchedEffect(state.saved) { if (state.saved) onBack() }
    AppScreen(title = if (unitId == 0L) "Нове джерело" else "Редагування джерела", onBack = onBack) {
        if (state.loading) {
            LoadingBox()
            return@AppScreen
        }
        val f = state.form
        val e = state.errors
        AdaptivePanels(
            main = {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    UnitKind.entries.forEachIndexed { i, kind ->
                        SegmentedButton(
                            selected = f.kind == kind,
                            onClick = { viewModel.onForm(f.copy(kind = kind)) },
                            enabled = unitId == 0L,
                            shape = SegmentedButtonDefaults.itemShape(i, UnitKind.entries.size),
                        ) { Text(kind.label) }
                    }
                }
                SectionCard(title = "Паспортні дані") {
                    FormField(
                        "Інвентарний номер",
                        f.inventory,
                        { viewModel.onForm(f.copy(inventory = it)) },
                        error = e[UnitField.INVENTORY],
                        hint = if (f.kind == UnitKind.GENSET) "DGU-0000" else "UPS-0000",
                        tag = "unit_inventory",
                    )
                    NumberField(
                        "Номінальна потужність",
                        f.rated,
                        { viewModel.onForm(f.copy(rated = it)) },
                        unit = "кВт",
                        error = e[UnitField.RATED],
                        tag = "unit_rated",
                    )
                }
                if (f.kind == UnitKind.GENSET) SectionCard(title = "Паливо") {
                    NumberField(
                        "Місткість бака",
                        f.tank,
                        { viewModel.onForm(f.copy(tank = it)) },
                        unit = "л",
                        error = e[UnitField.TANK],
                        tag = "unit_tank",
                    )
                    NumberField(
                        "Рівень палива",
                        f.fuel,
                        { viewModel.onForm(f.copy(fuel = it)) },
                        unit = "л",
                        error = e[UnitField.FUEL],
                        tag = "unit_fuel",
                    )
                    NumberField(
                        "Витрата при 100 %",
                        f.rate,
                        { viewModel.onForm(f.copy(rate = it)) },
                        unit = "л/год",
                        error = e[UnitField.RATE],
                        tag = "unit_rate",
                    )
                } else SectionCard(title = "Акумулятори") {
                    NumberField(
                        "Ємність",
                        f.battery,
                        { viewModel.onForm(f.copy(battery = it)) },
                        unit = "кВт·год",
                        error = e[UnitField.BATTERY],
                    )
                    NumberField("Заряд", f.soc, { viewModel.onForm(f.copy(soc = it)) }, unit = "%", error = e[UnitField.SOC])
                    NumberField(
                        "ККД інвертора",
                        f.efficiency,
                        { viewModel.onForm(f.copy(efficiency = it)) },
                        unit = "%",
                        error = e[UnitField.EFFICIENCY],
                    )
                }
            },
            side = {
                SectionCard(title = "Обслуговування") {
                    FormField(
                        "Пошта інженера",
                        f.email,
                        { viewModel.onForm(f.copy(email = it)) },
                        error = e[UnitField.EMAIL],
                        keyboard = KeyboardType.Email,
                    )
                    FormField(
                        "Дата останнього ТО",
                        f.serviced,
                        { viewModel.onForm(f.copy(serviced = it)) },
                        error = e[UnitField.SERVICED],
                        hint = "дд.мм.рррр",
                    )
                }
                Button(
                    onClick = viewModel::save,
                    enabled = !state.saving,
                    modifier = Modifier.fillMaxWidth().testTag("save"),
                ) { Text(if (state.saving) "Збереження…" else "Зберегти") }
            },
        )
    }
}
