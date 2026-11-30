package ua.kpi.tv32.reservecontrol.domain.model

/** Категорія вкладення об'єкта. */
enum class AttachmentKind(val label: String) {
    PHOTO("Фото"),
    PDF("PDF"),
    DOCUMENT("Документ"),
    OTHER("Інше"),
}

/** Фото або документ, прикріплений до об'єкта. */
data class Attachment(
    val id: Long = 0,
    val facilityId: String,
    val kind: AttachmentKind,
    val title: String,
    val fileName: String,
    val mime: String,
    val sizeBytes: Long,
    val createdAt: Long,
    val note: String = "",
)
