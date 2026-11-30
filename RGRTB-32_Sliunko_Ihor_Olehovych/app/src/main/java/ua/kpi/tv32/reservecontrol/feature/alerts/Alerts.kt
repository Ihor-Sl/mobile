package ua.kpi.tv32.reservecontrol.feature.alerts

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.toggled
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.model.Alert
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory
import ua.kpi.tv32.reservecontrol.domain.model.AlertStatus
import ua.kpi.tv32.reservecontrol.domain.model.Thresholds
import ua.kpi.tv32.reservecontrol.domain.repository.AlertCenter
import ua.kpi.tv32.reservecontrol.domain.repository.AlertRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SettingsRepository
import ua.kpi.tv32.reservecontrol.ui.common.CollectMessages
import ua.kpi.tv32.reservecontrol.ui.common.LocalContainer
import ua.kpi.tv32.reservecontrol.ui.common.LocalSession
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AdaptivePanels
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.ChipGroup
import ua.kpi.tv32.reservecontrol.ui.components.EmptyState
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.components.MessageBanner
import ua.kpi.tv32.reservecontrol.ui.components.SectionCard
import ua.kpi.tv32.reservecontrol.ui.components.SliderRow
import ua.kpi.tv32.reservecontrol.ui.components.StatusBadge
import ua.kpi.tv32.reservecontrol.ui.components.SwitchRow
import ua.kpi.tv32.reservecontrol.ui.components.Tone
import ua.kpi.tv32.reservecontrol.ui.components.tone
import ua.kpi.tv32.reservecontrol.ui.icons.AppIcons

data class AlertsUiState(
    val loading: Boolean = true,
    val alerts: List<Alert> = emptyList(),
    val active: Int = 0,
    val statuses: Set<AlertStatus> = setOf(AlertStatus.ACTIVE, AlertStatus.SNOOZED),
    val categories: Set<AlertCategory> = emptySet(),
    val thresholds: Thresholds = Thresholds(),
    val enabled: Set<AlertCategory> = AlertCategory.entries.toSet(),
)

class AlertsViewModel(
    private val repository: AlertRepository,
    private val center: AlertCenter,
    private val settings: SettingsRepository,
    private val userName: () -> String?,
) : MessageViewModel() {
    private val statuses = MutableStateFlow(setOf(AlertStatus.ACTIVE, AlertStatus.SNOOZED))
    private val categories = MutableStateFlow(emptySet<AlertCategory>())

    val state: StateFlow<AlertsUiState> = combine(
        repository.alerts,
        statuses,
        categories,
        settings.thresholds,
        settings.enabledCategories,
    ) { all, st, cat, t, enabled ->
        AlertsUiState(
            loading = false,
            alerts = all.filter { (st.isEmpty() || it.status in st) && (cat.isEmpty() || it.category in cat) },
            active = all.count { it.status == AlertStatus.ACTIVE },
            statuses = st,
            categories = cat,
            thresholds = t,
            enabled = enabled,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AlertsUiState())

    fun toggle(status: AlertStatus) { statuses.value = statuses.value.toggled(status) }
    fun toggle(category: AlertCategory) { categories.value = categories.value.toggled(category) }

    fun acknowledge(id: Long) = launchSafely { center.acknowledge(id, userName()) }

    fun acknowledgeAll() = launchSafely {
        val ids = state.value.alerts.filter { it.status == AlertStatus.ACTIVE }.map { it.id }
        ids.forEach { center.acknowledge(it, userName()) }
        notify("Підтверджено тривог: ${ids.size}")
    }

    fun snooze(id: Long) = launchSafely {
        center.snooze(id)
        notify("Тривогу відкладено на 1 хв")
    }

    fun clearClosed() = launchSafely { notify("Видалено записів: ${repository.clearClosed()}") }

    fun setThresholds(value: Thresholds) = launchSafely { settings.setThresholds(value) }

    fun setEnabled(category: AlertCategory, value: Boolean) = launchSafely { settings.setCategoryEnabled(category, value) }
}

@Composable
fun AlertsScreen(
    onSite: (String) -> Unit,
    onThresholds: () -> Unit,
    viewModel: AlertsViewModel = containerViewModel { c -> AlertsViewModel(c.alerts, c.alertCenter, c.settings) { c.auth.session.value?.name } },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val container = LocalContainer.current
    val focused by container.focusedAlert.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val list = rememberLazyListState()
    CollectMessages(viewModel)

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    // Тривога, відкрита зі сповіщення, прокручується на екран і виділяється
    LaunchedEffect(focused, state.alerts.size) {
        val index = state.alerts.indexOfFirst { it.id == focused }
        if (index >= 0) list.animateScrollToItem(index)
    }

    // Нова тривога з'являється зверху: якщо користувач на початку списку, він одразу її бачить
    LaunchedEffect(state.alerts.firstOrNull()?.id) { if (focused == null && list.firstVisibleItemIndex <= 2) list.scrollToItem(0) }

    AppScreen(
        title = if (state.active > 0) "Тривоги (${state.active})" else "Тривоги",
        actions = {
            IconButton(
                onClick = onThresholds,
                modifier = Modifier.testTag("open_thresholds"),
            ) { Icon(AppIcons.Settings, "Пороги та сповіщення") }
            IconButton(onClick = viewModel::clearClosed) { Icon(AppIcons.Delete, "Очистити підтверджені") }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            ChipGroup(AlertStatus.entries, { it in state.statuses }, { it.label }, viewModel::toggle, Modifier.padding(horizontal = 12.dp))
            ChipGroup(
                AlertCategory.entries,
                { it in state.categories },
                { it.label },
                viewModel::toggle,
                Modifier.padding(horizontal = 12.dp),
            )
            if (state.active > 1) TextButton(
                onClick = viewModel::acknowledgeAll,
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text("Підтвердити всі") }
            when {
                state.loading -> LoadingBox()
                state.alerts.isEmpty() -> EmptyState(AppIcons.Bell, "Тривог немає", "Порушення порогів з'являться тут автоматично")
                else -> LazyColumn(
                    Modifier.fillMaxSize().testTag("alert_list"),
                    state = list,
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.alerts, key = { it.id }) { a ->
                        AlertCard(
                            a,
                            highlighted = a.id == focused,
                            onSite = onSite,
                            onAck = { viewModel.acknowledge(a.id) },
                            onSnooze = { viewModel.snooze(a.id) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertCard(
    a: Alert,
    highlighted: Boolean,
    onSite: (String) -> Unit,
    onAck: () -> Unit,
    onSnooze: () -> Unit,
    modifier: Modifier,
) {
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
        ),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusBadge(a.category.label, a.category.tone())
                Text(a.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1)
            }
            Text(a.text, style = MaterialTheme.typography.bodyMedium)
            val status = when (a.status) {
                AlertStatus.ACTIVE -> a.status.label
                AlertStatus.SNOOZED -> "Відкладена до ${a.snoozedUntil?.let(TimeText::timeSec)}"
                AlertStatus.ACKNOWLEDGED -> "Підтверджена${a.handledBy?.let { ": $it" }.orEmpty()}"
            }
            Text(
                "${TimeText.dateTime(a.createdAt)} · ${a.origin.label} · $status",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (a.status != AlertStatus.ACKNOWLEDGED) Button(
                    onClick = onAck,
                    modifier = Modifier.testTag("ack_${a.id}"),
                ) { Text("Підтвердити") }
                if (a.status == AlertStatus.ACTIVE) OutlinedButton(onClick = onSnooze) { Text("Відкласти") }
                if (a.facilityId != null) TextButton(onClick = { onSite(a.facilityId) }) { Text("Об'єкт") }
            }
        }
    }
}

@Composable
fun ThresholdsScreen(
    onBack: () -> Unit,
    viewModel: AlertsViewModel = containerViewModel("thresholds") { c -> AlertsViewModel(c.alerts, c.alertCenter, c.settings) { c.auth.session.value?.name } },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val canOperate = LocalSession.current?.role?.canOperate == true
    val t = state.thresholds
    CollectMessages(viewModel)
    AppScreen(title = "Пороги та сповіщення", onBack = onBack) {
        AdaptivePanels(
            main = {
                if (!canOperate) MessageBanner("Змінювати пороги може диспетчер або головний енергетик", Tone.NEUTRAL)
                SectionCard(title = "Пороги телеметрії") {
                    SliderRow(
                        "Відхилення напруги",
                        "±${t.voltageDeviationPercent.fixed(0)} %",
                        t.voltageDeviationPercent.toFloat(),
                        2f..20f,
                        { viewModel.setThresholds(t.copy(voltageDeviationPercent = it.toInt().toDouble())) },
                        enabled = canOperate,
                    )
                    SliderRow(
                        "Несиметрія K2U",
                        "${t.unbalancePercent.fixed(1)} %",
                        t.unbalancePercent.toFloat(),
                        1f..8f,
                        { viewModel.setThresholds(t.copy(unbalancePercent = (it * 2).toInt() / 2.0)) },
                        enabled = canOperate,
                    )
                    SliderRow(
                        "Низький заряд АКБ",
                        "${t.batteryWarnPercent.fixed(0)} %",
                        t.batteryWarnPercent.toFloat(),
                        25f..80f,
                        { viewModel.setThresholds(t.copy(batteryWarnPercent = it.toInt().toDouble())) },
                        enabled = canOperate,
                    )
                    SliderRow(
                        "Критичний заряд АКБ",
                        "${t.batteryCriticalPercent.fixed(0)} %",
                        t.batteryCriticalPercent.toFloat(),
                        10f..24f,
                        { viewModel.setThresholds(t.copy(batteryCriticalPercent = it.toInt().toDouble())) },
                        enabled = canOperate,
                    )
                    SliderRow(
                        "Запас палива менше",
                        "${t.fuelWarnHours.fixed(0)} год",
                        t.fuelWarnHours.toFloat(),
                        2f..24f,
                        { viewModel.setThresholds(t.copy(fuelWarnHours = it.toInt().toDouble())) },
                        enabled = canOperate,
                    )
                    SliderRow(
                        "Температура АКБ",
                        "${t.batteryTempC.fixed(0)} °C",
                        t.batteryTempC.toFloat(),
                        28f..60f,
                        { viewModel.setThresholds(t.copy(batteryTempC = it.toInt().toDouble())) },
                        enabled = canOperate,
                    )
                    TextButton(onClick = { viewModel.setThresholds(Thresholds()) }, enabled = canOperate) { Text("Типові значення") }
                }
            },
            side = {
                SectionCard(title = "Категорії сповіщень") {
                    AlertCategory.entries.forEach { c ->
                        SwitchRow(c.label, c in state.enabled, { viewModel.setEnabled(c, it) }, subtitle = c.description)
                    }
                }
            },
        )
    }
}
