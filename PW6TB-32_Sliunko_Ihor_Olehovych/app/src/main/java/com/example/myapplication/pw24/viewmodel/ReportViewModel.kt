package com.example.myapplication.pw24.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.journal.JournalRepository
import com.example.myapplication.pw22.domain.JournalAnalytics
import com.example.myapplication.pw22.domain.PeriodPreset
import com.example.myapplication.pw23.data.AttachmentStore
import com.example.myapplication.pw23.domain.AttachmentKind
import com.example.myapplication.pw23.domain.ENERGY_OBJECTS
import com.example.myapplication.pw24.report.PdfReportWriter
import com.example.myapplication.pw24.report.ReportData
import com.example.myapplication.pw24.report.ReportFile
import com.example.myapplication.pw24.report.ReportPhoto
import com.example.myapplication.pw24.report.ReportRequest
import com.example.myapplication.pw24.report.ReportSection
import com.example.myapplication.pw24.report.ReportStore
import com.example.myapplication.ui.common.Tone
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Дані форми звіту, які вводить користувач. */
data class ReportForm(
    val objectName: String = "Міська лікарня",
    val responsible: String = "Слюнько І. О.",
    val preset: PeriodPreset = PeriodPreset.MONTH,
    val sections: Set<ReportSection> = ReportSection.entries.toSet(),
    val fuelStock: String = "1000",
) {
    val fuelStockError: String? get() = fuelStock.replace(',', '.').toDoubleOrNull().let { if (it == null || it < 0) "Невід'ємне число" else null }
    val objectError: String? get() = if (objectName.isBlank()) "Вкажіть назву об'єкта" else null
}

data class GeneratedInfo(val file: File, val pages: Int, val bytes: Long, val millis: Long)

data class ReportUiState(
    val form: ReportForm = ReportForm(),
    val from: LocalDate = LocalDate.now(),
    val to: LocalDate = LocalDate.now(),
    val recordsInPeriod: Int = 0,
    val photos: Int = 0,
    val running: Boolean = false,
    val progress: Float = 0f,
    val last: GeneratedInfo? = null,
    val reports: List<ReportFile> = emptyList(),
    val message: Pair<String, Tone>? = null,
)

/**
 * ViewModel ПЗ 24: збирає дані з журналу (ПЗ 22) і фото обладнання (ПЗ 23) та запускає генерацію PDF
 * у фоновому потоці [worker]; прогрес передається в UI через StateFlow, а скасування перериває
 * малювання між сторінками й рядками таблиці та видаляє незавершений файл.
 */
class ReportViewModel(
    private val journal: JournalRepository,
    private val attachments: AttachmentStore,
    private val store: ReportStore,
    private val watermark: String?,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    private val now: () -> LocalDateTime = { LocalDateTime.now() },
) : ViewModel() {
    private val form = MutableStateFlow(ReportForm())
    private val running = MutableStateFlow(false)
    private val progress = MutableStateFlow(0f)
    private val last = MutableStateFlow<GeneratedInfo?>(null)
    private val message = MutableStateFlow<Pair<String, Tone>?>(null)
    private var job: Job? = null

    init {
        viewModelScope.launch {
            journal.init()
            attachments.init()
            store.refresh()
        }
    }

    private data class Progress(val running: Boolean, val progress: Float, val last: GeneratedInfo?, val message: Pair<String, Tone>?)

    private val generation = combine(running, progress, last, message) { r, p, l, m -> Progress(r, p, l, m) }

    val uiState: StateFlow<ReportUiState> = combine(form, journal.records, attachments.items, store.reports, generation) { f, records, files, reports, g ->
        val (from, to) = JournalAnalytics.range(f.preset, now().toLocalDate(), records)
        ReportUiState(
            form = f,
            from = from,
            to = to,
            recordsInPeriod = records.count { !it.date.isBefore(from) && !it.date.isAfter(to) },
            photos = files.count { it.kind == AttachmentKind.PHOTO },
            running = g.running,
            progress = g.progress,
            last = g.last,
            reports = reports,
            message = g.message,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReportUiState())

    fun onFormChange(value: ReportForm) { form.value = value }

    fun toggleSection(section: ReportSection) = form.update {
        val next = if (section in it.sections) it.sections - section else it.sections + section
        it.copy(sections = next.ifEmpty { setOf(ReportSection.SUMMARY) })
    }

    fun generate() {
        val f = form.value
        if (f.objectError != null || f.fuelStockError != null || running.value) return
        job = viewModelScope.launch {
            running.value = true
            progress.value = 0f
            message.value = null
            val state = uiState.value
            val request = ReportRequest(
                objectName = f.objectName.trim(),
                responsible = f.responsible.trim(),
                from = state.from,
                to = state.to,
                sections = f.sections,
                fuelStockL = f.fuelStock.replace(',', '.').toDouble(),
                watermark = watermark,
            )
            val photos = attachments.items.value.filter { it.kind == AttachmentKind.PHOTO }
                .sortedBy { it.objectId }
                .map { a -> ReportPhoto("${ENERGY_OBJECTS.firstOrNull { it.id == a.objectId }?.name ?: a.objectId}: ${a.name}", attachments.file(a)) }
            val data = ReportData.build(request, journal.records.value, photos, now())
            val file = store.newFile(request.objectName, data.generatedAt)
            val started = System.nanoTime()
            try {
                val result = withContext(worker) {
                    val scope = this
                    file.outputStream().buffered().use { out ->
                        PdfReportWriter().write(data, out, onProgress = { progress.value = it }, checkCancelled = { scope.ensureActive() })
                    }
                }
                val millis = (System.nanoTime() - started) / 1_000_000
                last.value = GeneratedInfo(file, result.pages, file.length(), millis)
                message.value = "Звіт згенеровано: ${result.pages} стор., ${data.records.size} записів" to Tone.GOOD
            } catch (e: CancellationException) {
                file.delete()
                message.value = "Генерацію скасовано, незавершений файл видалено" to Tone.WARN
                throw e
            } catch (e: Exception) {
                file.delete()
                message.value = "Помилка генерації: ${e.message}" to Tone.BAD
            } finally {
                running.value = false
                withContext(NonCancellable) { store.refresh() }
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    fun delete(report: ReportFile) = viewModelScope.launch {
        store.delete(report.file)
        if (last.value?.file == report.file) last.value = null
    }

    fun onError(text: String) { message.value = text to Tone.BAD }
}
