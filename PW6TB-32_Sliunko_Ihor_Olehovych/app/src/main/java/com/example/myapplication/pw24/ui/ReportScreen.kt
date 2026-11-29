package com.example.myapplication.pw24.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.myapplication.BuildConfig
import com.example.myapplication.core.AppServices
import com.example.myapplication.pw22.domain.PeriodPreset
import com.example.myapplication.pw24.report.ReportFile
import com.example.myapplication.pw24.report.ReportSection
import com.example.myapplication.pw24.report.ReportStore
import com.example.myapplication.pw24.viewmodel.ReportUiState
import com.example.myapplication.pw24.viewmodel.ReportViewModel
import com.example.myapplication.ui.common.AdaptivePanels
import com.example.myapplication.ui.common.MessageBanner
import com.example.myapplication.ui.common.ScreenTitle
import com.example.myapplication.ui.common.SectionCard
import com.example.myapplication.ui.common.formatBytes
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy")
private val STAMP = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss")

/** Екран ПЗ 24: параметри звіту, фонова генерація багатосторінкового PDF, перелік і перегляд звітів. */
@Composable
fun ReportScreen() {
    val context = LocalContext.current
    val viewModel: ReportViewModel = viewModel {
        ReportViewModel(
            journal = AppServices.journal(context),
            attachments = AppServices.attachments(context),
            store = AppServices.reports(context),
            watermark = if (BuildConfig.DEMO) "ДЕМО-ВЕРСІЯ" else null,
        )
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var previewFile by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(state.last?.file) { state.last?.file?.let { previewFile = it } }

    AdaptivePanels(
        main = {
            ScreenTitle("PDF-звіт", "Стан системи аварійного електропостачання за період")
            FormCard(state, viewModel)
            GenerateCard(state, viewModel, onOpen = { f -> openPdf(context, f, viewModel::onError) }, onShare = { f -> sharePdf(context, f, viewModel::onError) })
        },
        side = {
            previewFile?.takeIf { it.exists() }?.let { PreviewCard(it) }
            ReportsCard(
                state.reports,
                selected = previewFile,
                onPreview = { previewFile = it.file },
                onOpen = { openPdf(context, it.file, viewModel::onError) },
                onShare = { sharePdf(context, it.file, viewModel::onError) },
                onDelete = { if (previewFile == it.file) previewFile = null; viewModel.delete(it) },
            )
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormCard(state: ReportUiState, viewModel: ReportViewModel) {
    val f = state.form
    SectionCard(title = "Параметри звіту") {
        OutlinedTextField(
            value = f.objectName,
            onValueChange = { viewModel.onFormChange(f.copy(objectName = it)) },
            label = { Text("Об'єкт") },
            isError = f.objectError != null,
            supportingText = f.objectError?.let { { Text(it) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("report_object"),
        )
        OutlinedTextField(
            value = f.responsible,
            onValueChange = { viewModel.onFormChange(f.copy(responsible = it)) },
            label = { Text("Відповідальна особа") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = f.fuelStock,
            onValueChange = { viewModel.onFormChange(f.copy(fuelStock = it)) },
            label = { Text("Запас палива в баку, л") },
            isError = f.fuelStockError != null,
            supportingText = { Text(f.fuelStockError ?: "Для розрахунку автономності в рекомендаціях") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Період", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PeriodPreset.entries.filter { it != PeriodPreset.CUSTOM }.forEach { p ->
                FilterChip(selected = f.preset == p, onClick = { viewModel.onFormChange(f.copy(preset = p)) }, label = { Text(p.label) })
            }
        }
        Text("${state.from.format(DATE)} – ${state.to.format(DATE)}: записів ${state.recordsInPeriod}, фото обладнання ${state.photos}", style = MaterialTheme.typography.bodyMedium)
        Text("Розділи", style = MaterialTheme.typography.labelLarge)
        ReportSection.entries.forEach { s ->
            Row(Modifier.fillMaxWidth().clickable { viewModel.toggleSection(s) }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = s in f.sections, onCheckedChange = { viewModel.toggleSection(s) })
                Text(s.title)
            }
        }
    }
}

@Composable
private fun GenerateCard(state: ReportUiState, viewModel: ReportViewModel, onOpen: (File) -> Unit, onShare: (File) -> Unit) {
    SectionCard(title = "Генерація") {
        if (state.running) {
            Text("Сторінки малюються у фоновому потоці: ${(state.progress * 100).toInt()} %", style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = viewModel::cancel) { Text("Скасувати") }
        } else {
            Button(
                onClick = viewModel::generate,
                enabled = state.form.objectError == null && state.form.fuelStockError == null,
                modifier = Modifier.fillMaxWidth().testTag("btn_generate"),
            ) { Text("Згенерувати PDF") }
        }
        state.message?.let { (text, tone) -> MessageBanner(text, tone, Modifier.testTag("report_message")) }
        state.last?.let { info ->
            Text(
                "${info.file.name}\n${info.pages} сторінок · ${formatBytes(info.bytes)} · ${"%.2f".format(info.millis / 1000.0)} с",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onOpen(info.file) }) { Text("Відкрити в…") }
                OutlinedButton(onClick = { onShare(info.file) }) { Text("Поділитися…") }
            }
        }
    }
}

/** Попередній перегляд сторінок PDF усередині застосунку (PdfRenderer у фоновому потоці). */
@Composable
private fun PreviewCard(file: File) {
    val width = 1080
    var page by remember(file) { mutableIntStateOf(0) }
    var pages by remember(file) { mutableIntStateOf(0) }
    var bitmap by remember(file) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file, page) {
        bitmap = withContext(Dispatchers.IO) {
            pages = runCatching { ReportStore.pageCount(file) }.getOrDefault(0)
            runCatching { ReportStore.render(file, page, width) }.getOrNull()
        }
    }
    SectionCard(title = "Перегляд: ${file.name}") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { page-- }, enabled = page > 0) { Text("◀") }
            Text("Сторінка ${page + 1} з $pages", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            OutlinedButton(onClick = { page++ }, enabled = page < pages - 1, modifier = Modifier.testTag("preview_next")) { Text("▶") }
        }
        val bmp = bitmap
        if (bmp == null) {
            CircularProgressIndicator(Modifier.padding(24.dp))
        } else {
            Image(
                bmp.asImageBitmap(),
                contentDescription = "Сторінка ${page + 1}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().border(1.dp, Color.LightGray),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReportsCard(
    reports: List<ReportFile>,
    selected: File?,
    onPreview: (ReportFile) -> Unit,
    onOpen: (ReportFile) -> Unit,
    onShare: (ReportFile) -> Unit,
    onDelete: (ReportFile) -> Unit,
) {
    SectionCard(title = "Збережені звіти (${reports.size})") {
        if (reports.isEmpty()) Text("Ще немає жодного звіту", color = MaterialTheme.colorScheme.onSurfaceVariant)
        reports.forEach { r ->
            Column(Modifier.fillMaxWidth().clickable { onPreview(r) }.padding(vertical = 4.dp)) {
                Text(
                    r.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (r.file == selected) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${r.pages} стор. · ${formatBytes(r.sizeBytes)} · ${Instant.ofEpochMilli(r.createdMs).atZone(ZoneId.systemDefault()).format(STAMP)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow {
                    TextButton(onClick = { onPreview(r) }) { Text("Переглянути") }
                    TextButton(onClick = { onOpen(r) }) { Text("Відкрити") }
                    TextButton(onClick = { onShare(r) }) { Text("Поділитися") }
                    TextButton(onClick = { onDelete(r) }) { Text("Видалити") }
                }
            }
            HorizontalDivider()
        }
    }
}

private fun uriFor(context: Context, file: File) = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

private fun openPdf(context: Context, file: File, onError: (String) -> Unit) {
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uriFor(context, file), "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(intent, "Відкрити звіт"))
    } catch (e: ActivityNotFoundException) {
        onError("Немає застосунку для перегляду PDF")
    }
}

private fun sharePdf(context: Context, file: File, onError: (String) -> Unit) {
    val uri = uriFor(context, file)
    val intent = Intent(Intent.ACTION_SEND).setType("application/pdf")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    intent.clipData = ClipData.newRawUri(file.name, uri)
    try {
        context.startActivity(Intent.createChooser(intent, "Поділитися звітом"))
    } catch (e: ActivityNotFoundException) {
        onError("Немає застосунку, щоб поділитися файлом")
    }
}
