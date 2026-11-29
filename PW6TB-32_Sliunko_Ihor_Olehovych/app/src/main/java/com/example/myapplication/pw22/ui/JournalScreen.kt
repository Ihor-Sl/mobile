package com.example.myapplication.pw22.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.core.AppServices
import com.example.myapplication.journal.JournalFormat
import com.example.myapplication.journal.OutageCause
import com.example.myapplication.journal.OutageRecord
import com.example.myapplication.journal.OutageStatus
import com.example.myapplication.journal.PowerSource
import com.example.myapplication.pw22.domain.FormField
import com.example.myapplication.pw22.domain.JournalSort
import com.example.myapplication.pw22.domain.PeriodPreset
import com.example.myapplication.pw22.domain.RecordForm
import com.example.myapplication.pw22.viewmodel.JournalUiState
import com.example.myapplication.pw22.viewmodel.JournalViewModel
import com.example.myapplication.ui.common.AdaptivePanels
import com.example.myapplication.ui.common.InfoRow
import com.example.myapplication.ui.common.MessageBanner
import com.example.myapplication.ui.common.MetricTile
import com.example.myapplication.ui.common.ScreenTitle
import com.example.myapplication.ui.common.SectionCard
import com.example.myapplication.ui.common.StatusBadge
import com.example.myapplication.ui.common.Tone
import com.example.myapplication.ui.common.fmt
import com.example.myapplication.ui.common.formatBytes
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy")
private val STAMP = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss")

/** Екран ПЗ 22: журнал відключень у CSV і JSON, імпорт/експорт, аналітика за період із графіком. */
@Composable
fun JournalScreen() {
    val context = LocalContext.current
    val viewModel: JournalViewModel = viewModel { JournalViewModel(AppServices.journal(context.applicationContext)) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var showForm by rememberSaveable { mutableStateOf(false) }
    var exportSelection by remember { mutableStateOf(true) }

    // Storage Access Framework: користувач сам обирає файл, дозволи на сховище не потрібні
    val openDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val (name, text) = withContext(Dispatchers.IO) { readDocument(context, uri) }
                viewModel.import(name, text)
            } catch (e: Exception) {
                viewModel.onError("Не вдалося прочитати файл: ${e.message}")
            }
        }
    }
    val onExport: (JournalFormat, Uri?) -> Unit = { format, uri ->
        if (uri != null) scope.launch {
            try {
                val text = viewModel.exportText(format, exportSelection)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                }
                viewModel.onExported(uri.lastPathSegment ?: format.fileName)
            } catch (e: Exception) {
                viewModel.onError("Не вдалося зберегти файл: ${e.message}")
            }
        }
    }
    val exportCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(JournalFormat.CSV.mime)) { onExport(JournalFormat.CSV, it) }
    val exportJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(JournalFormat.JSON.mime)) { onExport(JournalFormat.JSON, it) }

    AdaptivePanels(
        main = {
            ScreenTitle("Журнал відключень", "${state.total} записів · аналітика за обраний період")
            if (state.busy || !state.ready) LinearProgressIndicator(Modifier.fillMaxWidth())
            PeriodCard(state, viewModel)
            StatsCard(state)
            ChartCard(state)
            RecordsCard(state, viewModel)
        },
        side = {
            state.message?.let { MessageCard(it.text, it.tone, it.issues.map { i -> if (i.line > 0) "Рядок/запис ${i.line}: ${i.message}" else i.message }, viewModel::dismissMessage) }
            FilesCard(state, viewModel)
            SectionCard(title = "Обмін файлами") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Експортувати лише вибірку (${state.records.size})", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = exportSelection, onCheckedChange = { exportSelection = it })
                }
                FlowRow2 {
                    Button(onClick = { openDocument.launch(arrayOf("text/*", "application/json", "application/octet-stream")) }, modifier = Modifier.testTag("btn_import")) { Text("Імпорт з пристрою…") }
                    OutlinedButton(onClick = { exportCsv.launch("outages_${LocalDate.now()}.csv") }) { Text("Експорт CSV…") }
                    OutlinedButton(onClick = { exportJson.launch("outages_${LocalDate.now()}.json") }) { Text("Експорт JSON…") }
                }
                FlowRow2 {
                    Button(onClick = { showForm = true }, modifier = Modifier.testTag("btn_add_record")) { Text("Новий запис") }
                    TextButton(onClick = viewModel::resetSample) { Text("Скинути до прикладу") }
                    TextButton(onClick = viewModel::deleteFiles) { Text("Видалити файли") }
                }
            }
            state.preview?.let { (format, text) -> PreviewCard(format, text) }
        },
    )
    if (showForm) RecordDialog(onDismiss = { showForm = false }, onSubmit = { form, onErrors -> viewModel.add(form) { errors -> onErrors(errors); if (errors.isEmpty()) showForm = false } })
}

/** Ім'я та текст документа, вибраного через SAF; файли понад 5 МБ відхиляються. */
private fun readDocument(context: Context, uri: Uri): Pair<String?, String> {
    var name: String? = null
    var size = -1L
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            name = c.getString(0)
            size = if (c.isNull(1)) -1 else c.getLong(1)
        }
    }
    require(size <= MAX_IMPORT_BYTES) { "файл більший за 5 МБ" }
    val text = context.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
    return name to text
}

private const val MAX_IMPORT_BYTES = 5L * 1024 * 1024

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRow2(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PeriodCard(state: JournalUiState, viewModel: JournalViewModel) {
    var pickRange by remember { mutableStateOf(false) }
    val f = state.filter
    SectionCard(title = "Період і фільтри") {
        FlowRow2 {
            PeriodPreset.entries.forEach { p ->
                FilterChip(
                    selected = f.preset == p,
                    onClick = { if (p == PeriodPreset.CUSTOM) pickRange = true else viewModel.setPreset(p) },
                    label = { Text(p.label) },
                    modifier = Modifier.testTag("period_${p.name}"),
                )
            }
        }
        val days = ChronoUnit.DAYS.between(state.from, state.to) + 1
        Text("${state.from.format(DATE)} – ${state.to.format(DATE)} ($days діб, ${if (state.weekly) "по тижнях" else "по днях"})", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text("Джерело живлення", style = MaterialTheme.typography.labelLarge)
        FlowRow2 {
            PowerSource.entries.forEach { s ->
                FilterChip(selected = s in f.sources, onClick = { viewModel.toggleSource(s) }, label = { Text(s.label) })
            }
        }
        Text("Причина", style = MaterialTheme.typography.labelLarge)
        FlowRow2 {
            OutageCause.entries.forEach { c ->
                FilterChip(selected = c in f.causes, onClick = { viewModel.toggleCause(c) }, label = { Text(c.label) })
            }
        }
        Text("Сортування (повторне натискання змінює напрямок)", style = MaterialTheme.typography.labelLarge)
        FlowRow2 {
            JournalSort.entries.forEach { s ->
                val arrow = if (f.sort == s) (if (f.descending) " ↓" else " ↑") else ""
                FilterChip(selected = f.sort == s, onClick = { viewModel.setSort(s) }, label = { Text(s.label + arrow) })
            }
        }
    }
    if (pickRange) {
        val picker = rememberDateRangePickerState(
            initialSelectedStartDateMillis = state.from.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
            initialSelectedEndDateMillis = state.to.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { pickRange = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val start = picker.selectedStartDateMillis
                        val end = picker.selectedEndDateMillis ?: start
                        if (start != null && end != null) viewModel.setCustomRange(start.toDate(), end.toDate())
                        pickRange = false
                    },
                ) { Text("Застосувати") }
            },
            dismissButton = { TextButton(onClick = { pickRange = false }) { Text("Скасувати") } },
        ) {
            DateRangePicker(state = picker, title = { Text("Період аналітики", Modifier.padding(16.dp)) }, modifier = Modifier.weight(1f))
        }
    }
}

private fun Long.toDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

@Composable
private fun StatsCard(state: JournalUiState) {
    val s = state.stats
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MetricTile("Відключень", s.count.toString(), Modifier.weight(1f))
        MetricTile("Без мережі", "${s.hours.fmt(1)} год", Modifier.weight(1f), Tone.WARN)
        MetricTile("Сер. тривалість", "${s.averageMin.fmt(0)} хв", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MetricTile("Енергія, МВт·год", (s.energyKwh / 1000).fmt(1), Modifier.weight(1f))
        MetricTile("Паливо ДГУ", "${s.fuelL.fmt(0)} л", Modifier.weight(1f), Tone.WARN)
        MetricTile("Збої/затримки", s.problems.toString(), Modifier.weight(1f), if (s.problems > 0) Tone.BAD else Tone.GOOD)
    }
}

@Composable
private fun ChartCard(state: JournalUiState) {
    var selected by remember(state.buckets) { mutableStateOf<Int?>(null) }
    SectionCard(title = if (state.weekly) "Години без мережі по тижнях" else "Години без мережі по днях") {
        JournalChart(state.buckets, onSelect = { selected = it })
        val b = selected?.let { state.buckets.getOrNull(it) }
        Column(Modifier.animateContentSize()) {
            if (b != null) {
                Text(if (state.weekly) "Тиждень з ${b.start.format(DATE)}" else b.start.format(DATE), style = MaterialTheme.typography.titleSmall)
                InfoRow("Відключень", b.count.toString())
                PowerSource.entries.forEach { s -> InfoRow(s.label, "${b.hours[s]?.fmt(2)} год") }
                InfoRow("Паливо ДГУ", "${b.fuelL.fmt(1)} л")
            } else {
                Text("Натисніть на стовпчик для деталей; щипок — масштаб", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        LongestRow(state)
    }
}

@Composable
private fun LongestRow(state: JournalUiState) {
    val longest = state.stats.longest ?: return
    InfoRow("Найдовше", "${longest.date.format(DATE)} ${longest.start}, ${longest.durationMin} хв (${longest.source.label})")
}

@Composable
private fun RecordsCard(state: JournalUiState, viewModel: JournalViewModel) {
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    var expanded by rememberSaveable { mutableStateOf<Int?>(null) }
    SectionCard(title = "Записи (${state.records.size})") {
        if (state.records.isEmpty()) Text("Немає записів, що відповідають фільтру", color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.records.take(shown).forEach { r ->
            RecordRow(r, expanded == r.id, onClick = { expanded = if (expanded == r.id) null else r.id }, onDelete = { viewModel.delete(r.id) })
            HorizontalDivider()
        }
        if (state.records.size > shown) TextButton(onClick = { shown += PAGE }) { Text("Показати ще (${state.records.size - shown})") }
    }
}

private const val PAGE = 20

@Composable
private fun RecordRow(r: OutageRecord, expanded: Boolean, onClick: () -> Unit, onDelete: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp).animateContentSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${r.date.format(DATE)} ${r.start}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text("${r.durationMin} хв", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            StatusBadge(r.source.label, if (r.status == OutageStatus.OK) Tone.NEUTRAL else Tone.BAD)
        }
        AnimatedVisibility(expanded) {
            Column {
                InfoRow("Причина", r.cause.label)
                InfoRow("Навантаження / енергія", "${r.loadKw.fmt(0)} кВт / ${r.energyKwh.fmt(1)} кВт·год")
                InfoRow("Паливо", "${r.fuelL.fmt(1)} л")
                InfoRow("Стан", r.status.label)
                if (r.note.isNotEmpty()) InfoRow("Примітка", r.note)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("#${r.id}", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDelete) { Text("Видалити") }
                }
            }
        }
    }
}

@Composable
private fun FilesCard(state: JournalUiState, viewModel: JournalViewModel) {
    SectionCard(title = "Файли у внутрішньому сховищі") {
        JournalFormat.entries.forEach { format ->
            val info = state.files[format]
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(format.fileName, style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                if (state.active == format) StatusBadge("активний", Tone.GOOD)
            }
            Text(
                if (info?.exists == true) "${formatBytes(info.sizeBytes)} · змінено ${Instant.ofEpochMilli(info.modifiedMs).atZone(java.time.ZoneId.systemDefault()).format(STAMP)}" else "файл відсутній",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow2 {
                OutlinedButton(onClick = { viewModel.load(format) }, enabled = info?.exists == true, modifier = Modifier.testTag("load_${format.name}")) { Text("Завантажити") }
                OutlinedButton(onClick = { viewModel.save(format) }, modifier = Modifier.testTag("save_${format.name}")) { Text("Зберегти") }
                TextButton(onClick = { viewModel.showPreview(format) }, enabled = info?.exists == true) { Text(if (state.preview?.first == format) "Сховати" else "Вміст") }
            }
        }
        Text("Зміни автоматично зберігаються в активний файл", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MessageCard(text: String, tone: Tone, details: List<String>, onDismiss: () -> Unit) {
    Column(Modifier.testTag("journal_message")) {
        MessageBanner(text, tone)
        details.take(6).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp, top = 2.dp)) }
        if (details.size > 6) Text("… ще ${details.size - 6}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp))
        TextButton(onClick = onDismiss) { Text("Закрити") }
    }
}

@Composable
private fun PreviewCard(format: JournalFormat, text: String) {
    SectionCard(title = "Вміст ${format.fileName} (перші рядки)") {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            softWrap = false,
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        )
    }
}

/** Форма нового запису з перевіркою полів; помилки підсвічують відповідні поля. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecordDialog(onDismiss: () -> Unit, onSubmit: (RecordForm, (Map<FormField, String>) -> Unit) -> Unit) {
    var form by remember { mutableStateOf(RecordForm(date = LocalDate.now().toString())) }
    var errors by remember { mutableStateOf<Map<FormField, String>>(emptyMap()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новий запис журналу") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Field("Дата (рррр-мм-дд)", form.date, errors[FormField.DATE], "field_date") { form = form.copy(date = it) }
                Field("Початок (гг:хх)", form.start, errors[FormField.START], "field_start") { form = form.copy(start = it) }
                Field("Тривалість, хв", form.duration, errors[FormField.DURATION], "field_duration") { form = form.copy(duration = it) }
                Field("Навантаження, кВт", form.load, errors[FormField.LOAD], "field_load") { form = form.copy(load = it) }
                Text("Джерело", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PowerSource.entries.forEach { s -> FilterChip(selected = form.source == s, onClick = { form = form.copy(source = s) }, label = { Text(s.label) }) }
                }
                Text("Причина", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutageCause.entries.forEach { c -> FilterChip(selected = form.cause == c, onClick = { form = form.copy(cause = c) }, label = { Text(c.label) }) }
                }
                Text("Стан", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutageStatus.entries.forEach { s -> FilterChip(selected = form.status == s, onClick = { form = form.copy(status = s) }, label = { Text(s.label) }) }
                }
                Field("Примітка", form.note, errors[FormField.NOTE], "field_note") { form = form.copy(note = it) }
            }
        },
        confirmButton = { Button(onClick = { onSubmit(form) { errors = it } }, modifier = Modifier.testTag("btn_save_record")) { Text("Зберегти") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Скасувати") } },
    )
}

@Composable
private fun Field(label: String, value: String, error: String?, tag: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}
