package com.example.myapplication.pw22.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.journal.JournalFileInfo
import com.example.myapplication.journal.JournalFormat
import com.example.myapplication.journal.JournalRepository
import com.example.myapplication.journal.OutageCause
import com.example.myapplication.journal.OutageRecord
import com.example.myapplication.journal.PowerSource
import com.example.myapplication.journal.io.ParseIssue
import com.example.myapplication.journal.io.ParseResult
import com.example.myapplication.pw22.domain.FormField
import com.example.myapplication.pw22.domain.JournalAnalytics
import com.example.myapplication.pw22.domain.JournalQuery
import com.example.myapplication.pw22.domain.JournalSort
import com.example.myapplication.pw22.domain.JournalStats
import com.example.myapplication.pw22.domain.PeriodPreset
import com.example.myapplication.pw22.domain.RecordForm
import com.example.myapplication.pw22.domain.TimeBucket
import com.example.myapplication.ui.common.Tone
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Повідомлення про результат файлової операції з переліком відхилених рядків. */
data class JournalMessage(val text: String, val tone: Tone, val issues: List<ParseIssue> = emptyList())

/** Параметри вибірки, які змінює користувач. */
data class JournalFilter(
    val preset: PeriodPreset = PeriodPreset.MONTH,
    val custom: Pair<LocalDate, LocalDate>? = null,
    val sources: Set<PowerSource> = PowerSource.entries.toSet(),
    val causes: Set<OutageCause> = OutageCause.entries.toSet(),
    val sort: JournalSort = JournalSort.DATE,
    val descending: Boolean = true,
)

data class JournalUiState(
    val ready: Boolean = false,
    val filter: JournalFilter = JournalFilter(),
    val from: LocalDate = LocalDate.now(),
    val to: LocalDate = LocalDate.now(),
    val total: Int = 0,
    val records: List<OutageRecord> = emptyList(),
    val stats: JournalStats = JournalAnalytics.stats(emptyList()),
    val buckets: List<TimeBucket> = emptyList(),
    val files: Map<JournalFormat, JournalFileInfo> = emptyMap(),
    val active: JournalFormat = JournalFormat.JSON,
    val message: JournalMessage? = null,
    val preview: Pair<JournalFormat, String>? = null,
    val busy: Boolean = false,
) {
    val weekly: Boolean get() = buckets.firstOrNull()?.let { b -> buckets.size > 1 && buckets[1].start.toEpochDay() - b.start.toEpochDay() == 7L } ?: false
}

/**
 * ViewModel ПЗ 22: журнал із репозиторію (StateFlow) поєднується з фільтром через combine,
 * тому будь-яке завантаження файлу, додавання запису чи зміна періоду автоматично
 * перераховує вибірку, підсумки та дані графіка.
 */
class JournalViewModel(
    private val repository: JournalRepository,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {
    private val filter = MutableStateFlow(JournalFilter())
    private val message = MutableStateFlow<JournalMessage?>(null)
    private val preview = MutableStateFlow<Pair<JournalFormat, String>?>(null)
    private val busy = MutableStateFlow(false)
    private val ready = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            repository.init()
            ready.value = true
        }
    }

    private data class Extras(val message: JournalMessage?, val preview: Pair<JournalFormat, String>?, val busy: Boolean, val ready: Boolean)

    private val extras = combine(message, preview, busy, ready) { m, p, b, r -> Extras(m, p, b, r) }

    val uiState: StateFlow<JournalUiState> = combine(repository.records, filter, repository.files, repository.activeFormat, extras) { all, f, files, active, ex ->
        val (from, to) = JournalAnalytics.range(f.preset, today(), all, f.custom)
        val query = JournalQuery(from, to, f.sources, f.causes, f.sort, f.descending)
        val selected = JournalAnalytics.filter(all, query)
        JournalUiState(
            ready = ex.ready,
            filter = f,
            from = from,
            to = to,
            total = all.size,
            records = selected,
            stats = JournalAnalytics.stats(selected),
            buckets = JournalAnalytics.buckets(selected, from, to),
            files = files,
            active = active,
            message = ex.message,
            preview = ex.preview,
            busy = ex.busy,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JournalUiState())

    fun setPreset(preset: PeriodPreset) = filter.update { it.copy(preset = preset) }

    fun setCustomRange(from: LocalDate, to: LocalDate) =
        filter.update { it.copy(preset = PeriodPreset.CUSTOM, custom = if (from <= to) from to to else to to from) }

    fun toggleSource(source: PowerSource) = filter.update {
        val next = if (source in it.sources) it.sources - source else it.sources + source
        it.copy(sources = next.ifEmpty { PowerSource.entries.toSet() })
    }

    fun toggleCause(cause: OutageCause) = filter.update {
        val next = if (cause in it.causes) it.causes - cause else it.causes + cause
        it.copy(causes = next.ifEmpty { OutageCause.entries.toSet() })
    }

    fun setSort(sort: JournalSort) = filter.update { if (it.sort == sort) it.copy(descending = !it.descending) else it.copy(sort = sort, descending = true) }

    fun load(format: JournalFormat) = run("Завантаження ${format.label}") {
        report("Завантажено з ${format.fileName}", repository.load(format))
        refreshPreview()
    }

    fun save(format: JournalFormat) = run("Збереження ${format.label}") {
        repository.save(format)
        message.value = JournalMessage("Збережено ${repository.records.value.size} записів у ${format.fileName}", Tone.GOOD)
        refreshPreview()
    }

    /** Імпорт файлу, вибраного користувачем (Storage Access Framework); формат визначається автоматично. */
    fun import(name: String?, text: String) = run("Імпорт") {
        val format = JournalRepository.detectFormat(name, text)
        val result = repository.import(text, format)
        val dup = if (result.duplicates > 0) ", дублікатів пропущено ${result.duplicates}" else ""
        report("Імпорт ${name ?: format.label}", result.parsed, "; додано до журналу ${result.added}$dup")
    }

    fun exportText(format: JournalFormat, onlySelection: Boolean): String =
        repository.export(format, if (onlySelection) uiState.value.records.sortedBy { it.startAt } else repository.records.value)

    fun onExported(name: String) {
        message.value = JournalMessage("Файл $name збережено", Tone.GOOD)
    }

    fun onError(text: String) {
        message.value = JournalMessage(text, Tone.BAD)
    }

    /** Перевірка форми; коректний запис зберігається у файл активного формату. */
    fun add(form: RecordForm, onResult: (Map<FormField, String>) -> Unit) {
        val (record, errors) = form.validate(today())
        if (record == null) {
            onResult(errors)
            return
        }
        run("Додавання") {
            val created = repository.add(record)
            message.value = JournalMessage("Додано запис #${created.id} (${created.date} ${created.start}), збережено у ${repository.activeFormat.value.fileName}", Tone.GOOD)
            onResult(emptyMap())
        }
    }

    fun delete(id: Int) = run("Видалення") {
        repository.delete(id)
        message.value = JournalMessage("Запис #$id видалено", Tone.NEUTRAL)
    }

    fun resetSample() = run("Скидання") {
        repository.resetToSample()
        message.value = JournalMessage("Відновлено приклад журналу (${repository.records.value.size} записів)", Tone.NEUTRAL)
    }

    fun deleteFiles() = run("Видалення файлів") {
        repository.deleteFiles()
        preview.value = null
        message.value = JournalMessage("Файли журналу видалено; дані лишились у пам'яті до наступного збереження", Tone.WARN)
    }

    fun showPreview(format: JournalFormat) = viewModelScope.launch {
        preview.value = if (preview.value?.first == format) null else format to repository.preview(format)
    }

    fun dismissMessage() { message.value = null }

    private suspend fun refreshPreview() {
        preview.value?.first?.let { preview.value = it to repository.preview(it) }
    }

    private fun report(title: String, result: ParseResult, extra: String = "") {
        val tone = when {
            result.records.isEmpty() && result.issues.isNotEmpty() -> Tone.BAD
            result.issues.isNotEmpty() -> Tone.WARN
            else -> Tone.GOOD
        }
        val rejected = result.issues.count { it.line > 0 }
        message.value = JournalMessage("$title: коректних записів ${result.records.size}, відхилено $rejected$extra", tone, result.issues)
    }

    private fun run(label: String, block: suspend () -> Unit) = viewModelScope.launch {
        busy.value = true
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message.value = JournalMessage("$label: ${e.message ?: e.javaClass.simpleName}", Tone.BAD)
        } finally {
            busy.value = false
        }
    }
}
