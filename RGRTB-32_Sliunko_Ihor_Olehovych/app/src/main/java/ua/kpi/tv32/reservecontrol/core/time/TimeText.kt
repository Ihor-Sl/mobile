package ua.kpi.tv32.reservecontrol.core.time

import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToLong

const val MINUTE_MS = 60_000L
const val HOUR_MS = 3_600_000L
const val DAY_MS = 86_400_000L

/**
 * Час у застосунку зберігається як мілісекунди Unix (Long), а перетворення на текст і календарна
 * арифметика зосереджені тут. Використано java.util, тому код працює з API 24 без додаткових бібліотек.
 */
object TimeText {
    private const val DATE = "dd.MM.yyyy"
    private const val DATE_TIME = "dd.MM.yyyy HH:mm"
    private const val ISO = "yyyy-MM-dd'T'HH:mm"

    // SimpleDateFormat не є потокобезпечним, тому екземпляр створюється для кожного виклику
    private fun format(pattern: String) = SimpleDateFormat(pattern, Locale.ROOT).apply { isLenient = false }

    fun date(ms: Long): String = format(DATE).format(ms)
    fun dateTime(ms: Long): String = format(DATE_TIME).format(ms)
    fun time(ms: Long): String = format("HH:mm").format(ms)
    fun timeSec(ms: Long): String = format("HH:mm:ss").format(ms)
    fun dayMonth(ms: Long): String = format("dd.MM").format(ms)
    fun iso(ms: Long): String = format(ISO).format(ms)
    fun isoDate(ms: Long): String = format("yyyy-MM-dd").format(ms)
    fun fileStamp(ms: Long): String = format("yyyyMMdd_HHmmss").format(ms)

    fun parseDate(text: String): Long? = parse(DATE, text)
    fun parseDateTime(text: String): Long? = parse(DATE_TIME, text)
    fun parseIso(text: String): Long? = parse(ISO, text)

    private fun parse(pattern: String, text: String): Long? {
        val value = text.trim()
        // SimpleDateFormat приймає «1.2.26», тому довжина перевіряється окремо
        if (value.length != pattern.replace("'", "").length) return null
        return try {
            format(pattern).parse(value)?.time
        } catch (e: ParseException) {
            null
        }
    }

    private fun calendar(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }

    fun startOfDay(ms: Long): Long = calendar(ms).apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun startOfHour(ms: Long): Long = calendar(ms).apply {
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** Перший день тижня (понеділок), у якому міститься [ms]. */
    fun startOfWeek(ms: Long): Long {
        val day = calendar(startOfDay(ms))
        val shift = (day.get(Calendar.DAY_OF_WEEK) + 5) % 7
        day.add(Calendar.DAY_OF_YEAR, -shift)
        return day.timeInMillis
    }

    /** Календарна доба може тривати 23 або 25 годин, тому дні додає Calendar, а не множення на 24 год. */
    fun addDays(ms: Long, days: Int): Long = calendar(ms).apply { add(Calendar.DAY_OF_YEAR, days) }.timeInMillis

    fun hourOfDay(ms: Long): Int = calendar(ms).get(Calendar.HOUR_OF_DAY)
    fun minuteOfDay(ms: Long): Int = calendar(ms).let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
    fun dayOfMonth(ms: Long): Int = calendar(ms).get(Calendar.DAY_OF_MONTH)
    fun isMonday(ms: Long): Boolean = calendar(ms).get(Calendar.DAY_OF_WEEK) == Calendar.MONDAY

    /** Кількість календарних діб між двома моментами (від початку доби до початку доби). */
    fun daysBetween(from: Long, to: Long): Int = ((startOfDay(to) - startOfDay(from)) / DAY_MS.toDouble()).roundToLong().toInt()

    /** Тривалість у годинах: «12 год 05 хв». */
    fun hours(value: Double): String {
        if (!value.isFinite()) return "—"
        val minutes = (value * 60).roundToLong()
        return "${minutes / 60} год ${"%02d".format(minutes % 60)} хв"
    }

    /** Скільки часу минуло: «щойно», «5 хв тому», «3 год тому» або дата. */
    fun ago(ms: Long, now: Long): String {
        val diff = now - ms
        return when {
            diff < MINUTE_MS -> "щойно"
            diff < HOUR_MS -> "${diff / MINUTE_MS} хв тому"
            diff < DAY_MS -> "${diff / HOUR_MS} год тому"
            else -> date(ms)
        }
    }
}
