package ua.kpi.tv32.reservecontrol.feature.reports

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import ua.kpi.tv32.reservecontrol.core.text.formatBytes
import ua.kpi.tv32.reservecontrol.core.text.toggled
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.data.files.AttachmentFiles
import ua.kpi.tv32.reservecontrol.data.files.ReportFile
import ua.kpi.tv32.reservecontrol.data.files.ReportGenerator
import ua.kpi.tv32.reservecontrol.domain.calc.JournalAnalytics
import ua.kpi.tv32.reservecontrol.domain.calc.PeriodPreset
import ua.kpi.tv32.reservecontrol.domain.model.AttachmentKind
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.report.ReportData
import ua.kpi.tv32.reservecontrol.domain.report.ReportPhoto
import ua.kpi.tv32.reservecontrol.domain.report.ReportRequest
import ua.kpi.tv32.reservecontrol.domain.report.ReportSection
import ua.kpi.tv32.reservecontrol.domain.repository.AttachmentRepository
import ua.kpi.tv32.reservecontrol.domain.repository.JournalRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SiteRepository
import ua.kpi.tv32.reservecontrol.feature.documents.share
import ua.kpi.tv32.reservecontrol.ui.common.CollectMessages
import ua.kpi.tv32.reservecontrol.ui.common.MessageViewModel
import ua.kpi.tv32.reservecontrol.ui.common.containerViewModel
import ua.kpi.tv32.reservecontrol.ui.components.AdaptivePanels
import ua.kpi.tv32.reservecontrol.ui.components.AppScreen
import ua.kpi.tv32.reservecontrol.ui.components.ChipGroup
import ua.kpi.tv32.reservecontrol.ui.components.DropdownField
import ua.kpi.tv32.reservecontrol.ui.components.SectionCard
import ua.kpi.tv32.reservecontrol.ui.icons.AppIcons

data class ReportsUiState(
    val sites: List<Site> = emptyList(),
    val siteId: String? = null,
    val preset: PeriodPreset = PeriodPreset.MONTH,
    val sections: Set<ReportSection> = ReportSection.entries.toSet(),
    val progress: Float? = null,
    val reports: List<ReportFile> = emptyList(),
)

class ReportsViewModel(
    private val sites: SiteRepository,
    private val journal: JournalRepository,
    private val attachments: AttachmentRepository,
    private val files: AttachmentFiles,
    private val generator: ReportGenerator,
    private val responsible: () -> String,
    private val now: () -> Long = System::currentTimeMillis,
) : MessageViewModel() {
    private data class Options(
        val siteId: String? = null,
        val preset: PeriodPreset = PeriodPreset.MONTH,
        val sections: Set<ReportSection> = ReportSection.entries.toSet(),
        val progress: Float? = null,
    )

    private val options = MutableStateFlow(Options())
    private var job: Job? = null

    val state: StateFlow<ReportsUiState> = combine(sites.sites, options, generator.reports) { list, o, reports ->
        ReportsUiState(list, o.siteId, o.preset, o.sections, o.progress, reports)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReportsUiState())

    init {
        launchSafely { generator.refresh() }
    }

    fun setSite(id: String?) = options.update { it.copy(siteId = id) }
    fun setPreset(value: PeriodPreset) = options.update { it.copy(preset = value) }
    fun toggle(section: ReportSection) = options.update { it.copy(sections = it.sections.toggled(section)) }

    fun generate() {
        val o = options.value
        if (o.progress != null) return
        if (o.sections.isEmpty()) {
            notify("Оберіть хоча б один розділ")
            return
        }
        options.update { it.copy(progress = 0f) }
        job = launchSafely {
            val all = sites.sites.first()
            val selected = all.filter { o.siteId == null || it.id == o.siteId }
            val events = journal.events.first()
            val photos = attachments.all.first()
                .filter { a -> a.kind == AttachmentKind.PHOTO && selected.any { it.id == a.facilityId } }
                .map { ReportPhoto("${it.title} (${TimeText.date(it.createdAt)})", files.file(it)) }
            val title = selected.singleOrNull()?.facility?.name ?: "Усі об'єкти"
            val request = ReportRequest(title, responsible(), JournalAnalytics.range(o.preset, now(), events), o.sections)
            val data = ReportData.build(request, selected, events, photos, now())
            val report = generator.generate(data) { p -> options.update { it.copy(progress = p) } }
            notify("Звіт сформовано: ${report.pages} стор., ${formatBytes(report.sizeBytes)}")
        }.also { it.invokeOnCompletion { options.update { o2 -> o2.copy(progress = null) } } }
    }

    fun cancel() { job?.cancel() }

    fun delete(report: ReportFile) = launchSafely { generator.delete(report) }

    suspend fun page(report: ReportFile, index: Int): Bitmap? = runCatching { generator.page(report, index, 1200) }.getOrNull()
}

@Composable
fun ReportsScreen(
    onBack: () -> Unit,
    viewModel: ReportsViewModel = containerViewModel { c -> ReportsViewModel(c.sites, c.journal, c.attachments, c.attachmentFiles, c.reports, { c.auth.session.value?.name.orEmpty() }) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var opened by remember { mutableStateOf<ReportFile?>(null) }
    CollectMessages(viewModel)
    AppScreen(title = "Звіти PDF", onBack = onBack) {
        AdaptivePanels(
            main = {
                SectionCard(title = "Новий звіт") {
                    val options: List<Site?> = listOf<Site?>(null) + state.sites
                    DropdownField(
                        "Об'єкт",
                        options,
                        options.firstOrNull { it?.id == state.siteId },
                        { it?.facility?.name ?: "Усі об'єкти" },
                        { viewModel.setSite(it?.id) },
                    )
                    Text("Період", style = MaterialTheme.typography.labelLarge)
                    ChipGroup(PeriodPreset.entries, { it == state.preset }, { it.label }, viewModel::setPreset)
                    Text("Розділи", style = MaterialTheme.typography.labelLarge)
                    ChipGroup(ReportSection.entries, { it in state.sections }, { it.title }, viewModel::toggle)
                    val progress = state.progress
                    if (progress != null) {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = viewModel::cancel, modifier = Modifier.fillMaxWidth()) { Text("Скасувати") }
                    } else {
                        Button(
                            onClick = viewModel::generate,
                            modifier = Modifier.fillMaxWidth().testTag("generate"),
                        ) { Text("Сформувати звіт") }
                    }
                }
            },
            side = {
                SectionCard(title = "Збережені звіти") {
                    if (state.reports.isEmpty()) Text("Звітів ще немає", style = MaterialTheme.typography.bodyMedium)
                    state.reports.forEachIndexed { i, r ->
                        if (i > 0) HorizontalDivider()
                        Row(
                            Modifier.fillMaxWidth().clickable { opened = r }.padding(vertical = 4.dp).testTag("report_$i"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    r.file.nameWithoutExtension.replace('_', ' '),
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${TimeText.dateTime(r.createdAt)} · ${r.pages} стор. · ${formatBytes(r.sizeBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { share(context, r.file, "application/pdf") }) { Icon(AppIcons.Share, "Передати") }
                            IconButton(onClick = { viewModel.delete(r) }) { Icon(AppIcons.Delete, "Видалити") }
                        }
                    }
                }
            },
        )
    }
    opened?.let { ReportViewer(it, viewModel, onDismiss = { opened = null }) }
}

@Composable
private fun ReportViewer(report: ReportFile, viewModel: ReportsViewModel, onDismiss: () -> Unit) {
    var page by remember { mutableIntStateOf(0) }
    val bitmap by produceState<Bitmap?>(null, report, page) { value = viewModel.page(report, page) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(AppIcons.Close, "Закрити") }
                    Text(
                        "Сторінка ${page + 1} з ${report.pages}",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { page-- }, enabled = page > 0) { Text("‹ Назад") }
                    TextButton(onClick = { page++ }, enabled = page < report.pages - 1) { Text("Далі ›") }
                }
                Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    bitmap?.let { Image(it.asImageBitmap(), "Сторінка ${page + 1}", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
                }
            }
        }
    }
}
