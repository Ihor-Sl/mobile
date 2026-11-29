package com.example.myapplication.pw24.report

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class ReportFile(val file: File, val sizeBytes: Long, val createdMs: Long, val pages: Int) {
    val name: String get() = file.name
}

/**
 * Згенеровані звіти у внутрішньому сховищі (filesDir/reports). Перелік оновлюється після
 * кожної генерації чи видалення; кількість сторінок читається штатним PdfRenderer.
 */
class ReportStore(private val dir: File, private val io: CoroutineDispatcher = Dispatchers.IO) {
    private val _reports = MutableStateFlow<List<ReportFile>>(emptyList())
    val reports: StateFlow<List<ReportFile>> = _reports.asStateFlow()

    suspend fun refresh() = withContext(io) {
        dir.mkdirs()
        _reports.value = dir.listFiles { f -> f.extension == "pdf" }.orEmpty()
            .sortedByDescending { it.lastModified() }
            .map { f -> ReportFile(f, f.length(), f.lastModified(), runCatching { pageCount(f) }.getOrDefault(0)) }
    }

    /** Ім'я файлу з назви об'єкта та часу: недопустимі для файлової системи символи замінюються. */
    fun newFile(objectName: String, now: LocalDateTime): File {
        dir.mkdirs()
        val safe = objectName.trim().replace(Regex("""[\\/:*?"<>|\s]+"""), "_").take(40).ifBlank { "Обєкт" }
        return File(dir, "Звіт_${safe}_${now.format(NAME_STAMP)}.pdf")
    }

    suspend fun delete(file: File) = withContext(io) {
        file.delete()
        refresh()
    }

    fun storageBytes(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    companion object {
        private val NAME_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")

        fun pageCount(file: File): Int =
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd -> PdfRenderer(pfd).use { it.pageCount } }

        /** Рендеринг сторінки для попереднього перегляду всередині застосунку. */
        fun render(file: File, page: Int, widthPx: Int): Bitmap =
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    renderer.openPage(page.coerceIn(0, renderer.pageCount - 1)).use { p ->
                        Bitmap.createBitmap(widthPx, (widthPx.toLong() * p.height / p.width).toInt(), Bitmap.Config.ARGB_8888).also {
                            it.eraseColor(Color.WHITE)
                            p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    }
                }
            }
    }
}
