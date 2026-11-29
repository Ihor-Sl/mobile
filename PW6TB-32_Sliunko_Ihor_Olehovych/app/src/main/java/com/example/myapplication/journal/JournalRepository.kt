package com.example.myapplication.journal

import com.example.myapplication.journal.io.CsvCodec
import com.example.myapplication.journal.io.JsonCodec
import com.example.myapplication.journal.io.ParseIssue
import com.example.myapplication.journal.io.ParseResult
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Формат файлу журналу у внутрішньому сховищі. */
enum class JournalFormat(val fileName: String, val label: String, val mime: String) {
    CSV("outages.csv", "CSV", "text/csv"),
    JSON("outages.json", "JSON", "application/json"),
}

data class JournalFileInfo(val format: JournalFormat, val exists: Boolean, val sizeBytes: Long, val modifiedMs: Long)

/**
 * Журнал відключень у внутрішньому сховищі застосунку (filesDir/journal): CSV і JSON.
 *
 * Записи публікуються через StateFlow, тож усі екрани (ПЗ 22, 24, 26) оновлюються «реактивно».
 * Уся робота з файлами виконується на [io]-диспетчері, а Mutex не дає двом операціям
 * одночасно писати в один файл. Запис атомарний: спочатку тимчасовий файл, потім заміна.
 */
class JournalRepository(
    private val dir: File,
    val objectName: String = "Міська лікарня",
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val today: () -> LocalDate = { LocalDate.now() },
    private val now: () -> LocalDateTime = { LocalDateTime.now() },
) {
    private val mutex = Mutex()
    private val _records = MutableStateFlow<List<OutageRecord>>(emptyList())
    val records: StateFlow<List<OutageRecord>> = _records.asStateFlow()

    /** Формат, у який автоматично зберігаються зміни (останній завантажений). */
    private val _active = MutableStateFlow(JournalFormat.JSON)
    val activeFormat: StateFlow<JournalFormat> = _active.asStateFlow()

    private val _files = MutableStateFlow(JournalFormat.entries.associateWith { JournalFileInfo(it, false, 0, 0) })
    val files: StateFlow<Map<JournalFormat, JournalFileInfo>> = _files.asStateFlow()

    private var initialized = false

    private fun file(format: JournalFormat) = File(dir, format.fileName)

    /** Перший запуск: читання наявного журналу або створення прикладу за 120 діб в обох форматах. */
    suspend fun init() = mutex.withLock {
        if (initialized) return@withLock
        withContext(io) {
            dir.mkdirs()
            // Читається файл, у який востаннє зберігались зміни (активний формат); за однакового часу — JSON
            val existing = JournalFormat.entries.filter { file(it).exists() }
                .maxWithOrNull(compareBy<JournalFormat> { file(it).lastModified() }.thenBy { it == JournalFormat.JSON })
            if (existing != null) {
                _records.value = decode(existing, file(existing).readText()).records
                _active.value = existing
            } else {
                _records.value = OutageGenerator().generate(today())
                JournalFormat.entries.forEach { write(it, _records.value) }
            }
            refreshInfo()
        }
        initialized = true
    }

    /** Читання файлу із заміною журналу в пам'яті; надалі зміни зберігаються в цей формат. */
    suspend fun load(format: JournalFormat): ParseResult = mutex.withLock {
        withContext(io) {
            val f = file(format)
            if (!f.exists()) return@withContext ParseResult(emptyList(), listOf(ParseIssue(0, "файл ${format.fileName} не знайдено")), 0)
            val result = decode(format, f.readText())
            // Порожній, але коректний файл очищує журнал; зіпсований (синтаксична помилка) — не чіпає дані в пам'яті
            if (result.records.isNotEmpty() || (result.rows == 0 && result.issues.isEmpty())) {
                _records.value = result.records.sortedBy { it.startAt }
                _active.value = format
            }
            result
        }
    }

    suspend fun save(format: JournalFormat) = mutex.withLock {
        withContext(io) {
            write(format, _records.value)
            refreshInfo()
        }
    }

    /** Новий запис отримує наступний ідентифікатор і одразу зберігається в активний файл. */
    suspend fun add(record: OutageRecord): OutageRecord = mutate { list ->
        val created = record.copy(id = (list.maxOfOrNull { it.id } ?: 0) + 1)
        (list + created).sortedBy { it.startAt } to created
    }

    suspend fun delete(id: Int) = mutate { list -> list.filterNot { it.id == id } to Unit }

    /**
     * Імпорт тексту з іншого файлу: коректні записи додаються з новими ідентифікаторами,
     * точні дублікати (та сама дата, час і джерело) пропускаються.
     */
    suspend fun import(text: String, format: JournalFormat): ImportResult {
        val parsed = withContext(io) { decode(format, text) }
        return mutate { list ->
            val known = list.map { Triple(it.date, it.start, it.source) }.toHashSet()
            var nextId = (list.maxOfOrNull { it.id } ?: 0) + 1
            val fresh = parsed.records.filter { known.add(Triple(it.date, it.start, it.source)) }.map { it.copy(id = nextId++) }
            (list + fresh).sortedBy { it.startAt } to ImportResult(parsed, added = fresh.size, duplicates = parsed.records.size - fresh.size)
        }
    }

    fun export(format: JournalFormat, records: List<OutageRecord> = _records.value): String = encode(format, records)

    /** Перші рядки файлу для перегляду «як є». */
    suspend fun preview(format: JournalFormat, maxLines: Int = 12): String = withContext(io) {
        val f = file(format)
        if (!f.exists()) "" else f.useLines { lines -> lines.take(maxLines).joinToString("\n") }.removePrefix("﻿")
    }

    suspend fun resetToSample() = mutate { OutageGenerator().generate(today()) to Unit }

    suspend fun deleteFiles() = mutex.withLock {
        withContext(io) {
            JournalFormat.entries.forEach { file(it).delete() }
            refreshInfo()
        }
    }

    private suspend fun <T> mutate(change: (List<OutageRecord>) -> Pair<List<OutageRecord>, T>): T = mutex.withLock {
        val (updated, result) = change(_records.value)
        _records.value = updated
        withContext(io) {
            write(_active.value, updated)
            refreshInfo()
        }
        result
    }

    private fun encode(format: JournalFormat, records: List<OutageRecord>) = when (format) {
        JournalFormat.CSV -> CsvCodec.encode(records)
        JournalFormat.JSON -> JsonCodec.encode(records, objectName, now().format(STAMP))
    }

    private fun decode(format: JournalFormat, text: String) = when (format) {
        JournalFormat.CSV -> CsvCodec.decode(text)
        JournalFormat.JSON -> JsonCodec.decode(text)
    }

    private fun write(format: JournalFormat, records: List<OutageRecord>) {
        dir.mkdirs()
        val target = file(format)
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeText(encode(format, records))
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun refreshInfo() {
        _files.value = JournalFormat.entries.associateWith { f ->
            val file = file(f)
            JournalFileInfo(f, file.exists(), if (file.exists()) file.length() else 0, if (file.exists()) file.lastModified() else 0)
        }
    }

    /** Розмір файлів журналу на диску (для моніторингу сховища в ПЗ 26). */
    fun storageBytes(): Long = JournalFormat.entries.sumOf { file(it).takeIf(File::exists)?.length() ?: 0L }

    companion object {
        private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

        /** Формат за розширенням файлу або вмістом (JSON починається з «{» чи «[»). */
        fun detectFormat(name: String?, text: String): JournalFormat = when {
            name?.endsWith(".json", ignoreCase = true) == true -> JournalFormat.JSON
            name?.endsWith(".csv", ignoreCase = true) == true -> JournalFormat.CSV
            text.trimStart('﻿', ' ', '\n', '\r', '\t').firstOrNull() in setOf('{', '[') -> JournalFormat.JSON
            else -> JournalFormat.CSV
        }
    }
}

data class ImportResult(val parsed: ParseResult, val added: Int, val duplicates: Int)
