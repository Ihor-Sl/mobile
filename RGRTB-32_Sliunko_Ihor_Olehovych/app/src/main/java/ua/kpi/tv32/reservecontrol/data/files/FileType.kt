package ua.kpi.tv32.reservecontrol.data.files

import ua.kpi.tv32.reservecontrol.domain.model.AttachmentKind

enum class FileType(val extension: String, val mime: String, val kind: AttachmentKind) {
    JPEG("jpg", "image/jpeg", AttachmentKind.PHOTO),
    PNG("png", "image/png", AttachmentKind.PHOTO),
    WEBP("webp", "image/webp", AttachmentKind.PHOTO),
    PDF("pdf", "application/pdf", AttachmentKind.PDF),
    DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", AttachmentKind.DOCUMENT),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", AttachmentKind.DOCUMENT),
    ;

    companion object {
        const val HEADER_SIZE = 16

        /** Тип визначається за сигнатурою вмісту: файл .exe, перейменований на .pdf, буде відхилено (null). */
        fun detect(header: ByteArray, name: String?, mime: String?): FileType? {
            val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
            return when {
                header.starts(0xFF, 0xD8, 0xFF) -> JPEG
                header.starts(0x89, 0x50, 0x4E, 0x47) -> PNG
                header.ascii(0, 4) == "RIFF" && header.ascii(8, 4) == "WEBP" -> WEBP
                header.ascii(0, 5) == "%PDF-" -> PDF
                header.starts(0x50, 0x4B, 0x03, 0x04) -> when {
                    ext == "docx" || mime == DOCX.mime -> DOCX
                    ext == "xlsx" || mime == XLSX.mime -> XLSX
                    else -> null
                }
                else -> null
            }
        }

        private fun ByteArray.starts(vararg bytes: Int) = size >= bytes.size && bytes.indices.all { this[it] == bytes[it].toByte() }

        private fun ByteArray.ascii(offset: Int, length: Int) =
            if (size < offset + length) "" else String(this, offset, length, Charsets.ISO_8859_1)
    }
}
