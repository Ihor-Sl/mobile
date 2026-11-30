package ua.kpi.tv32.reservecontrol.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ua.kpi.tv32.reservecontrol.BuildConfig
import ua.kpi.tv32.reservecontrol.core.error.AppError
import ua.kpi.tv32.reservecontrol.core.error.appError
import ua.kpi.tv32.reservecontrol.core.error.runSafely
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.model.Appearance
import ua.kpi.tv32.reservecontrol.domain.model.AuditRecord
import ua.kpi.tv32.reservecontrol.domain.model.FaultScenario
import ua.kpi.tv32.reservecontrol.domain.model.Role
import ua.kpi.tv32.reservecontrol.domain.model.ThemeMode
import ua.kpi.tv32.reservecontrol.domain.model.ThemePalette
import ua.kpi.tv32.reservecontrol.domain.model.UserAccount
import ua.kpi.tv32.reservecontrol.domain.repository.AuthRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SettingsRepository
import ua.kpi.tv32.reservecontrol.ui.common.CollectMessages
import ua.kpi.tv32.reservecontrol.ui.common.LocalSession
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AdaptivePanels
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.ChipGroup
import ua.kpi.tv32.reservecontrol.ui.components.ConfirmDialog
import ua.kpi.tv32.reservecontrol.ui.components.DropdownField
import ua.kpi.tv32.reservecontrol.ui.components.InfoRow
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.components.MessageBanner
import ua.kpi.tv32.reservecontrol.ui.components.NavRow
import ua.kpi.tv32.reservecontrol.ui.components.ScrollColumn
import ua.kpi.tv32.reservecontrol.ui.components.SectionCard
import ua.kpi.tv32.reservecontrol.ui.components.SliderRow
import ua.kpi.tv32.reservecontrol.ui.components.StatusBadge
import ua.kpi.tv32.reservecontrol.ui.components.Tone
import ua.kpi.tv32.reservecontrol.ui.icons.AppIcons

@Composable
fun ProfileScreen(
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onThresholds: () -> Unit,
    onResources: () -> Unit,
    onAdmin: () -> Unit,
    onAbout: () -> Unit,
    onLogout: () -> Unit,
) {
    val session = LocalSession.current
    var confirm by rememberSaveable { mutableStateOf(false) }
    AppScreen(title = "Профіль", onBack = onBack) {
        ScrollColumn(Modifier.padding(horizontal = 12.dp)) {
            if (session != null) SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Icon(AppIcons.Person, null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)) {
                        Text(session.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "@${session.username}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StatusBadge(session.role.label, Tone.NEUTRAL)
                }
                InfoRow("Сесія діє до", TimeText.dateTime(session.expiresAtMs))
                InfoRow("Керування об'єктами", if (session.role.canOperate) "дозволено" else "лише перегляд")
            }
            SectionCard {
                NavRow(AppIcons.Settings, "Вигляд і зв'язок", "Тема, шрифт, режим сервера", onSettings, Modifier.testTag("open_settings"))
                HorizontalDivider()
                NavRow(AppIcons.Bell, "Пороги та сповіщення", "Коли створювати тривоги", onThresholds)
                HorizontalDivider()
                NavRow(
                    AppIcons.Speed,
                    "Ресурси пристрою",
                    "Процесор, пам'ять, батарея, мережа",
                    onResources,
                    Modifier.testTag("open_resources"),
                )
                if (session?.role?.canAdminister == true) {
                    HorizontalDivider()
                    NavRow(AppIcons.Shield, "Адміністрування", "Користувачі та журнал дій", onAdmin, Modifier.testTag("open_admin"))
                }
                HorizontalDivider()
                NavRow(AppIcons.Journal, "Про застосунок", "Версія ${BuildConfig.VERSION_NAME}", onAbout)
            }
            OutlinedButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth().testTag("logout")) { Text("Вийти") }
        }
    }
    if (confirm) ConfirmDialog(
        "Вийти з облікового запису?",
        "Локальні дані залишаться на пристрої.",
        "Вийти",
        onLogout,
        { confirm = false },
    )
}

class SettingsViewModel(private val settings: SettingsRepository) : MessageViewModel() {
    data class State(val appearance: Appearance = Appearance(), val fault: FaultScenario = FaultScenario.NORMAL)

    val state: StateFlow<State> = combine(settings.appearance, settings.fault) { a, f -> State(a, f) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), State())

    fun setAppearance(value: Appearance) = launchSafely { settings.setAppearance(value) }

    fun setFault(value: FaultScenario) = launchSafely {
        settings.setFault(value)
        notify("Режим сервера: ${value.label}")
    }
}

@Composable
fun SettingsScreen(onBack: () -> Unit, viewModel: SettingsViewModel = containerViewModel { SettingsViewModel(it.settings) }) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val a = state.appearance
    CollectMessages(viewModel)
    AppScreen(title = "Вигляд і зв'язок", onBack = onBack) {
        AdaptivePanels(
            main = {
                SectionCard(title = "Тема") {
                    ChipGroup(ThemeMode.entries, { it == a.mode }, { it.label }, { viewModel.setAppearance(a.copy(mode = it)) })
                    Text("Палітра", style = MaterialTheme.typography.labelLarge)
                    ChipGroup(ThemePalette.entries, { it == a.palette }, { it.label }, { viewModel.setAppearance(a.copy(palette = it)) })
                    SliderRow(
                        "Розмір шрифту",
                        "${(a.fontScale * 100).toDouble().fixed(0)} %",
                        a.fontScale,
                        0.85f..1.3f,
                        { viewModel.setAppearance(a.copy(fontScale = (it * 20).toInt() / 20f)) },
                    )
                }
            },
            side = {
                SectionCard(title = "Диспетчерський сервер") {
                    Text(
                        "Сервер імітується всередині застосунку. Сценарій дозволяє перевірити обробку збоїв мережі.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    DropdownField("Сценарій відповіді", FaultScenario.entries, state.fault, { it.label }, viewModel::setFault)
                    if (state.fault != FaultScenario.NORMAL) MessageBanner("Увімкнено імітацію збою: ${state.fault.label}", Tone.WARN)
                }
            },
        )
    }
}

data class AdminUiState(
    val loading: Boolean = true,
    val users: List<UserAccount> = emptyList(),
    val audit: List<AuditRecord> = emptyList(),
    val error: AppError? = null,
)

/** Керування ролями та журнал дій (лише для головного енергетика). */
class AdminViewModel(private val auth: AuthRepository) : MessageViewModel() {
    private val _state = MutableStateFlow(AdminUiState())
    val state: StateFlow<AdminUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            val result = runSafely { auth.users() to auth.audit() }
            val (users, audit) = result.getOrNull() ?: (emptyList<UserAccount>() to emptyList())
            _state.value = AdminUiState(false, users, audit, result.appError)
        }
    }

    fun setRole(user: UserAccount, role: Role) = launchSafely {
        auth.setRole(user.username, role)
        notify("${user.name}: ${role.label}")
        refresh()
    }
}

@Composable
fun AdminScreen(onBack: () -> Unit, viewModel: AdminViewModel = containerViewModel { AdminViewModel(it.auth) }) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val session = LocalSession.current
    CollectMessages(viewModel)
    AppScreen(title = "Адміністрування", onBack = onBack) {
        if (state.loading && state.users.isEmpty()) {
            LoadingBox()
            return@AppScreen
        }
        AdaptivePanels(
            main = {
                state.error?.let { MessageBanner("${it.title}: ${it.message}", Tone.BAD) }
                SectionCard(title = "Користувачі") {
                    state.users.forEachIndexed { i, u ->
                        if (i > 0) HorizontalDivider()
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text("${u.name} (@${u.username})", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${u.email} · з ${TimeText.date(u.createdAt)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (u.username == session?.username) StatusBadge(u.role.label, Tone.NEUTRAL, Modifier.padding(top = 4.dp))
                            else ChipGroup(Role.entries, { it == u.role }, { it.label }, { if (it != u.role) viewModel.setRole(u, it) })
                        }
                    }
                }
            },
            side = {
                SectionCard(title = "Журнал дій", action = { Button(onClick = viewModel::refresh) { Text("Оновити") } }) {
                    if (state.audit.isEmpty()) Text("Записів немає")
                    state.audit.forEach { r ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(r.action, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "${TimeText.dateTime(r.timeMs)} · ${r.user}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            StatusBadge(if (r.success) "успішно" else "відмова", if (r.success) Tone.GOOD else Tone.BAD)
                        }
                    }
                }
            },
        )
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    AppScreen(title = "Про застосунок", onBack = onBack) {
        ScrollColumn(Modifier.padding(horizontal = 12.dp)) {
            SectionCard {
                Text("РезервКонтроль", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Моніторинг і керування системами аварійного електропостачання: мережа, ДБЖ з АКБ, дизель-генератори, автоматичний ввід резерву.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                InfoRow("Версія", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                InfoRow("Тип збірки", BuildConfig.BUILD_TYPE)
                InfoRow("Android", "7.0 і новіші (API 24–34)")
            }
            SectionCard(title = "Розробка") {
                InfoRow("Автор", "Слюнько Ігор, ТВ-32")
                InfoRow("Дисципліна", "РПЗМП, варіант 18")
                InfoRow("Заклад", "КПІ ім. Ігоря Сікорського")
            }
            SectionCard(title = "Дані та бібліотеки") {
                Text(
                    "Усі об'єкти, події та вимірювання вигадані й не стосуються реальних підприємств.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Прогноз погоди: Open-Meteo (CC BY 4.0). Бібліотеки: Jetpack Compose, Navigation, Room, DataStore, WorkManager, Retrofit, OkHttp, kotlinx.serialization, Maps Compose, MPAndroidChart.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
