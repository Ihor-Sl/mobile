package com.example.myapplication.pw23.data

import java.io.InputStream
import java.util.zip.ZipInputStream

/** Текстовий вміст документа Word для попереднього перегляду всередині застосунку. */
data class DocxPreview(val title: String?, val paragraphs: List<String>) {
    val words: Int get() = paragraphs.sumOf { p -> p.split(Regex("\\s+")).count { it.isNotBlank() } }
}

/**
 * DOCX — ZIP-архів з XML-файлами (Office Open XML). Для перегляду достатньо прочитати
 * word/document.xml (абзаци <w:p> з текстовими фрагментами <w:t>) і назву з docProps/core.xml,
 * тому окрема бібліотека не потрібна. Розмір XML обмежено, щоб великий файл не вичерпав пам'ять.
 */
object DocxReader {
    private const val MAX_XML = 4 * 1024 * 1024
    private val PARAGRAPH = Regex("<w:p[ >].*?</w:p>|<w:p/>", RegexOption.DOT_MATCHES_ALL)
    private val TEXT = Regex("<w:t(?: [^>]*)?>(.*?)</w:t>|<w:tab/>|<w:br/>", RegexOption.DOT_MATCHES_ALL)
    private val TITLE = Regex("<dc:title>(.*?)</dc:title>", RegexOption.DOT_MATCHES_ALL)

    fun read(input: InputStream, maxParagraphs: Int = 300): DocxPreview {
        var document: String? = null
        var core: String? = null
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                when (entry.name) {
                    "word/document.xml" -> document = zip.readLimited()
                    "docProps/core.xml" -> core = zip.readLimited()
                }
                entry = zip.nextEntry
            }
        }
        val xml = requireNotNull(document) { "у файлі немає word/document.xml — це не документ Word" }
        val paragraphs = PARAGRAPH.findAll(xml).map { p ->
            TEXT.findAll(p.value).joinToString("") { m ->
                when {
                    m.value == "<w:tab/>" -> "\t"
                    m.value == "<w:br/>" -> "\n"
                    else -> unescape(m.groupValues[1])
                }
            }
        }.filter { it.isNotBlank() }.take(maxParagraphs).toList()
        val title = core?.let { TITLE.find(it)?.groupValues?.get(1)?.let(::unescape) }?.takeIf { it.isNotBlank() }
        return DocxPreview(title, paragraphs)
    }

    private fun ZipInputStream.readLimited(): String {
        val bytes = readNBytesCompat(MAX_XML)
        return String(bytes, Charsets.UTF_8)
    }

    private fun InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (out.size() < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    fun unescape(s: String): String = s
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}
