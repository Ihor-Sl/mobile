package com.example.myapplication.pw23.data

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.example.myapplication.pw23.domain.Attachment
import com.example.myapplication.pw23.domain.AttachmentKind
import com.example.myapplication.pw23.domain.AttachmentRules
import com.example.myapplication.pw23.domain.FileType
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Результат додавання файлу. */
sealed interface AddResult {
    data class Added(val attachment: Attachment, val warning: String?) : AddResult
    data class Rejected(val name: String, val reason: String) : AddResult
}

/**
 * Фото та документи обладнання у внутрішньому сховищі (filesDir/attachments/<об'єкт>/<uuid>.<розширення>).
 * Внутрішнє сховище недоступне іншим застосункам і не потребує дозволів; назви, тип, розміри та
 * кількість сторінок зберігаються в індексі JSON, тож перейменування не змінює файл на диску.
 * Видалений файл переноситься в .trash і може бути відновлений до наступного запуску.
 */
class AttachmentStore(
    private val root: File,
    cacheDir: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val index = File(root, "index.json")
    private val trash = File(root, ".trash")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val serializer = ListSerializer(Attachment.serializer())
    private val _items = MutableStateFlow<List<Attachment>>(emptyList())
    val items: StateFlow<List<Attachment>> = _items.asStateFlow()
    val thumbnails = ThumbnailCache(File(cacheDir, "thumbs"))
    private var initialized = false

    suspend fun init() = mutex.withLock {
        if (initialized) return@withLock
        withContext(io) {
            root.mkdirs()
            trash.deleteRecursively() // відновлення можливе лише в межах сеансу
            _items.value = if (index.exists()) {
                runCatching { json.decodeFromString(serializer, index.readText()) }.getOrDefault(emptyList())
                    .filter { file(it).exists() } // запис без файлу (видалений вручну) пропускається
            } else {
                emptyList()
            }
        }
        initialized = true
    }

    fun file(a: Attachment) = File(File(root, a.objectId), a.fileName)

    /**
     * Додавання файлу з будь-якого джерела (галерея, камера, менеджер файлів):
     * обмеження розміру, перевірка типу за сигнатурою, оптимізація фото, перевірка PDF/DOCX.
     */
    suspend fun add(objectId: String, displayName: String?, declaredMime: String?, open: () -> InputStream): AddResult = withContext(io) {
        val label = displayName ?: "файл"
        val bytes = open().use { it.readLimited(MAX_BYTES) } ?: return@withContext AddResult.Rejected(label, "файл більший за ${MAX_BYTES / 1024 / 1024} МБ")
        if (bytes.isEmpty()) return@withContext AddResult.Rejected(label, "порожній файл")
        val detection = FileTypeDetector.detect(bytes.copyOf(minOf(bytes.size, FileTypeDetector.HEADER_SIZE)), declaredMime, displayName)
        if (detection is FileTypeDetector.Result.Rejected) return@withContext AddResult.Rejected(label, detection.reason)
        val accepted = detection as FileTypeDetector.Result.Accepted
        var type = accepted.type
        var data = bytes
        var width = 0
        var height = 0
        var pages = 0
        try {
            when (type.kind) {
                AttachmentKind.PHOTO -> {
                    val optimized = ImageOptimizer.optimize(bytes, keepPng = type == FileType.PNG)
                    width = optimized.width
                    height = optimized.height
                    // Якщо оптимізація не зменшила файл (малий знімок), зберігається оригінал
                    if (optimized.bytes.size < bytes.size) {
                        data = optimized.bytes
                        if (type == FileType.WEBP) type = FileType.JPEG
                    }
                }
                AttachmentKind.DOCUMENT -> when (type) {
                    FileType.PDF -> pages = pdfPages(bytes)
                    FileType.DOCX -> DocxReader.read(bytes.inputStream(), maxParagraphs = 1)
                    else -> Unit
                }
            }
        } catch (e: Exception) {
            return@withContext AddResult.Rejected(label, when (type) {
                FileType.PDF -> "PDF пошкоджений або захищений паролем"
                FileType.DOCX -> "документ Word пошкоджений"
                else -> e.message ?: "не вдалося обробити файл"
            })
        }
        mutex.withLock {
            val dir = File(root, objectId).apply { mkdirs() }
            val id = UUID.randomUUID().toString()
            val stored = File(dir, "$id.${type.extension}")
            stored.writeBytes(data)
            val others = _items.value.filter { it.objectId == objectId }.map { it.name }
            val attachment = Attachment(
                id = id,
                objectId = objectId,
                name = AttachmentRules.uniqueName(AttachmentRules.initialName(displayName, type.kind, LocalDateTime.now().format(NAME_STAMP)), others),
                originalName = label,
                fileName = stored.name,
                type = type,
                sizeBytes = data.size.toLong(),
                originalBytes = bytes.size.toLong(),
                addedAt = clock(),
                width = width,
                height = height,
                pages = pages,
            )
            _items.value = _items.value + attachment
            saveIndex()
            AddResult.Added(attachment, accepted.warning)
        }
    }

    /** Перейменування змінює лише відображувану назву в індексі; повертає текст помилки або null. */
    suspend fun rename(id: String, newName: String): String? = mutex.withLock {
        val target = _items.value.firstOrNull { it.id == id } ?: return@withLock "файл не знайдено"
        val others = _items.value.filter { it.objectId == target.objectId && it.id != id }.map { it.name }
        AttachmentRules.validateName(newName, others)?.let { return@withLock it }
        _items.value = _items.value.map { if (it.id == id) it.copy(name = newName.trim()) else it }
        withContext(io) { saveIndex() }
        null
    }

    suspend fun delete(id: String): Attachment? = mutex.withLock {
        val target = _items.value.firstOrNull { it.id == id } ?: return@withLock null
        withContext(io) {
            trash.mkdirs()
            file(target).takeIf { it.exists() }?.let { Files.move(it.toPath(), File(trash, target.fileName).toPath(), StandardCopyOption.REPLACE_EXISTING) }
            _items.value = _items.value.filterNot { it.id == id }
            saveIndex()
        }
        thumbnails.evict(id)
        target
    }

    suspend fun restore(a: Attachment) = mutex.withLock {
        withContext(io) {
            val from = File(trash, a.fileName)
            if (from.exists()) {
                File(root, a.objectId).mkdirs()
                Files.move(from.toPath(), file(a).toPath(), StandardCopyOption.REPLACE_EXISTING)
                _items.value = _items.value + a
                saveIndex()
            }
        }
    }

    /** Мініатюра для сітки: фото — зменшене декодування, PDF — перша сторінка, Office — без мініатюри. */
    suspend fun thumbnail(a: Attachment, sizePx: Int): Bitmap? = thumbnails.get("${a.id}_$sizePx") {
        when (a.type) {
            FileType.PDF -> renderPdf(a, 0, sizePx)
            FileType.DOCX, FileType.XLSX -> null
            else -> ImageOptimizer.thumbnail(file(a), sizePx)
        }
    }

    suspend fun image(a: Attachment, sizePx: Int): Bitmap? = withContext(io) { ImageOptimizer.thumbnail(file(a), sizePx) }

    suspend fun docx(a: Attachment) = withContext(io) { file(a).inputStream().use { DocxReader.read(it) } }

    /** Рендеринг сторінки PDF штатним PdfRenderer (білий фон, ширина [widthPx]). */
    suspend fun renderPdf(a: Attachment, page: Int, widthPx: Int): Bitmap = withContext(io) {
        ParcelFileDescriptor.open(file(a), ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                renderer.openPage(page.coerceIn(0, renderer.pageCount - 1)).use { p ->
                    val height = (widthPx.toLong() * p.height / p.width).toInt().coerceAtLeast(1)
                    Bitmap.createBitmap(widthPx, height, Bitmap.Config.ARGB_8888).also { bmp ->
                        bmp.eraseColor(Color.WHITE)
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }
    }

    fun storageBytes(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun pdfPages(bytes: ByteArray): Int {
        val tmp = File.createTempFile("check", ".pdf", root)
        try {
            tmp.writeBytes(bytes)
            ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd -> PdfRenderer(pfd).use { return it.pageCount } }
        } finally {
            tmp.delete()
        }
    }

    private fun saveIndex() {
        val tmp = File(root, "index.json.tmp")
        tmp.writeText(json.encodeToString(serializer, _items.value))
        Files.move(tmp.toPath(), index.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** Читання з обмеженням: null, якщо потік довший за [limit] байтів. */
    private fun InputStream.readLimited(limit: Long): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            total += n
            if (total > limit) return null
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    companion object {
        const val MAX_BYTES = 25L * 1024 * 1024
        private val NAME_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH.mm")
    }
}
