package com.example.myapplication.pw23.data

import com.example.myapplication.pw23.domain.FileType

/**
 * Визначення типу файлу за сигнатурою («магічними» байтами) з перевіркою відповідності MIME-типу
 * та розширенню. Файл, перейменований з .exe на .pdf, буде відхилено, бо його вміст не починається з %PDF.
 */
object FileTypeDetector {
    const val HEADER_SIZE = 16

    sealed interface Result {
        data class Accepted(val type: FileType, val warning: String? = null) : Result
        data class Rejected(val reason: String) : Result
    }

    fun detect(header: ByteArray, declaredMime: String?, name: String?): Result {
        val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        val bySignature = when {
            header.startsWith(0xFF, 0xD8, 0xFF) -> FileType.JPEG
            header.startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> FileType.PNG
            header.size >= 12 && header.ascii(0, 4) == "RIFF" && header.ascii(8, 4) == "WEBP" -> FileType.WEBP
            header.ascii(0, 5) == "%PDF-" -> FileType.PDF
            // DOCX і XLSX — ZIP-архіви Office Open XML; розрізняємо за MIME або розширенням
            header.startsWith(0x50, 0x4B, 0x03, 0x04) -> when {
                ext == "docx" || declaredMime == FileType.DOCX.mime -> FileType.DOCX
                ext == "xlsx" || declaredMime == FileType.XLSX.mime -> FileType.XLSX
                else -> return Result.Rejected("ZIP-архів без ознак документа Word/Excel")
            }
            header.ascii(0, 4).let { it == "ftyp" } || header.ascii(4, 4) == "ftyp" ->
                return Result.Rejected("HEIC/MP4 не підтримується — збережіть фото у JPEG")
            header.startsWith(0xD0, 0xCF, 0x11, 0xE0) -> return Result.Rejected("старий формат .doc/.xls — збережіть у DOCX/XLSX")
            else -> return Result.Rejected("непідтримуваний тип файлу${if (ext.isNotEmpty()) " .$ext" else ""}")
        }
        val warnings = buildList {
            if (declaredMime != null && declaredMime != "application/octet-stream" && declaredMime != bySignature.mime) {
                add("заявлений тип $declaredMime не збігається з вмістом (${bySignature.label})")
            }
            if (ext.isNotEmpty() && ext != bySignature.extension && !(ext == "jpeg" && bySignature == FileType.JPEG)) {
                add("розширення .$ext не відповідає вмісту")
            }
        }
        return Result.Accepted(bySignature, warnings.joinToString("; ").ifEmpty { null })
    }

    private fun ByteArray.startsWith(vararg bytes: Int): Boolean =
        size >= bytes.size && bytes.indices.all { this[it] == bytes[it].toByte() }

    private fun ByteArray.ascii(offset: Int, length: Int): String =
        if (size < offset + length) "" else String(this, offset, length, Charsets.ISO_8859_1)
}
