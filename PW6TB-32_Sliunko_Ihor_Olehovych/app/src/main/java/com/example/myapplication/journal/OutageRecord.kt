package com.example.myapplication.journal

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Джерело, від якого живилось навантаження під час відключення мережі. */
@Serializable
enum class PowerSource(val label: String) {
    @SerialName("GENSET") GENSET("ДГУ"),
    @SerialName("UPS") UPS("ДБЖ / АКБ"),
    @SerialName("RESERVE") RESERVE("Резервний ввід"),
}

/** Причина відключення основного вводу. */
@Serializable
enum class OutageCause(val label: String) {
    @SerialName("GRID_FAILURE") GRID_FAILURE("Аварія в мережі"),
    @SerialName("SCHEDULE") SCHEDULE("Графік відключень"),
    @SerialName("MAINTENANCE") MAINTENANCE("Планові роботи"),
    @SerialName("TEST") TEST("Тестовий пуск ДГУ"),
}

/** Як спрацювала система аварійного живлення. */
@Serializable
enum class OutageStatus(val label: String) {
    @SerialName("OK") OK("Успішно"),
    @SerialName("DELAYED") DELAYED("Затримка пуску"),
    @SerialName("FAILED") FAILED("Збій АВР"),
}

/**
 * Запис журналу відключень об'єкта аварійного електропостачання (варіант 18).
 * Енергія від резервного джерела обчислюється з навантаження й тривалості.
 */
@Serializable
data class OutageRecord(
    val id: Int,
    @Serializable(with = LocalDateIso::class) val date: LocalDate,
    @Serializable(with = LocalTimeIso::class) val start: LocalTime,
    @SerialName("duration_min") val durationMin: Int,
    val source: PowerSource,
    val cause: OutageCause,
    @SerialName("load_kw") val loadKw: Double,
    @SerialName("fuel_l") val fuelL: Double = 0.0,
    val status: OutageStatus = OutageStatus.OK,
    val note: String = "",
) {
    val energyKwh: Double get() = loadKw * durationMin / 60.0
    val startAt: LocalDateTime get() = date.atTime(start)
    val endAt: LocalDateTime get() = startAt.plusMinutes(durationMin.toLong())

    /** Перевірка бізнес-правил: повертає список помилок (порожній — запис коректний). */
    fun problems(): List<String> = buildList {
        if (id <= 0) add("ідентифікатор має бути додатним")
        if (durationMin !in 1..MAX_DURATION_MIN) add("тривалість $durationMin хв поза межами 1…$MAX_DURATION_MIN")
        if (!loadKw.isFinite() || loadKw !in 0.0..MAX_LOAD_KW) add("навантаження $loadKw кВт поза межами 0…$MAX_LOAD_KW")
        if (!fuelL.isFinite() || fuelL < 0) add("витрата палива не може бути від'ємною")
        if (source != PowerSource.GENSET && fuelL > 0) add("паливо витрачає лише ДГУ")
        if (note.length > MAX_NOTE) add("примітка довша за $MAX_NOTE символів")
    }

    companion object {
        const val MAX_DURATION_MIN = 7 * 24 * 60
        const val MAX_LOAD_KW = 1000.0
        const val MAX_NOTE = 200
    }
}

/** Дата у форматі ISO-8601 (2026-11-27) — однаково читається в JSON і CSV. */
object LocalDateIso : KSerializer<LocalDate> {
    override val descriptor = PrimitiveSerialDescriptor("LocalDate", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): LocalDate = LocalDate.parse(decoder.decodeString())
}

/** Час у форматі HH:mm. */
object LocalTimeIso : KSerializer<LocalTime> {
    override val descriptor = PrimitiveSerialDescriptor("LocalTime", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalTime) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): LocalTime = LocalTime.parse(decoder.decodeString())
}
