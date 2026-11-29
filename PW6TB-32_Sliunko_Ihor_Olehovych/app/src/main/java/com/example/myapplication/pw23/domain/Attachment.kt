package com.example.myapplication.pw23.domain

import java.text.Collator
import java.util.Locale
import kotlinx.serialization.Serializable

/** Обладнання системи аварійного живлення, до якого прикріплюються фото та документи. */
data class EnergyObject(val id: String, val name: String, val description: String)

val ENERGY_OBJECTS = listOf(
    EnergyObject("genset", "ДГУ-1 250 кВА", "Дизель-генераторна установка, контейнер на подвір'ї"),
    EnergyObject("ats", "Щит АВР", "Вводно-розподільчий щит з автоматичним вводом резерву"),
    EnergyObject("ups", "ДБЖ і АКБ", "Онлайн-ДБЖ 60 кВА, стелаж свинцево-кислотних АКБ"),
    EnergyObject("fuel", "Паливний бак", "Витратний бак 1000 л, датчик рівня"),
)

@Serializable
enum class AttachmentKind(val label: String) { PHOTO("Фото"), DOCUMENT("Документ") }

/** Підтримувані формати: тип визначається за вмістом (сигнатурою), а не лише за розширенням. */
@Serializable
enum class FileType(val label: String, val extension: String, val mime: String, val kind: AttachmentKind) {
    JPEG("JPEG", "jpg", "image/jpeg", AttachmentKind.PHOTO),
    PNG("PNG", "png", "image/png", AttachmentKind.PHOTO),
    WEBP("WebP", "webp", "image/webp", AttachmentKind.PHOTO),
    PDF("PDF", "pdf", "application/pdf", AttachmentKind.DOCUMENT),
    DOCX("DOCX", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", AttachmentKind.DOCUMENT),
    XLSX("XLSX", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", AttachmentKind.DOCUMENT),
}

/** Метадані вкладення в індексі (attachments/index.json); сам файл зберігається окремо. */
@Serializable
data class Attachment(
    val id: String,
    val objectId: String,
    val name: String,
    val originalName: String,
    val fileName: String,
    val type: FileType,
    val sizeBytes: Long,
    val originalBytes: Long,
    val addedAt: Long,
    val width: Int = 0,
    val height: Int = 0,
    val pages: Int = 0,
) {
    val kind: AttachmentKind get() = type.kind
}

enum class KindFilter(val label: String) { ALL("Усі"), PHOTO("Фото"), DOCUMENT("Документи") }

enum class AttachmentSort(val label: String) { DATE("Дата"), TYPE("Тип"), NAME("Назва"), SIZE("Розмір") }

data class AttachmentQuery(
    val objectId: String,
    val kind: KindFilter = KindFilter.ALL,
    val sort: AttachmentSort = AttachmentSort.DATE,
    val descending: Boolean = true,
)

object AttachmentRules {
    const val MAX_NAME = 60
    private val FORBIDDEN = Regex("""[\\/:*?"<>|]""")
    private val collator: Collator = Collator.getInstance(Locale.forLanguageTag("uk-UA"))

    /**
     * Перевірка нової назви: не порожня, без символів, заборонених у файлових системах,
     * не довша за [MAX_NAME] і унікальна в межах об'єкта (без урахування регістру).
     */
    fun validateName(name: String, others: List<String>): String? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() -> "Назва не може бути порожньою"
            trimmed.length > MAX_NAME -> "Не довше $MAX_NAME символів"
            FORBIDDEN.containsMatchIn(trimmed) -> "Недопустимі символи: \\ / : * ? \" < > |"
            others.any { it.equals(trimmed, ignoreCase = true) } -> "Файл з такою назвою вже є"
            else -> null
        }
    }

    /**
     * Назва нового вкладення. Системний Photo Picker з міркувань приватності повертає замість імені файлу
     * лише номер («34.jpg»), тому такі назви замінюються зрозумілими: «Фото 27.11.2026 14:33».
     */
    fun initialName(displayName: String?, kind: AttachmentKind, stamp: String): String {
        val base = displayName?.let(::baseName)
        return when {
            base == null || base.isBlank() || base.all { it.isDigit() } -> "${if (kind == AttachmentKind.PHOTO) "Фото" else "Документ"} $stamp"
            else -> base
        }.take(MAX_NAME)
    }

    /** Назва без розширення: «IMG_2041.jpg» -> «IMG_2041». */
    fun baseName(name: String): String = name.substringBeforeLast('.', name).ifBlank { "Файл" }

    /** Унікальна назва: «Фото», «Фото (2)», «Фото (3)»… */
    fun uniqueName(base: String, others: List<String>): String {
        if (others.none { it.equals(base, ignoreCase = true) }) return base
        var n = 2
        while (others.any { it.equals("$base ($n)", ignoreCase = true) }) n++
        return "$base ($n)"
    }

    fun apply(items: List<Attachment>, q: AttachmentQuery): List<Attachment> {
        val filtered = items.filter { it.objectId == q.objectId }.filter {
            when (q.kind) {
                KindFilter.ALL -> true
                KindFilter.PHOTO -> it.kind == AttachmentKind.PHOTO
                KindFilter.DOCUMENT -> it.kind == AttachmentKind.DOCUMENT
            }
        }
        val comparator: Comparator<Attachment> = when (q.sort) {
            AttachmentSort.DATE -> compareBy { it.addedAt }
            AttachmentSort.TYPE -> compareBy<Attachment> { it.kind.ordinal }.thenBy { it.type.ordinal }.thenByDescending { it.addedAt }
            AttachmentSort.NAME -> Comparator { a, b -> collator.compare(a.name, b.name) }
            AttachmentSort.SIZE -> compareBy { it.sizeBytes }
        }
        // Для типу «за спаданням» не перевертаємо: групи фото/документів лишаються у звичному порядку
        return filtered.sortedWith(if (q.descending && q.sort != AttachmentSort.TYPE) comparator.reversed() else comparator)
    }
}
