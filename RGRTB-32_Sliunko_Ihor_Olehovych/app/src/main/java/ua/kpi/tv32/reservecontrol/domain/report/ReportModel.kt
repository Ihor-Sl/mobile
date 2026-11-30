package ua.kpi.tv32.reservecontrol.domain.report

import ua.kpi.tv32.reservecontrol.core.text.fixed
import ua.kpi.tv32.reservecontrol.core.text.fmt
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.calc.JournalAnalytics
import ua.kpi.tv32.reservecontrol.domain.calc.JournalStats
import ua.kpi.tv32.reservecontrol.domain.calc.ReserveAssessor
import ua.kpi.tv32.reservecontrol.domain.calc.TimeBucket
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.Readiness
import ua.kpi.tv32.reservecontrol.domain.model.Site
import java.io.File
import kotlin.math.ceil

enum class ReportSection(val title: String) {
    SUMMARY("Зведені показники"),
    READINESS("Готовність резерву"),
    CHARTS("Графіки та діаграми"),
    TABLE("Журнал відключень"),
    PHOTOS("Фото обладнання"),
    CONCLUSIONS("Висновки й рекомендації"),
}

/** Параметри звіту, які задає користувач. */
data class ReportRequest(
    val title: String,
    val responsible: String,
    val period: LongRange,
    val sections: Set<ReportSection> = ReportSection.entries.toSet(),
)

data class ReportPhoto(val caption: String, val file: File)

/** Підготовлені дані звіту. */
data class ReportData(
    val request: ReportRequest,
    val sites: List<Site>,
    val events: List<OutageEvent>,
    val stats: JournalStats,
    val buckets: List<TimeBucket>,
    val photos: List<ReportPhoto>,
    val generatedAt: Long,
) {
    val days: Int get() = TimeText.daysBetween(request.period.first, request.period.last + 1)
    val availability: Double get() = JournalAnalytics.availability(events, request.period, sites.size)
    val testRuns: Int get() = events.count { it.cause == OutageCause.TEST }
    fun siteName(id: String): String = sites.firstOrNull { it.id == id }?.facility?.name ?: id

    companion object {
        fun build(request: ReportRequest, sites: List<Site>, all: List<OutageEvent>, photos: List<ReportPhoto>, now: Long): ReportData {
            val ids = sites.map { it.id }.toSet()
            val events = all.filter { it.facilityId in ids && it.startedAt in request.period }.sortedBy { it.startedAt }
            return ReportData(
                request,
                sites,
                events,
                JournalAnalytics.stats(events),
                JournalAnalytics.buckets(events, request.period),
                photos,
                now,
            )
        }
    }
}

/** Автоматичні висновки за даними періоду. */
object ReportRules {
    fun conclusions(d: ReportData): List<String> = buildList {
        val s = d.stats
        if (s.count == 0) {
            add("За період ${d.days} діб відключень не зафіксовано.")
        } else {
            add("Мережа була доступна ${d.availability.fixed(1)} % часу; від резерву об'єкти працювали ${s.hours.fixed(1)} год (${s.count} подій).")
            val failed = d.events.count { it.status == OutageStatus.FAILED }
            val delayed = d.events.count { it.status == OutageStatus.DELAYED }
            if (failed > 0) add("Зафіксовано збоїв АВР: $failed. Перевірте контролер АВР і приводи вимикачів.")
            if (delayed > 0) add("Пусків ДГУ із затримкою: $delayed. Перевірте стартерні батареї та підігрів двигуна.")
            if (failed == 0 && delayed == 0) add("Усі пуски ДГУ та перемикання АВР виконано без збоїв.")
            s.longest?.let { add("Найдовше відключення: ${TimeText.dateTime(it.startedAt)}, ${d.siteName(it.facilityId)}, ${TimeText.hours(it.durationMin / 60.0)}.") }
            if (s.fuelL > 0) add("Витрата палива ${s.fuelL.fmt(0)} л, у середньому ${(s.fuelL / d.days).fmt()} л на добу.")
        }
        val assessed = d.sites.map { it to ReserveAssessor.assess(it) }
        val critical = assessed.filter { it.second.readiness == Readiness.CRITICAL }
        if (critical.isEmpty()) add("Критичних об'єктів немає.")
        else add("Критична готовність резерву: ${critical.joinToString { it.first.facility.name }}.")
        val fuel = assessed.sumOf { it.second.fuelToAddL }
        if (fuel > 0) add("Для виконання нормативу автономності потрібно долити ${ceil(fuel).fmt(0)} л палива.")
        val expected = ceil(d.days / 7.0).toInt() * d.sites.count { it.genset != null }
        if (d.testRuns < expected) add("Випробувань АВР ${d.testRuns} із $expected запланованих (щотижня для кожного об'єкта з ДГУ).")
    }
}

/** Розбиття рядків на сторінки; порожня перша сторінка означає, що таблицю слід почати з нової. */
object PageBreaker {
    fun paginate(heights: List<Float>, firstAvailable: Float, pageAvailable: Float, repeatHeader: Float = 0f): List<List<Int>> {
        require(pageAvailable > repeatHeader) { "сторінка менша за заголовок таблиці" }
        val pages = mutableListOf(mutableListOf<Int>())
        var free = firstAvailable - repeatHeader
        heights.forEachIndexed { i, h ->
            val fresh = pages.size > 1 && pages.last().isEmpty()
            if (h > free && !fresh) {
                pages += mutableListOf<Int>()
                free = pageAvailable - repeatHeader
            }
            pages.last() += i
            free -= h
        }
        return pages
    }
}
