package ua.kpi.tv32.reservecontrol.data.files

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ua.kpi.tv32.reservecontrol.core.error.AppError
import ua.kpi.tv32.reservecontrol.core.error.AppException
import ua.kpi.tv32.reservecontrol.domain.model.Attachment
import ua.kpi.tv32.reservecontrol.domain.model.AttachmentKind
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.UUID

/**
 * Файли вкладень у внутрішньому сховищі (files/attachments/<об'єкт>/<uuid>.<розширення>).
 * Метадані зберігає Room, тому перейменування не змінює файл на диску.
 */
class AttachmentFiles(
    private val root: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun file(a: Attachment) = File(File(root, a.facilityId), a.fileName)

    /** Перевіряє й зберігає файл; повертає запис для бази даних або кидає AppException із поясненням. */
    suspend fun import(facilityId: String, displayName: String?, mime: String?, open: () -> InputStream): Attachment = withContext(io) {
        val bytes = open().use { readLimited(it) } ?: fail("Файл більший за ${MAX_BYTES / 1024 / 1024} МБ")
        val type = FileType.detect(bytes.copyOf(minOf(bytes.size, FileType.HEADER_SIZE)), displayName, mime)
            ?: fail("Непідтримуваний тип файлу. Дозволено фото, PDF, DOCX, XLSX")
        val optimized = if (type.kind == AttachmentKind.PHOTO) ImageOptimizer.optimize(bytes) ?: fail("Зображення пошкоджене") else null
        // Якщо стиснення не зменшило файл, зберігається оригінал
        val useOptimized = optimized != null && optimized.size < bytes.size
        val data = if (useOptimized) optimized!! else bytes
        val finalType = if (useOptimized) FileType.JPEG else type
        if (type == FileType.PDF && pdfPages(bytes) == null) fail("PDF пошкоджений або захищений паролем")
        val dir = File(root, facilityId).apply { mkdirs() }
        val name = "${UUID.randomUUID()}.${finalType.extension}"
        File(dir, name).writeBytes(data)
        val title = displayName?.substringBeforeLast('.')?.trim()?.take(60).orEmpty().ifEmpty { type.kind.label }
        Attachment(0, facilityId, type.kind, title, name, finalType.mime, data.size.toLong(), now())
    }

    suspend fun delete(a: Attachment) = withContext(io) { file(a).delete() }

    /** Зменшене зображення: фото — з файлу, PDF — сторінка [page], офісні документи — null. */
    suspend fun preview(a: Attachment, side: Int, page: Int = 0): Bitmap? = withContext(io) {
        val f = file(a)
        when {
            !f.exists() -> null
            a.kind == AttachmentKind.PHOTO -> ImageOptimizer.thumbnail(f, side)
            a.kind == AttachmentKind.PDF -> PdfPages.render(f, page, side)
            else -> null
        }
    }

    suspend fun pageCount(a: Attachment): Int = withContext(io) { if (a.kind == AttachmentKind.PDF) PdfPages.count(file(a)) else 1 }

    fun storageBytes(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun pdfPages(bytes: ByteArray): Int? {
        root.mkdirs()
        val tmp = File.createTempFile("check", ".pdf", root)
        return try {
            tmp.writeBytes(bytes)
            PdfPages.count(tmp).takeIf { it > 0 }
        } finally {
            tmp.delete()
        }
    }

    private fun fail(message: String): Nothing = throw AppException(AppError.Storage(message))

    /** Читання з обмеженням розміру: null, якщо потік довший за [MAX_BYTES]. */
    private fun readLimited(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > MAX_BYTES) return null
            out.write(buffer, 0, n)
        }
    }

    private companion object {
        const val MAX_BYTES = 20 * 1024 * 1024
    }
}

/** Перегляд PDF штатним PdfRenderer. */
object PdfPages {
    private const val TAIL = 2048
    private val lock = Any()

    /** Кількість сторінок; 0 — файл пошкоджений або захищений. */
    fun count(file: File): Int = try {
        if (isComplete(file)) open(file) { it.pageCount } else 0
    } catch (e: java.io.IOException) {
        0
    } catch (e: SecurityException) {
        0
    }

    fun render(file: File, page: Int, width: Int): Bitmap = open(file) { renderer ->
        val p = renderer.openPage(page.coerceIn(0, renderer.pageCount - 1))
        try {
            val height = (width.toLong() * p.height / p.width).toInt().coerceAtLeast(1)
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                it.eraseColor(Color.WHITE)
                p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        } finally {
            p.close()
        }
    }

    /**
     * Наявність кінцевих маркерів PDF перевіряється до PdfRenderer: на Android 7.0 спроба відкрити
     * пошкоджений файл виводить з ладу бібліотеку pdfium, і наступне відкриття завершує процес (SIGSEGV).
     */
    fun isComplete(file: File): Boolean = RandomAccessFile(file, "r").use { f ->
        val size = minOf(TAIL.toLong(), f.length()).toInt()
        val bytes = ByteArray(size)
        f.seek(f.length() - size)
        f.readFully(bytes)
        val tail = String(bytes, Charsets.ISO_8859_1)
        "startxref" in tail && "%%EOF" in tail
    }

    // PdfRenderer не є потокобезпечним, тому документи відкриваються по черзі
    private fun <T> open(file: File, block: (PdfRenderer) -> T): T = synchronized(lock) {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            val renderer = PdfRenderer(pfd)
            try {
                block(renderer)
            } finally {
                renderer.close()
            }
        }
    }
}
