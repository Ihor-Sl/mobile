package com.example.myapplication.pw25.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.core.AppServices
import com.example.myapplication.pw25.data.DemoForecastService
import com.example.myapplication.pw25.domain.AutonomyCalculator
import com.example.myapplication.pw25.domain.AutonomyField
import com.example.myapplication.pw25.domain.AutonomyForm
import com.example.myapplication.pw25.viewmodel.AutonomyUiState
import com.example.myapplication.pw25.viewmodel.AutonomyViewModel
import com.example.myapplication.pw25.viewmodel.ForecastState
import com.example.myapplication.ui.common.AdaptivePanels
import com.example.myapplication.ui.common.InfoRow
import com.example.myapplication.ui.common.MessageBanner
import com.example.myapplication.ui.common.MetricTile
import com.example.myapplication.ui.common.ScreenTitle
import com.example.myapplication.ui.common.SectionCard
import com.example.myapplication.ui.common.Tone
import com.example.myapplication.ui.common.fmt
import java.time.format.DateTimeFormatter

private val DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy")

/**
 * Екран ПЗ 25: калькулятор автономності резервного живлення та асинхронний прогноз відключень.
 * Усі елементи мають testTag — на них спираються UI-тести (androidTest/ui/AutonomyScreenTest).
 */
@Composable
fun AutonomyScreen(
    viewModel: AutonomyViewModel = viewModel { AutonomyViewModel(AppServices.forecastService) },
    demo: DemoForecastService? = AppServices.forecastService,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AdaptivePanels(
        main = {
            ScreenTitle("Автономність резерву", "Скільки годин об'єкт працюватиме без мережі")
            FormCard(state, viewModel)
        },
        side = {
            ResultCard(state)
            ForecastCard(state, viewModel, demo)
        },
    )
}

@Composable
private fun FormCard(state: AutonomyUiState, viewModel: AutonomyViewModel) {
    val f = state.form
    SectionCard(title = "Параметри об'єкта") {
        NumberField("Навантаження, кВт", f.load, state.errors[AutonomyField.LOAD], "input_load") { viewModel.onFormChange(f.copy(load = it)) }
        NumberField("Ємність АКБ, кВт·год", f.battery, state.errors[AutonomyField.BATTERY], "input_battery") { viewModel.onFormChange(f.copy(battery = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Заряд АКБ, %", f.soc, state.errors[AutonomyField.SOC], "input_soc", Modifier.weight(1f)) { viewModel.onFormChange(f.copy(soc = it)) }
            NumberField("Глибина розряду, %", f.dod, state.errors[AutonomyField.DOD], "input_dod", Modifier.weight(1f)) { viewModel.onFormChange(f.copy(dod = it)) }
        }
        NumberField("ККД інвертора ДБЖ, %", f.efficiency, state.errors[AutonomyField.EFFICIENCY], "input_eff") { viewModel.onFormChange(f.copy(efficiency = it)) }
        NumberField("Паливо в баку ДГУ, л", f.fuel, state.errors[AutonomyField.FUEL], "input_fuel") { viewModel.onFormChange(f.copy(fuel = it)) }
        NumberField("Цільова автономність, год", f.target, state.errors[AutonomyField.TARGET], "input_target") { viewModel.onFormChange(f.copy(target = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { viewModel.calculate() }, modifier = Modifier.testTag("btn_calculate")) { Text("Розрахувати") }
            OutlinedButton(onClick = { viewModel.onFormChange(AutonomyForm()); viewModel.calculate() }) { Text("Типові значення") }
        }
    }
}

@Composable
private fun NumberField(label: String, value: String, error: String?, tag: String, modifier: Modifier = Modifier.fillMaxWidth(), onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        isError = error != null,
        supportingText = error?.let { { Text(it, modifier = Modifier.testTag("${tag}_error")) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier.testTag(tag),
    )
}

@Composable
private fun ResultCard(state: AutonomyUiState) {
    val r = state.result
    SectionCard(title = "Результат", modifier = Modifier.testTag("result_card")) {
        if (r == null) {
            MessageBanner("Виправте помилки у формі", Tone.BAD, Modifier.testTag("result_invalid"))
            return@SectionCard
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile("АКБ (ДБЖ)", AutonomyCalculator.formatHours(r.batteryHours), Modifier.weight(1f))
            MetricTile("ДГУ", AutonomyCalculator.formatHours(r.gensetHours), Modifier.weight(1f))
        }
        MetricTile(
            "Разом без мережі",
            AutonomyCalculator.formatHours(r.totalHours),
            Modifier.fillMaxWidth().testTag("result_total"),
            if (r.meetsTarget) Tone.GOOD else Tone.BAD,
        )
        InfoRow("Доступна енергія АКБ", "${r.batteryUsableKwh.fmt(1)} кВт·год")
        InfoRow("Витрата палива ДГУ", "${r.fuelPerHour.fmt(1)} л/год")
        if (r.meetsTarget) {
            Text("Цільова автономність забезпечена", color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("result_ok"))
        } else {
            Text("Бракує палива: ${r.fuelShortageL.fmt(0)} л", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("result_shortage"))
        }
    }
}

@Composable
private fun ForecastCard(state: AutonomyUiState, viewModel: AutonomyViewModel, demo: DemoForecastService?) {
    var offline by remember { mutableStateOf(demo?.offline ?: false) }
    SectionCard(title = "Прогноз відключень на завтра") {
        OutlinedTextField(
            value = state.queue,
            onValueChange = viewModel::onQueueChange,
            label = { Text("Черга відключень") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("input_queue"),
        )
        if (demo != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Імітувати відсутність зв'язку", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(checked = offline, onCheckedChange = { offline = it; demo.offline = it })
            }
        }
        Button(
            onClick = viewModel::requestForecast,
            enabled = state.forecast != ForecastState.Loading,
            modifier = Modifier.testTag("btn_forecast"),
        ) { Text("Отримати прогноз") }
        when (val f = state.forecast) {
            ForecastState.Idle -> Text("Прогноз ще не запитано", color = MaterialTheme.colorScheme.onSurfaceVariant)
            ForecastState.Loading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.padding(4.dp).testTag("forecast_loading"))
                Text("Запит до сервера прогнозів…")
            }
            is ForecastState.Failed -> MessageBanner(f.message, Tone.BAD, Modifier.testTag("forecast_error"))
            is ForecastState.Ready -> {
                val c = f.report
                Text("${f.date.format(DATE)}: ${c.slots.size} відключення, разом ${c.totalHours.fmt(1)} год", fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("forecast_ready"))
                c.slots.forEach { s ->
                    InfoRow("${s.start} – ${s.start.plusMinutes(s.durationMin.toLong())}", "${s.durationMin / 60.0} год".replace(".0 ", " "))
                }
                InfoRow("Паливо на всі відключення", "${c.fuelNeededL.fmt(1)} л")
                MessageBanner(
                    when {
                        c.enoughFuel && c.longestCovered -> "Резерву вистачить на всі відключення"
                        !c.enoughFuel -> "Палива не вистачить: потрібно ${c.fuelNeededL.fmt(0)} л"
                        else -> "Найдовше відключення довше за автономність"
                    },
                    if (c.enoughFuel && c.longestCovered) Tone.GOOD else Tone.BAD,
                    Modifier.testTag("forecast_verdict"),
                )
            }
        }
    }
}
