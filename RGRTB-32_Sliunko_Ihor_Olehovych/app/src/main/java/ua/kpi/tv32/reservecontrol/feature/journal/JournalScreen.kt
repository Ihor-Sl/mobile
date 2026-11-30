package ua.kpi.tv32.reservecontrol.feature.journal

import android.net.Uri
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.core.text.toggled
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.data.files.ExportFormat
import ua.kpi.tv32.reservecontrol.domain.calc.JournalAnalytics
import ua.kpi.tv32.reservecontrol.domain.calc.JournalQuery
import ua.kpi.tv32.reservecontrol.domain.calc.JournalSort
import ua.kpi.tv32.reservecontrol.domain.calc.PeriodPreset
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.ui.common.CollectMessages
import ua.kpi.tv32.reservecontrol.ui.common.LocalSession
import ua.kpi.tv32.reservecontrol.ui.common.LocalSnackbar
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.ChipGroup
import ua.kpi.tv32.reservecontrol.ui.components.DropdownField
import ua.kpi.tv32.reservecontrol.ui.components.EmptyState
import ua.kpi.tv32.reservecontrol.ui.components.LoadingBox
import ua.kpi.tv32.reservecontrol.ui.components.MetricTile
import ua.kpi.tv32.reservecontrol.ui.components.StatusBadge
import ua.kpi.tv32.reservecontrol.ui.components.Tone
import ua.kpi.tv32.reservecontrol.ui.components.tone
import ua.kpi.tv32.reservecontrol.ui.icons.AppIcons

@Composable
fun JournalScreen(
    onEvent: (Long) -> Unit,
    onAnalytics: () -> Unit,
    onReports: () -> Unit,
    viewModel: JournalViewModel = containerViewModel { JournalViewModel(it.journal, it.sites) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val importing by viewModel.importing.collectAsStateWithLifecycle()
    val report by viewModel.report.collectAsStateWithLifecycle()
    val canOperate = LocalSession.current?.role?.canOperate == true
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    var menu by remember { mutableStateOf(false) }
    var filters by rememberSaveable { mutableStateOf(false) }
    CollectMessages(viewModel)

    fun write(uri: Uri, format: ExportFormat) = scope.launch {
        val count = state.events.size
        val ok = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(viewModel.export(format).toByteArray()) } }.isSuccess
        }
        if (ok) viewModel.onExported(count) else snackbar.showSnackbar("Не вдалося записати файл")
    }

    val exportCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let { uri -> write(uri, ExportFormat.CSV) } }
    val exportJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let { uri -> write(uri, ExportFormat.JSON) } }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }.getOrNull() }
            if (text != null) viewModel.importText(text) else snackbar.showSnackbar("Не вдалося прочитати файл")
        }
    }

    AppScreen(
        title = "Журнал відключень",
        actions = {
            IconButton(onClick = onAnalytics, modifier = Modifier.testTag("open_analytics")) { Icon(AppIcons.Chart, "Аналітика") }
            IconButton(onClick = { filters = true }) {
                Icon(
                    AppIcons.Filter,
                    "Фільтри",
                    tint = if (state.query.activeFilters > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { menu = true }, modifier = Modifier.testTag("journal_menu")) {
                if (importing) CircularProgressIndicator(
                    Modifier.padding(10.dp),
                    strokeWidth = 2.dp,
                ) else Icon(AppIcons.Share, "Експорт та імпорт")
            }
            DropdownMenu(menu, { menu = false }) {
                val stamp = TimeText.isoDate(System.currentTimeMillis())
                DropdownMenuItem({ Text("Експорт у CSV") }, { menu = false; exportCsv.launch("journal_$stamp.csv") })
                DropdownMenuItem({ Text("Експорт у JSON") }, { menu = false; exportJson.launch("journal_$stamp.json") })
                if (canOperate) {
                    DropdownMenuItem(
                        { Text("Імпорт із файлу") },
                        { menu = false; import.launch(arrayOf("text/*", "application/json", "application/octet-stream")) },
                    )
                    DropdownMenuItem({ Text("Імпорт зі SCADA") }, { menu = false; viewModel.importScada() })
                }
                DropdownMenuItem({ Text("Звіти PDF") }, { menu = false; onReports() })
            }
        },
        floatingAction = {
            if (canOperate) FloatingActionButton(
                onClick = { onEvent(0) },
                modifier = Modifier.testTag("add_event"),
            ) { Icon(AppIcons.Add, "Додати запис") }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            OutlinedTextField(
                value = state.query.text,
                onValueChange = viewModel::onText,
                placeholder = { Text("Об'єкт або примітка") },
                leadingIcon = { Icon(AppIcons.Search, null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("journal_search"),
            )
            ChipGroup(
                PeriodPreset.entries,
                { it == state.query.preset },
                { it.label },
                { viewModel.onQuery(state.query.copy(preset = it)) },
                Modifier.padding(horizontal = 12.dp),
            )
            state.stats?.let { s ->
                Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricTile("Подій", "${s.count}", Modifier.weight(1f))
                    MetricTile("Годин", s.hours.fixed(0), Modifier.weight(1f))
                    MetricTile("Паливо", "${s.fuelL.fixed(0)} л", Modifier.weight(1f))
                    MetricTile(
                        "Збоїв",
                        "${s.problems}",
                        Modifier.weight(1f),
                        if (s.problems > 0) Tone.WARN else Tone.GOOD,
                        state.query.problemsOnly,
                    ) { viewModel.onQuery(state.query.copy(problemsOnly = !state.query.problemsOnly)) }
                }
            }
            when {
                state.loading -> LoadingBox()
                state.events.isEmpty() -> EmptyState(
                    AppIcons.Journal,
                    "Записів немає",
                    "Змініть період або фільтри",
                    actionLabel = "Скинути",
                    onAction = { viewModel.onQuery(JournalQuery()) },
                )
                else -> LazyColumn(
                    Modifier.fillMaxSize().testTag("journal_list"),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.events, key = { it.id }) { e ->
                        EventCard(
                            e,
                            state.siteName(e.facilityId),
                            canOperate,
                            onClick = { onEvent(e.id) },
                            onDelete = { viewModel.delete(e) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
        }
    }
    if (filters) FilterSheet(state, viewModel::onQuery) { filters = false }
    report?.let { r ->
        AlertDialog(
            onDismissRequest = viewModel::closeReport,
            title = { Text("Імпорт завершено") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Додано: ${r.added}. Уже були в журналі: ${r.duplicates}. Відхилено: ${r.issues.size}.")
                    r.issues.take(8).forEach { Text("• ${if (it.line > 0) "рядок ${it.line}: " else ""}${it.message}", style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = { TextButton(onClick = viewModel::closeReport) { Text("Гаразд") } },
        )
    }
}

@Composable
private fun EventCard(e: OutageEvent, site: String, canOperate: Boolean, onClick: () -> Unit, onDelete: () -> Unit, modifier: Modifier) {
    Card(
        onClick = onClick,
        enabled = canOperate,
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            disabledContentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        site,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    StatusBadge(e.status.label, e.status.tone())
                }
                Text("${TimeText.dateTime(e.startedAt)} · ${e.cause.label}", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${e.durationMin} хв · ${e.source.label} · ${e.loadKw.fmt()} кВт · ${e.energyKwh.fixed(0)} кВт·год" + (if (e.fuelL > 0) " · ${e.fuelL.fmt()} л" else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (e.note.isNotBlank()) Text(
                    e.note,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (canOperate) IconButton(onClick = onDelete) { Icon(AppIcons.Delete, "Видалити запис", tint = MaterialTheme.colorScheme.outline) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheet(state: JournalUiState, onQuery: (JournalQuery) -> Unit, onDismiss: () -> Unit) {
    val q = state.query
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Фільтри журналу", style = MaterialTheme.typography.titleLarge)
            val options: List<Site?> = listOf<Site?>(null) + state.sites
            DropdownField(
                "Об'єкт",
                options,
                options.firstOrNull { it?.id == q.facilityId },
                { it?.facility?.name ?: "Усі об'єкти" },
                { onQuery(q.copy(facilityId = it?.id)) },
            )
            Text("Джерело", style = MaterialTheme.typography.labelLarge)
            ChipGroup(JournalAnalytics.SOURCES, { it in q.sources }, { it.label }, { onQuery(q.copy(sources = q.sources.toggled(it))) })
            Text("Причина", style = MaterialTheme.typography.labelLarge)
            ChipGroup(OutageCause.entries, { it in q.causes }, { it.label }, { onQuery(q.copy(causes = q.causes.toggled(it))) })
            Text("Сортування", style = MaterialTheme.typography.labelLarge)
            ChipGroup(JournalSort.entries, { it == q.sort }, { it.label }, { onQuery(q.copy(sort = it)) })
            FilterChip(
                q.descending,
                { onQuery(q.copy(descending = !q.descending)) },
                { Text(if (q.descending) "За спаданням" else "За зростанням") },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onQuery(JournalQuery(text = q.text, preset = q.preset)) }) { Text("Скинути") }
                Button(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Показати ${state.events.size}") }
            }
        }
    }
}
