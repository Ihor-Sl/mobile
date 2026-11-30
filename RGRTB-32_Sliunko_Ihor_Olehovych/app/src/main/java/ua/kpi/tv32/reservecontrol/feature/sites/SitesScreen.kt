package ua.kpi.tv32.reservecontrol.feature.sites

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.core.text.toggled
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.calc.SiteItem
import ua.kpi.tv32.reservecontrol.domain.calc.SiteQuery
import ua.kpi.tv32.reservecontrol.domain.calc.SiteSort
import ua.kpi.tv32.reservecontrol.domain.model.FacilityType
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.Readiness
import ua.kpi.tv32.reservecontrol.ui.common.CollectMessages
import ua.kpi.tv32.reservecontrol.ui.common.LocalSession
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.ChipGroup
import ua.kpi.tv32.reservecontrol.ui.components.EmptyState
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.components.MessageBanner
import ua.kpi.tv32.reservecontrol.ui.components.StatusBadge
import ua.kpi.tv32.reservecontrol.ui.components.Tone
import ua.kpi.tv32.reservecontrol.ui.components.colors
import ua.kpi.tv32.reservecontrol.ui.components.tone
import ua.kpi.tv32.reservecontrol.ui.icons.AppIcons

private val LOCATION = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

/** Реєстр об'єктів: список і мапа; на широкому екрані показуються поруч. */
@Composable
fun SitesScreen(
    onOpen: (String) -> Unit,
    onCreate: () -> Unit,
    viewModel: SitesViewModel = containerViewModel { SitesViewModel(it.sites, it.location) },
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val sync by viewModel.sync.collectAsStateWithLifecycle()
    val canOperate = LocalSession.current?.role?.canOperate == true
    var showMap by rememberSaveable { mutableStateOf(false) }
    var wideScreen by remember { mutableStateOf(false) }
    var filters by rememberSaveable { mutableStateOf(false) }
    CollectMessages(viewModel)

    fun granted() = LOCATION.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        viewModel.onPermission(result.values.any { it })
    }
    // Дозвіл міг змінитися в налаштуваннях, поки застосунок був у фоні
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onPermission(granted()) }

    AppScreen(
        title = "Об'єкти",
        actions = {
            // На широкому екрані список і мапа видно одночасно
            if (!wideScreen) IconButton(onClick = { showMap = !showMap }, modifier = Modifier.testTag("toggle_map")) {
                Icon(if (showMap) AppIcons.Journal else AppIcons.Map, if (showMap) "Показати список" else "Показати мапу")
            }
            IconButton(onClick = viewModel::synchronize, enabled = !sync.running, modifier = Modifier.testTag("sync")) {
                if (sync.running) CircularProgressIndicator(
                    Modifier.padding(10.dp),
                    strokeWidth = 2.dp,
                ) else Icon(AppIcons.Sync, "Синхронізувати")
            }
        },
        floatingAction = {
            if (canOperate) FloatingActionButton(
                onClick = onCreate,
                modifier = Modifier.testTag("add_site"),
            ) { Icon(AppIcons.Add, "Додати об'єкт") }
        },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 700.dp
            LaunchedEffect(wide) { wideScreen = wide }
            val map: @Composable (Modifier) -> Unit = { m ->
                SiteMap(
                    state.items,
                    state.selectedId,
                    onSelect = viewModel::select,
                    onOpen = onOpen,
                    myLocation = state.location,
                    modifier = m,
                )
            }
            val list: @Composable (Modifier) -> Unit = { m ->
                Column(m) {
                    SearchBar(state, onText = viewModel::onText, onFilters = { filters = true })
                    sync.retry?.let { MessageBanner(it, Tone.WARN, Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }
                    if (state.pending > 0) {
                        MessageBanner(
                            "Не передано на сервер: ${state.pending}",
                            Tone.WARN,
                            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                    SiteList(state, onOpen = onOpen, onSelect = viewModel::select, onReset = { viewModel.onQuery(SiteQuery()) })
                }
            }
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    list(Modifier.weight(1f).fillMaxHeight())
                    map(Modifier.weight(1f).fillMaxHeight())
                }
            } else if (showMap) {
                Column(Modifier.fillMaxSize()) {
                    LocationBanner(
                        state,
                        hasPermission = granted(),
                        onRequest = { launcher.launch(LOCATION) },
                        onNearest = viewModel::select,
                    )
                    map(Modifier.weight(1f).fillMaxWidth())
                }
            } else {
                list(Modifier.fillMaxSize())
            }
        }
    }
    if (filters) {
        FilterSheet(
            state,
            onQuery = viewModel::onQuery,
            hasPermission = granted(),
            onRequest = { launcher.launch(LOCATION) },
            onDismiss = { filters = false },
        )
    }
}

@Composable
private fun SearchBar(state: SitesUiState, onText: (String) -> Unit, onFilters: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = state.query.text,
            onValueChange = onText,
            placeholder = { Text("Пошук об'єкта або номера", maxLines = 1) },
            leadingIcon = { Icon(AppIcons.Search, null) },
            trailingIcon = { if (state.query.text.isNotEmpty()) IconButton(onClick = { onText("") }) { Icon(AppIcons.Close, "Очистити") } },
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("search"),
        )
        IconButton(onClick = onFilters, modifier = Modifier.testTag("filters")) {
            Icon(
                AppIcons.Filter,
                "Фільтри",
                tint = if (state.query.activeFilters > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SiteList(state: SitesUiState, onOpen: (String) -> Unit, onSelect: (String?) -> Unit, onReset: () -> Unit) {
    val listState = rememberLazyListState()
    // Вибір маркера на мапі прокручує список до відповідної картки
    LaunchedEffect(state.selectedId) {
        val index = state.items.indexOfFirst { it.site.id == state.selectedId }
        if (index >= 0) listState.animateScrollToItem(index + 1)
    }
    when {
        state.loading -> LoadingBox()
        state.items.isEmpty() -> EmptyState(
            AppIcons.Search,
            "Нічого не знайдено",
            "Змініть пошуковий запит або фільтри",
            actionLabel = "Скинути",
            onAction = onReset,
        )
        else -> LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("site_list"),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "count") {
                Text(
                    "Показано ${state.items.size} з ${state.total} · ${state.query.sort.label.lowercase()}${if (state.query.descending) " ↓" else " ↑"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(state.items, key = { it.site.id }) { item ->
                SiteCard(
                    item,
                    selected = item.site.id == state.selectedId,
                    onClick = { onSelect(item.site.id); onOpen(item.site.id) },
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }
}

@Composable
fun SiteCard(item: SiteItem, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val f = item.facility
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().testTag("site_${f.id}"),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
        ),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    f.name,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                StatusBadge(f.status.label, f.status.tone())
            }
            Text(
                "${f.type.label} · ${f.address}" + (item.distanceKm?.let { " · ${it.fmt()} км" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val share = (item.assessment.totalHours / item.assessment.requiredHours).coerceIn(0.0, 1.0)
            val (_, color) = item.assessment.readiness.tone().colors()
            LinearProgressIndicator(
                progress = { share.toFloat() },
                color = color,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth().height(6.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${TimeText.hours(item.assessment.totalHours)} з ${item.assessment.requiredHours.fixed(0)} год",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                if (f.pendingSync) Text(
                    "не синхронізовано · ",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                StatusBadge(item.assessment.readiness.label, item.assessment.readiness.tone())
            }
        }
    }
}

@Composable
private fun LocationBanner(state: SitesUiState, hasPermission: Boolean, onRequest: () -> Unit, onNearest: (String) -> Unit) {
    val modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
    when {
        !hasPermission -> MessageBanner(
            "Надайте доступ до геолокації, щоб бачити відстані",
            Tone.NEUTRAL,
            modifier,
        ) { TextButton(onClick = onRequest) { Text("Надати") } }
        state.locationError -> MessageBanner("Не вдалося визначити позицію. Перевірте GPS", Tone.WARN, modifier)
        state.nearest != null -> MessageBanner(
            "Найближчий резерв: ${state.nearest.facility.name}, ${state.nearest.distanceKm!!.fmt()} км",
            Tone.GOOD,
            modifier,
        ) {
            TextButton(onClick = { onNearest(state.nearest.site.id) }) { Text("Показати") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheet(
    state: SitesUiState,
    onQuery: (SiteQuery) -> Unit,
    hasPermission: Boolean,
    onRequest: () -> Unit,
    onDismiss: () -> Unit,
) {
    val q = state.query
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Фільтри та сортування", style = MaterialTheme.typography.titleLarge)
            Text("Тип об'єкта", style = MaterialTheme.typography.labelLarge)
            ChipGroup(FacilityType.entries, { it in q.types }, { it.label }, { onQuery(q.copy(types = q.types.toggled(it))) })
            Text("Стан", style = MaterialTheme.typography.labelLarge)
            ChipGroup(PowerStatus.entries, { it in q.statuses }, { it.label }, { onQuery(q.copy(statuses = q.statuses.toggled(it))) })
            Text("Готовність резерву", style = MaterialTheme.typography.labelLarge)
            ChipGroup(Readiness.entries, { it in q.readiness }, { it.label }, { onQuery(q.copy(readiness = q.readiness.toggled(it))) })
            Text("Сортування", style = MaterialTheme.typography.labelLarge)
            ChipGroup(SiteSort.entries, { it == q.sort }, { it.label }, {
                if (it == SiteSort.DISTANCE && !hasPermission) onRequest()
                onQuery(q.copy(sort = it))
            })
            FilterChip(
                selected = q.descending,
                onClick = { onQuery(q.copy(descending = !q.descending)) },
                label = { Text(if (q.descending) "За спаданням" else "За зростанням") },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onQuery(SiteQuery(text = q.text)) }) { Text("Скинути") }
                Button(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Показати ${state.items.size}") }
            }
        }
    }
}
