package com.example.myapplication.pw26.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.core.AppServices
import com.example.myapplication.pw26.data.AndroidResourceSource
import com.example.myapplication.pw26.data.MonitorSettings
import com.example.myapplication.pw26.domain.Level
import com.example.myapplication.pw26.domain.ResourceMath
import com.example.myapplication.pw26.viewmodel.Resource
import com.example.myapplication.pw26.viewmodel.ResourceMonitorViewModel
import com.example.myapplication.pw26.viewmodel.ResourceUiState
import com.example.myapplication.ui.common.AdaptivePanels
import com.example.myapplication.ui.common.InfoRow
import com.example.myapplication.ui.common.MessageBanner
import com.example.myapplication.ui.common.ScreenTitle
import com.example.myapplication.ui.common.SectionCard
import com.example.myapplication.ui.common.StatusBadge
import com.example.myapplication.ui.common.Tone
import com.example.myapplication.ui.common.fmt
import com.example.myapplication.ui.common.formatBytes
import com.example.myapplication.ui.theme.AppearanceSettings
import com.example.myapplication.ui.theme.ThemeMode
import com.example.myapplication.ui.theme.ThemePalette

/** Екран ПЗ 26: моніторинг ресурсів пристрою в реальному часі та налаштування теми застосунку. */
@Composable
fun ResourceMonitorScreen() {
    val context = LocalContext.current
    val viewModel: ResourceMonitorViewModel = viewModel {
        val app = context.applicationContext
        val journal = AppServices.journal(app)
        val attachments = AppServices.attachments(app)
        val reports = AppServices.reports(app)
        ResourceMonitorViewModel(
            source = AndroidResourceSource(app) {
                linkedMapOf(
                    "Журнал (ПЗ 22)" to journal.storageBytes(),
                    "Вкладення (ПЗ 23)" to attachments.storageBytes(),
                    "PDF-звіти (ПЗ 24)" to reports.storageBytes(),
                    "Кеш мініатюр" to app.cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                )
            },
            settingsStore = AppServices.settings(app),
        )
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    AdaptivePanels(
        main = {
            ScreenTitle("Ресурси пристрою", "Оновлення кожні ${state.periodMs} мс у фонових потоках")
            if (state.saver) MessageBanner("Низький заряд без зарядки: режим енергозбереження, опитування рідше в ${ResourceMath.SAVER_FACTOR} рази", Tone.WARN, Modifier.testTag("saver_banner"))
            GaugesCard(state, viewModel)
            DetailsCard(state)
            LoadTestsCard(state, viewModel)
        },
        side = {
            MonitorSettingsCard(state.settings, viewModel::setMonitor)
            AppearanceCard(state.appearance, viewModel::setAppearance)
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GaugesCard(state: ResourceUiState, viewModel: ResourceMonitorViewModel) {
    val s = state.settings
    SectionCard(title = "Поточні показники (натисніть для деталей)") {
        FlowRow(horizontalArrangement = Arrangement.SpaceEvenly, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            val cpu = state.cpu?.value?.percent ?: 0.0
            Gauge(Resource.CPU, state, viewModel, cpu, ResourceMath.level(cpu, s.cpuWarnPercent), "${cpu.fmt(1)}%")
            val mem = state.memory?.value?.usedPercent ?: 0.0
            Gauge(Resource.MEMORY, state, viewModel, mem, ResourceMath.level(mem, s.memoryWarnPercent), "${mem.fmt(0)}%")
            val bat = state.battery?.value
            Gauge(Resource.BATTERY, state, viewModel, (bat?.levelPercent ?: 0).toDouble(), bat?.let { ResourceMath.batteryLevel(it.levelPercent, it.charging) } ?: Level.OK, "${bat?.levelPercent ?: "–"}%")
            val st = state.storage?.value?.usedPercent ?: 0.0
            Gauge(Resource.STORAGE, state, viewModel, st, ResourceMath.level(st, 85), "${st.fmt(0)}%")
            val rx = state.network?.value?.rxRate ?: 0.0
            Gauge(Resource.NETWORK, state, viewModel, (rx / 1024 / 1024 / 2 * 100).coerceAtMost(100.0), Level.OK, rateText(rx))
        }
    }
}

@Composable
private fun Gauge(resource: Resource, state: ResourceUiState, viewModel: ResourceMonitorViewModel, percent: Double, level: Level, value: String) {
    val selected = state.selected == resource
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable { viewModel.select(resource) }.testTag("gauge_${resource.name}"),
    ) {
        RingGauge(percent, level, value, resource.label)
        if (selected) Text("▲", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
    }
}

/** Деталі вибраного ресурсу з історією; анімоване розгортання. */
@Composable
private fun DetailsCard(state: ResourceUiState) {
    val selected = state.selected ?: Resource.CPU
    SectionCard(modifier = Modifier.animateContentSize().testTag("details_card"), title = "${selected.label}: деталі та історія за ${ResourceMath.HISTORY} вимірювань") {
        val primary = MaterialTheme.colorScheme.primary
        when (selected) {
            Resource.CPU -> {
                Sparkline(state.cpuHistory, primary, threshold = state.settings.cpuWarnPercent.toDouble())
                state.cpu?.let { c ->
                    InfoRow("Завантаження процесом", "${c.value.percent.fmt(1)} %")
                    InfoRow("Ядер / потоків процесу", "${c.value.cores} / ${c.value.threads}")
                    InfoRow("Потік вимірювання", c.thread)
                }
            }
            Resource.MEMORY -> {
                Sparkline(state.memoryHistory, Color(0xFF8E24AA), threshold = state.settings.memoryWarnPercent.toDouble())
                state.memory?.let { m ->
                    val v = m.value
                    InfoRow("Зайнято системою", "${formatBytes(v.totalBytes - v.availableBytes)} з ${formatBytes(v.totalBytes)}")
                    InfoRow("Поріг нестачі пам'яті", formatBytes(v.thresholdBytes))
                    InfoRow("Купа застосунку", "${formatBytes(v.heapUsedBytes)} з ${formatBytes(v.heapMaxBytes)} (${v.heapPercent.fmt(0)} %)")
                    InfoRow("lowMemory", if (v.lowMemory) "так" else "ні")
                    InfoRow("Потік вимірювання", m.thread)
                }
            }
            Resource.BATTERY -> {
                Sparkline(state.batteryHistory, Color(0xFF43A047), threshold = ResourceMath.SAVER_LEVEL.toDouble())
                state.battery?.let { b ->
                    val v = b.value
                    InfoRow("Заряд", "${v.levelPercent} % · ${if (v.charging) "заряджається" else "розряджається"}")
                    InfoRow("Живлення", v.plugged)
                    InfoRow("Температура / напруга", "${v.temperatureC.fmt(1)} °C · ${v.voltageV.fmt(2)} В")
                    InfoRow("Струм", v.currentMa?.let { "${it.fmt(0)} мА" } ?: "недоступно")
                    InfoRow("Стан", v.health)
                }
            }
            Resource.NETWORK -> {
                Sparkline(state.networkHistory, Color(0xFF1E88E5), max = null)
                state.network?.let { n ->
                    val v = n.value
                    InfoRow("Підключення", "${v.transport}${if (v.metered) " (лімітне)" else ""}")
                    InfoRow("Прийом / передача (усі)", "${rateText(v.rxRate)} / ${rateText(v.txRate)}")
                    InfoRow("Прийом застосунком", rateText(v.appRxRate))
                    InfoRow("Отримано застосунком", formatBytes(v.appRxTotal))
                }
            }
            Resource.STORAGE -> state.storage?.let { st ->
                val v = st.value
                LinearProgressIndicator(progress = { (v.usedPercent / 100).toFloat() }, modifier = Modifier.fillMaxWidth())
                InfoRow("Вільно", "${formatBytes(v.freeBytes)} з ${formatBytes(v.totalBytes)}")
                v.appBytes.forEach { (name, bytes) -> InfoRow(name, formatBytes(bytes)) }
                InfoRow("Дані застосунку разом", formatBytes(v.appTotal))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LoadTestsCard(state: ResourceUiState, viewModel: ResourceMonitorViewModel) {
    val t = state.tests
    SectionCard(title = "Перевірка під навантаженням") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { viewModel.toggleCpuStress() }, modifier = Modifier.testTag("btn_cpu_stress")) { Text(if (t.cpuRunning) "Зупинити" else "CPU 10 с") }
            OutlinedButton(onClick = viewModel::runMemoryTest, enabled = t.memoryMb == 0) { Text("Пам'ять 64 МБ") }
            OutlinedButton(onClick = viewModel::runNetworkTest, enabled = !t.networkRunning) { Text("Мережа 5 МБ") }
        }
        if (t.cpuRunning) StatusBadge("Розрахунок несиметрії на всіх ядрах…", Tone.WARN)
        if (t.memoryMb > 0) StatusBadge("Виділено ${t.memoryMb} МБ у купі", Tone.WARN)
        when {
            t.networkError != null -> MessageBanner("Помилка завантаження: ${t.networkError}", Tone.BAD)
            t.networkRunning -> Text("Завантажено ${formatBytes(t.networkBytes)}…")
            t.networkBytes > 0 -> Text("Завантажено ${formatBytes(t.networkBytes)}", fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonitorSettingsCard(settings: MonitorSettings, onChange: (MonitorSettings) -> Unit) {
    SectionCard(title = "Налаштування моніторингу") {
        Text("Період опитування", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MonitorSettings.PERIODS.forEach { p ->
                FilterChip(selected = settings.periodMs == p, onClick = { onChange(settings.copy(periodMs = p)) }, label = { Text("$p мс") }, modifier = Modifier.testTag("period_$p"))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Адаптивне енергозбереження", style = MaterialTheme.typography.bodyMedium)
                Text("При заряді ≤ ${ResourceMath.SAVER_LEVEL} % опитування рідше", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = settings.adaptiveSaver, onCheckedChange = { onChange(settings.copy(adaptiveSaver = it)) })
        }
        ThresholdSlider("Поріг CPU", settings.cpuWarnPercent) { onChange(settings.copy(cpuWarnPercent = it)) }
        ThresholdSlider("Поріг пам'яті", settings.memoryWarnPercent) { onChange(settings.copy(memoryWarnPercent = it)) }
    }
}

/** Повзунок, що записує значення лише після відпускання — DataStore не отримує десятки записів за секунду. */
@Composable
private fun ThresholdSlider(label: String, value: Int, onChange: (Int) -> Unit) {
    var local by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Text("$label: ${local.toInt()} %", style = MaterialTheme.typography.bodyMedium)
    Slider(value = local, onValueChange = { local = it }, onValueChangeFinished = { onChange(local.toInt()) }, valueRange = 10f..100f, steps = 17)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceCard(settings: AppearanceSettings, onChange: (AppearanceSettings) -> Unit) {
    SectionCard(title = "Тема застосунку") {
        Text("Режим", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ThemeMode.entries.forEach { m ->
                FilterChip(selected = settings.mode == m, onClick = { onChange(settings.copy(mode = m)) }, label = { Text(m.label) }, modifier = Modifier.testTag("theme_${m.name}"))
            }
        }
        Text("Палітра", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ThemePalette.entries.forEach { p ->
                FilterChip(selected = settings.palette == p, onClick = { onChange(settings.copy(palette = p)) }, label = { Text(p.label) }, modifier = Modifier.testTag("palette_${p.name}"))
            }
        }
        var scale by remember(settings.fontScale) { mutableFloatStateOf(settings.fontScale) }
        Text("Розмір шрифту: ${(scale * 100).toInt()} %", style = MaterialTheme.typography.bodyMedium)
        Slider(value = scale, onValueChange = { scale = it }, onValueChangeFinished = { onChange(settings.copy(fontScale = scale)) }, valueRange = 0.85f..1.3f, steps = 8)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusBadge("Норма", Tone.GOOD)
            StatusBadge("Увага", Tone.WARN)
            StatusBadge("Аварія", Tone.BAD)
        }
        Text("Вибір зберігається в DataStore і застосовується до всіх занять одразу та після перезапуску", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun rateText(bytesPerSec: Double): String = when {
    bytesPerSec < 1024 -> "${bytesPerSec.fmt(0)} Б/с"
    bytesPerSec < 1024 * 1024 -> "${(bytesPerSec / 1024).fmt(1)} КБ/с"
    else -> "${(bytesPerSec / 1024 / 1024).fmt(2)} МБ/с"
}
