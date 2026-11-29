package com.example.myapplication.unit

import com.example.myapplication.journal.OutageCause
import com.example.myapplication.journal.OutageStatus
import com.example.myapplication.journal.PowerSource
import com.example.myapplication.pw23.data.DocxReader
import com.example.myapplication.pw23.data.FileTypeDetector
import com.example.myapplication.pw23.data.ImageOptimizer
import com.example.myapplication.pw23.domain.Attachment
import com.example.myapplication.pw23.domain.AttachmentQuery
import com.example.myapplication.pw23.domain.AttachmentRules
import com.example.myapplication.pw23.domain.AttachmentSort
import com.example.myapplication.pw23.domain.FileType
import com.example.myapplication.pw23.domain.KindFilter
import com.example.myapplication.pw24.report.PageBreaker
import com.example.myapplication.pw24.report.ReportData
import com.example.myapplication.pw24.report.ReportRequest
import com.example.myapplication.pw24.report.ReportRules
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** ПЗ 25 · фото й документи обладнання (ПЗ 23): тип за сигнатурою, назви, сортування, DOCX. */
class AttachmentLogicTest {
    private fun bytes(vararg b: Int) = ByteArray(16).also { b.forEachIndexed { i, v -> it[i] = v.toByte() } }
    private fun ascii(s: String) = s.toByteArray(Charsets.ISO_8859_1).copyOf(16)

    @Test
    fun typeIsDetectedBySignatureNotByExtension() {
        val jpeg = FileTypeDetector.detect(bytes(0xFF, 0xD8, 0xFF, 0xE0), "image/jpeg", "photo.jpg")
        assertEquals(FileTypeDetector.Result.Accepted(FileType.JPEG), jpeg)
        val renamed = FileTypeDetector.detect(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A), "image/jpeg", "scan.jpg")
        renamed as FileTypeDetector.Result.Accepted
        assertEquals(FileType.PNG, renamed.type)
        assertTrue(renamed.warning!!.contains("розширення .jpg"))
        assertEquals(FileType.PDF, (FileTypeDetector.detect(ascii("%PDF-1.7"), null, "passport.pdf") as FileTypeDetector.Result.Accepted).type)
        assertEquals(FileType.WEBP, (FileTypeDetector.detect(ascii("RIFF\u0000\u0000\u0000\u0000WEBP"), null, null) as FileTypeDetector.Result.Accepted).type)
    }

    @Test
    fun officeZipNeedsDocxOrXlsxHint() {
        val zip = bytes(0x50, 0x4B, 0x03, 0x04)
        assertEquals(FileType.DOCX, (FileTypeDetector.detect(zip, null, "АВР.docx") as FileTypeDetector.Result.Accepted).type)
        assertEquals(FileType.XLSX, (FileTypeDetector.detect(zip, FileType.XLSX.mime, "data") as FileTypeDetector.Result.Accepted).type)
        assertTrue(FileTypeDetector.detect(zip, "application/zip", "archive.zip") is FileTypeDetector.Result.Rejected)
    }

    @Test
    fun unsupportedFormatsAreRejectedWithReason() {
        val heic = FileTypeDetector.detect(ascii("\u0000\u0000\u0000\u0018ftypheic"), "image/heic", "IMG.heic") as FileTypeDetector.Result.Rejected
        assertTrue(heic.reason.contains("HEIC"))
        val doc = FileTypeDetector.detect(bytes(0xD0, 0xCF, 0x11, 0xE0), null, "old.doc") as FileTypeDetector.Result.Rejected
        assertTrue(doc.reason.contains(".doc"))
        assertTrue(FileTypeDetector.detect(ascii("hello"), "text/plain", "a.txt") is FileTypeDetector.Result.Rejected)
    }

    @Test
    fun nameValidationAndUniqueNames() {
        val others = listOf("Шильдик", "Шильдик (2)")
        assertEquals("Назва не може бути порожньою", AttachmentRules.validateName("  ", others))
        assertTrue(AttachmentRules.validateName("a/b", others)!!.startsWith("Недопустимі"))
        assertTrue(AttachmentRules.validateName("x".repeat(61), others)!!.contains("60"))
        assertEquals("Файл з такою назвою вже є", AttachmentRules.validateName("шильдик", others))
        assertNull(AttachmentRules.validateName("Загальний вигляд", others))
        assertEquals("Шильдик (3)", AttachmentRules.uniqueName("Шильдик", others))
        assertEquals("IMG_2041", AttachmentRules.baseName("IMG_2041.jpg"))
        assertEquals("Файл", AttachmentRules.baseName(".jpg"))
    }

    @Test
    fun anonymizedPickerNamesGetReadableDefaults() {
        assertEquals("Фото 27.11.2026 14.33", AttachmentRules.initialName("34.jpg", com.example.myapplication.pw23.domain.AttachmentKind.PHOTO, "27.11.2026 14.33"))
        assertEquals("Документ 27.11.2026 14.33", AttachmentRules.initialName(null, com.example.myapplication.pw23.domain.AttachmentKind.DOCUMENT, "27.11.2026 14.33"))
        assertEquals("DGU1_passport", AttachmentRules.initialName("DGU1_passport.pdf", com.example.myapplication.pw23.domain.AttachmentKind.DOCUMENT, "x"))
    }

    @Test
    fun filterAndSortUseUkrainianAlphabet() {
        fun a(name: String, type: FileType, size: Long, at: Long, obj: String = "genset") =
            Attachment(name, obj, name, name, "$name.${type.extension}", type, size, size, at)
        val items = listOf(
            a("Ґратка", FileType.JPEG, 300, 1), a("Інструкція", FileType.DOCX, 100, 2),
            a("Єврощит", FileType.PDF, 200, 3), a("Інший", FileType.PNG, 50, 4, "ats"),
        )
        val byName = AttachmentRules.apply(items, AttachmentQuery("genset", sort = AttachmentSort.NAME, descending = false))
        assertEquals(listOf("Ґратка", "Єврощит", "Інструкція"), byName.map { it.name }) // Ґ < Є < І в українській абетці
        val docs = AttachmentRules.apply(items, AttachmentQuery("genset", KindFilter.DOCUMENT, AttachmentSort.SIZE))
        assertEquals(listOf("Єврощит", "Інструкція"), docs.map { it.name })
    }

    @Test
    fun imageScalingKeepsAspectRatio() {
        assertEquals(2048 to 1536, ImageOptimizer.fit(4000, 3000, ImageOptimizer.MAX_SIDE))
        assertEquals(800 to 600, ImageOptimizer.fit(800, 600, ImageOptimizer.MAX_SIDE))
        assertEquals(1, ImageOptimizer.sampleSize(4000, 3000, 2048)) // 4000/2 = 2000 < 2048
        assertEquals(4, ImageOptimizer.sampleSize(4000, 3000, 900))
    }

    @Test
    fun docxReaderExtractsTitleAndParagraphs() {
        val document = """<w:document><w:body>
            <w:p><w:r><w:t>Інструкція з експлуатації АВР</w:t></w:r></w:p>
            <w:p><w:r><w:t xml:space="preserve">Пуск ДГУ через </w:t></w:r><w:r><w:t>2 с &amp; перемикання</w:t></w:r></w:p>
            <w:p/>
        </w:body></w:document>"""
        val core = "<cp:coreProperties><dc:title>Щит АВР</dc:title></cp:coreProperties>"
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml")); zip.write(document.toByteArray())
            zip.putNextEntry(ZipEntry("docProps/core.xml")); zip.write(core.toByteArray())
        }
        val preview = DocxReader.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals("Щит АВР", preview.title)
        assertEquals(listOf("Інструкція з експлуатації АВР", "Пуск ДГУ через 2 с & перемикання"), preview.paragraphs)
        assertEquals(11, preview.words)
    }

    @Test
    fun zipWithoutDocumentIsNotWord() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { it.putNextEntry(ZipEntry("xl/workbook.xml")); it.write("<x/>".toByteArray()) }
        assertThrows(IllegalArgumentException::class.java) { DocxReader.read(ByteArrayInputStream(out.toByteArray())) }
    }
}

/** ПЗ 25 · підготовка даних PDF-звіту (ПЗ 24): розбиття таблиці на сторінки та висновки. */
class ReportLogicTest {

    @Test
    fun rowsAreMovedToNextPageWithRepeatedHeader() {
        // Перша сторінка: 100 пт місця, з них 16 займає заголовок таблиці → вміщується 5 рядків по 16
        val pages = PageBreaker.paginate(List(12) { 16f }, firstAvailable = 100f, pageAvailable = 100f, repeatHeader = 16f)
        assertEquals(listOf(listOf(0, 1, 2, 3, 4), listOf(5, 6, 7, 8, 9), listOf(10, 11)), pages)
    }

    @Test
    fun tableStartsOnNewPageWhenNothingFits() {
        val pages = PageBreaker.paginate(listOf(16f, 16f), firstAvailable = 20f, pageAvailable = 100f, repeatHeader = 16f)
        assertEquals(listOf(emptyList<Int>(), listOf(0, 1)), pages)
    }

    @Test
    fun oversizedRowStillGetsOwnPage() {
        val pages = PageBreaker.paginate(listOf(10f, 500f, 10f), 100f, 100f)
        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), pages)
        assertThrows(IllegalArgumentException::class.java) { PageBreaker.paginate(listOf(1f), 10f, 10f, 10f) }
    }

    private fun data(records: List<com.example.myapplication.journal.OutageRecord>, fuelStock: Double = 1000.0) = ReportData.build(
        ReportRequest("Міська лікарня", "Слюнько І. О.", TODAY.minusDays(6), TODAY, fuelStockL = fuelStock),
        records + record(99, TODAY.minusDays(30)), // поза періодом — не враховується
        emptyList(),
        LocalDateTime.of(2026, 11, 27, 12, 0),
    )

    @Test
    fun reportDataUsesOnlyPeriodAndComputesAvailability() {
        val d = data(listOf(record(1, TODAY, minutes = 168, cause = OutageCause.TEST), record(2, TODAY.minusDays(1), minutes = 840)))
        assertEquals(7L, d.days)
        assertEquals(2, d.records.size)
        assertEquals(TODAY.minusDays(1), d.records.first().date) // відсортовано за часом
        // 1008 хв = 16,8 год без мережі з 168 год → доступність 90 %
        assertEquals(90.0, d.gridAvailability, 1e-9)
        assertEquals(1, d.testRuns)
        assertEquals(1, d.weeks)
        assertEquals(7, d.buckets.size)
    }

    @Test
    fun conclusionsWarnAboutFuelStockAndFailures() {
        val records = listOf(
            record(1, TODAY, minutes = 600, cause = OutageCause.TEST, status = OutageStatus.FAILED),
            record(2, TODAY.minusDays(2), minutes = 300, status = OutageStatus.DELAYED),
        )
        val text = ReportRules.conclusions(data(records, fuelStock = 100.0)).joinToString("\n")
        // Паливо: (492 + 246) л / 7 діб = 105,4 л/добу → 100 л вистачить на 0,9 доби
        assertTrue(text, text.contains("вистачить на 0,9 доби"))
        assertTrue(text.contains("щонайменше до 316 л"))
        assertTrue(text.contains("1 збій(ів) АВР"))
        assertTrue(text.contains("1 пуск(ів) ДГУ із затримкою"))
        assertTrue(text.contains("Щотижневі тестові пуски ДГУ виконано"))
    }

    @Test
    fun conclusionsForQuietPeriod() {
        val lines = ReportRules.conclusions(data(emptyList()))
        assertEquals(1, lines.size)
        assertTrue(lines.single().contains("відключень мережі не зафіксовано"))
        assertEquals("3,14", ReportRules.fmt(3.14159, 2))
    }

    @Test
    fun upsOnlyLongestOutageIsMentioned() {
        val lines = ReportRules.conclusions(data(listOf(record(1, TODAY, minutes = 25, source = PowerSource.UPS, load = 45.0))))
        assertTrue(lines.any { it.contains("покрито ДБЖ без пуску ДГУ") })
        assertTrue(lines.any { it.contains("Тестових пусків ДГУ 0 з 1") })
    }
}
