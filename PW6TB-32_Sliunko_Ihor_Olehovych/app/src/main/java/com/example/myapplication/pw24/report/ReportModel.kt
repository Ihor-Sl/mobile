package com.example.myapplication.pw24.report

import com.example.myapplication.journal.OutageCause
import com.example.myapplication.journal.OutageRecord
import com.example.myapplication.journal.OutageStatus
import com.example.myapplication.journal.PowerSource
import com.example.myapplication.pw22.domain.JournalAnalytics
import com.example.myapplication.pw22.domain.JournalStats
import com.example.myapplication.pw22.domain.TimeBucket
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.ceil

/** Розділи звіту, які користувач вмикає перед генерацією. */
enum class ReportSection(val title: String) {
    SUMMARY("Зведені показники"),
    TABLE("Журнал відключень"),
    CHARTS("Графіки та діаграми"),
    PHOTOS("Фото обладнання"),
    CONCLUSIONS("Висновки й рекомендації"),
}

/** Параметри, які вводить користувач. */
data class ReportRequest(
    val objectName: String,
    val responsible: String,
    val from: LocalDate,
    val to: LocalDate,
    val sections: Set<ReportSection> = ReportSection.entries.toSet(),
    val fuelStockL: Double = 1000.0,
    val watermark: String? = null,
)

data class ReportPhoto(val caption: String, val file: File)

/** Дані звіту, підготовлені з журналу (ПЗ 22) та вкладень (ПЗ 23). */
data class ReportData(
    val request: ReportRequest,
    val records: List<OutageRecord>,
    val stats: JournalStats,
    val buckets: List<TimeBucket>,
    val photos: List<ReportPhoto>,
    val generatedAt: LocalDateTime,
) {
    val days: Long get() = ChronoUnit.DAYS.between(request.from, request.to) + 1

    /** Частка часу, коли мережа була під напругою, %. */
    val gridAvailability: Double get() = (1 - stats.hours / (days * 24.0)).coerceIn(0.0, 1.0) * 100

    val testRuns: Int get() = records.count { it.cause == OutageCause.TEST }
    val weeks: Int get() = ceil(days / 7.0).toInt()

    companion object {
        fun build(request: ReportRequest, all: List<OutageRecord>, photos: List<ReportPhoto>, now: LocalDateTime): ReportData {
            val records = all.filter { !it.date.isBefore(request.from) && !it.date.isAfter(request.to) }.sortedBy { it.startAt }
            return ReportData(
                request = request,
                records = records,
                stats = JournalAnalytics.stats(records),
                buckets = JournalAnalytics.buckets(records, request.from, request.to),
                photos = photos,
                generatedAt = now,
            )
        }
    }
}

/**
 * Автоматичні висновки за даними періоду: доступність мережі, запас палива,
 * надійність пуску ДГУ та регулярність тестових пусків.
 */
object ReportRules {
    /** Запас автономності, який має забезпечувати паливо в баку, діб (для лікарні — не менше 3). */
    const val REQUIRED_FUEL_DAYS = 3.0

    fun conclusions(data: ReportData): List<String> = buildList {
        val s = data.stats
        if (s.count == 0) {
            add("За період ${data.days} діб відключень мережі не зафіксовано.")
            return@buildList
        }
        add("Мережа була доступна ${fmt(data.gridAvailability, 1)} % часу; без мережі об'єкт працював ${fmt(s.hours, 1)} год (${s.count} відключень).")
        val dailyFuel = s.fuelL / data.days
        if (dailyFuel > 0) {
            val autonomy = data.request.fuelStockL / dailyFuel
            if (autonomy < REQUIRED_FUEL_DAYS) {
                val need = dailyFuel * REQUIRED_FUEL_DAYS
                add("Середня витрата ${fmt(dailyFuel, 0)} л/добу: запасу ${fmt(data.request.fuelStockL, 0)} л вистачить на ${fmt(autonomy, 1)} доби — збільшіть запас щонайменше до ${fmt(need, 0)} л (${REQUIRED_FUEL_DAYS.toInt()} доби).")
            } else {
                add("Запасу палива ${fmt(data.request.fuelStockL, 0)} л вистачить на ${fmt(autonomy, 1)} доби при середній витраті ${fmt(dailyFuel, 0)} л/добу — норма ${REQUIRED_FUEL_DAYS.toInt()} доби виконується.")
            }
        }
        val failed = data.records.count { it.status == OutageStatus.FAILED }
        val delayed = data.records.count { it.status == OutageStatus.DELAYED }
        if (failed > 0) add("Зафіксовано $failed збій(ів) АВР з ручним перемиканням — перевірте контролер АВР і привод QF2.")
        if (delayed > 0) add("$delayed пуск(ів) ДГУ із затримкою — перевірте стартерні АКБ і підігрів охолоджувальної рідини.")
        if (failed == 0 && delayed == 0) add("Усі пуски ДГУ та перемикання АВР виконано без збоїв.")
        val longest = s.longest
        if (longest != null && longest.source == PowerSource.UPS) {
            add("Найдовше відключення (${longest.durationMin} хв) покрито ДБЖ без пуску ДГУ.")
        } else if (longest != null) {
            add("Найдовше відключення: ${longest.date.format(DATE)} о ${longest.start}, ${fmt(longest.durationMin / 60.0, 1)} год від джерела «${longest.source.label}».")
        }
        val expectedTests = data.weeks
        if (data.testRuns < expectedTests) {
            add("Тестових пусків ДГУ ${data.testRuns} з $expectedTests потрібних (щотижня) — дотримуйтесь графіка випробувань.")
        } else {
            add("Щотижневі тестові пуски ДГУ виконано: ${data.testRuns} за $expectedTests тиж.")
        }
    }

    fun fmt(v: Double, decimals: Int): String = "%.${decimals}f".format(java.util.Locale.ROOT, v).replace('.', ',')

    private val DATE: java.time.format.DateTimeFormatter = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy")
}

/**
 * Розбиття вмісту на сторінки: блоки фіксованої висоти розміщуються послідовно,
 * блок, що не вміщується в залишок сторінки, переноситься на наступну.
 * Використовується для таблиці (заголовок повторюється на кожній сторінці) і перевіряється модульними тестами.
 */
object PageBreaker {
    /**
     * @param heights висоти рядків
     * @param firstAvailable вільне місце на поточній сторінці (після заголовка розділу)
     * @param pageAvailable місце на кожній наступній сторінці
     * @param repeatHeader висота заголовка таблиці, що повторюється на кожній сторінці
     * @return індекси рядків за сторінками; порожня перша сторінка означає, що таблицю
     *   слід почати з нової сторінки (на поточній не вміщується навіть заголовок із першим рядком)
     */
    fun paginate(heights: List<Float>, firstAvailable: Float, pageAvailable: Float, repeatHeader: Float = 0f): List<List<Int>> {
        require(pageAvailable > repeatHeader) { "сторінка менша за заголовок таблиці" }
        val pages = mutableListOf(mutableListOf<Int>())
        var free = firstAvailable - repeatHeader
        heights.forEachIndexed { i, h ->
            val onFreshPage = pages.size > 1 && pages.last().isEmpty()
            if (h > free && !onFreshPage) {
                pages += mutableListOf<Int>()
                free = pageAvailable - repeatHeader
            }
            pages.last() += i
            free -= h
        }
        return pages
    }
}
