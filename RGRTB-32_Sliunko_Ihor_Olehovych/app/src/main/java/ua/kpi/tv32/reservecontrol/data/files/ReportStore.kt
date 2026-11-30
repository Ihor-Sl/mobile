package ua.kpi.tv32.reservecontrol.data.files

import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.report.ReportData
import java.io.File

data class ReportFile(val file: File, val sizeBytes: Long, val createdAt: Long, val pages: Int)

/** Генерація звітів: інтерфейс дозволяє перевірити ViewModel без PdfDocument. */
interface ReportGenerator {
    val reports: StateFlow<List<ReportFile>>
    suspend fun refresh()
    suspend fun generate(data: ReportData, onProgress: (Float) -> Unit): ReportFile
    suspend fun delete(report: ReportFile)
    suspend fun page(report: ReportFile, index: Int, width: Int): Bitmap
}

class ReportStore(private val dir: File, private val io: CoroutineDispatcher = Dispatchers.IO) : ReportGenerator {
    private val state = MutableStateFlow<List<ReportFile>>(emptyList())
    override val reports: StateFlow<List<ReportFile>> = state.asStateFlow()

    override suspend fun refresh() = withContext(io) {
        state.value = dir.listFiles { f -> f.extension == "pdf" }.orEmpty()
            .sortedByDescending { it.lastModified() }
            .map { ReportFile(it, it.length(), it.lastModified(), PdfPages.count(it)) }
    }

    override suspend fun generate(data: ReportData, onProgress: (Float) -> Unit): ReportFile = withContext(io) {
        dir.mkdirs()
        val file = File(dir, "${safeName(data.request.title)}_${TimeText.fileStamp(data.generatedAt)}.pdf")
        // Запис у тимчасовий файл: перервана генерація не лишає пошкодженого звіту
        val tmp = File(dir, file.name + ".tmp")
        try {
            tmp.outputStream().use { PdfReportWriter().write(data, it, onProgress) }
            check(tmp.renameTo(file)) { "Не вдалося зберегти звіт" }
        } finally {
            tmp.delete()
        }
        refresh()
        state.value.first { it.file == file }
    }

    override suspend fun delete(report: ReportFile) {
        withContext(io) { report.file.delete() }
        refresh()
    }

    override suspend fun page(
        report: ReportFile,
        index: Int,
        width: Int,
    ): Bitmap = withContext(io) { PdfPages.render(report.file, index, width) }

    fun storageBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    companion object {
        /** Недопустимі для файлової системи символи замінюються підкресленням. */
        fun safeName(title: String): String =
            title.trim().replace(Regex("""[\\/:*?"<>|\s]+"""), "_").take(40).trim('_').ifBlank { "Звіт" }
    }
}
