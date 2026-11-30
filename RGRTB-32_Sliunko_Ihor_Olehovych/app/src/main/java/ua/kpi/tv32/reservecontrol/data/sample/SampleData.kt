package ua.kpi.tv32.reservecontrol.data.sample

import ua.kpi.tv32.reservecontrol.core.time.DAY_MS
import ua.kpi.tv32.reservecontrol.core.time.HOUR_MS
import ua.kpi.tv32.reservecontrol.core.time.MINUTE_MS
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.calc.FuelModel
import ua.kpi.tv32.reservecontrol.domain.model.Facility
import ua.kpi.tv32.reservecontrol.domain.model.FacilityType
import ua.kpi.tv32.reservecontrol.domain.model.GeoPoint
import ua.kpi.tv32.reservecontrol.domain.model.OutageCause
import ua.kpi.tv32.reservecontrol.domain.model.OutageEvent
import ua.kpi.tv32.reservecontrol.domain.model.OutageStatus
import ua.kpi.tv32.reservecontrol.domain.model.OutageWindow
import ua.kpi.tv32.reservecontrol.domain.model.PowerStatus
import ua.kpi.tv32.reservecontrol.domain.model.QueueSchedule
import ua.kpi.tv32.reservecontrol.domain.model.ReliabilityCategory
import ua.kpi.tv32.reservecontrol.domain.model.ReserveUnit
import ua.kpi.tv32.reservecontrol.domain.model.Site
import ua.kpi.tv32.reservecontrol.domain.model.SupplySource
import ua.kpi.tv32.reservecontrol.domain.model.TelemetryReading
import ua.kpi.tv32.reservecontrol.domain.model.UnitKind
import kotlin.math.roundToInt
import kotlin.random.Random

/** Початкові дані: вигадані об'єкти, що не відповідають жодним реальним. */
object SampleData {
    /** 02.11.2026 08:00 (Київ): незмінний час початкових записів, щоб правки користувача завжди були новішими. */
    private const val BASE = 1_793_599_200_000L

    fun sites(now: Long): List<Site> {
        fun site(
            n: Int, name: String, type: FacilityType, category: ReliabilityCategory, status: PowerStatus,
            lat: Double, lon: Double, address: String, description: String, total: Double, critical: Double, queue: String,
            genset: List<Double>, ups: List<Double>,
        ): Site {
            val id = "F-%02d".format(n)
            val facility = Facility(
                id,
                name,
                type,
                category,
                status,
                GeoPoint(lat, lon),
                address,
                description,
                total,
                critical,
                queue,
                BASE - n * 7 * MINUTE_MS,
            )
            val units = buildList {
                if (genset.isNotEmpty()) {
                    add(ReserveUnit(0, id, UnitKind.GENSET, "DGU-%04d".format(n), genset[0], genset[1], genset[2], genset[3], engineerEmail = "dgu$n@reserve.example", servicedAt = now - (20 + n * 13) * DAY_MS))
                }
                if (ups.isNotEmpty()) {
                    add(ReserveUnit(0, id, UnitKind.UPS, "UPS-%04d".format(n), ups[0], batteryKwh = ups[1], socPercent = ups[2], efficiencyPercent = 94.0, engineerEmail = "ups$n@reserve.example", servicedAt = now - (10 + n * 11) * DAY_MS))
                }
            }
            return Site(facility, units)
        }
        // genset: потужність, бак, паливо, витрата; ups: потужність, ємність, заряд
        return listOf(
            site(
                1,
                "Міська лікарня № 1",
                FacilityType.HOSPITAL,
                ReliabilityCategory.SPECIAL,
                PowerStatus.GRID,
                50.4395,
                30.5120,
                "Печерський р-н",
                "Операційні та реанімація",
                120.0,
                60.0,
                "1.1",
                listOf(200.0, 1200.0, 1000.0, 48.0),
                listOf(80.0, 160.0, 100.0),
            ),
            site(
                2,
                "Насосна станція",
                FacilityType.WATER,
                ReliabilityCategory.FIRST,
                PowerStatus.GRID,
                50.4640,
                30.4310,
                "Шевченківський р-н",
                "Подача води на правий берег",
                55.0,
                30.0,
                "1.2",
                listOf(80.0, 500.0, 180.0, 22.0),
                listOf(35.0, 40.0, 92.0),
            ),
            site(
                3,
                "ЦОД «Енергохаб»",
                FacilityType.DATA_CENTER,
                ReliabilityCategory.SPECIAL,
                PowerStatus.GRID,
                50.4489,
                30.4600,
                "Солом'янський р-н",
                "Сервери диспетчерської служби",
                180.0,
                150.0,
                "2.1",
                listOf(250.0, 1500.0, 800.0, 60.0),
                listOf(200.0, 400.0, 100.0),
            ),
            site(
                4,
                "Котельня № 7",
                FacilityType.HEATING,
                ReliabilityCategory.SECOND,
                PowerStatus.FAULT,
                50.4030,
                30.6160,
                "Дарницький р-н",
                "Несправність блока АВР, потрібен виїзд бригади",
                70.0,
                35.0,
                "2.2",
                listOf(100.0, 600.0, 120.0, 27.0),
                listOf(40.0, 30.0, 88.0),
            ),
            site(
                5,
                "Укриття «Поділ»",
                FacilityType.SHELTER,
                ReliabilityCategory.FIRST,
                PowerStatus.GRID,
                50.4660,
                30.5150,
                "Подільський р-н",
                "Освітлення, вентиляція та зв'язок укриття",
                12.0,
                8.0,
                "3.1",
                listOf(30.0, 200.0, 150.0, 9.0),
                listOf(10.0, 12.0, 97.0),
            ),
            site(
                6,
                "Пологовий будинок",
                FacilityType.HOSPITAL,
                ReliabilityCategory.SPECIAL,
                PowerStatus.GRID,
                50.4260,
                30.5400,
                "Голосіївський р-н",
                "Відділення інтенсивної терапії новонароджених",
                90.0,
                50.0,
                "3.2",
                listOf(70.0, 600.0, 360.0, 20.0),
                listOf(60.0, 100.0, 95.0),
            ),
            site(
                7,
                "Станція водопідготовки",
                FacilityType.WATER,
                ReliabilityCategory.FIRST,
                PowerStatus.GRID,
                50.5000,
                30.4950,
                "Оболонський р-н",
                "Очищення питної води, резерв на дві лінії",
                100.0,
                60.0,
                "1.1",
                listOf(160.0, 1000.0, 900.0, 40.0),
                listOf(70.0, 60.0, 100.0),
            ),
            site(
                8,
                "Котельня «Дарниця»",
                FacilityType.HEATING,
                ReliabilityCategory.SECOND,
                PowerStatus.SERVICE,
                50.4280,
                30.6450,
                "Дарницький р-н",
                "Планове ТО генератора до кінця зміни",
                45.0,
                25.0,
                "1.2",
                listOf(90.0, 400.0, 200.0, 24.0),
                listOf(30.0, 60.0, 90.0),
            ),
            site(
                9,
                "Резервний ЦОД «Оболонь»",
                FacilityType.DATA_CENTER,
                ReliabilityCategory.SPECIAL,
                PowerStatus.GRID,
                50.5120,
                30.4980,
                "Оболонський р-н",
                "Копія систем диспетчеризації",
                110.0,
                90.0,
                "2.1",
                listOf(180.0, 1500.0, 1100.0, 46.0),
                listOf(120.0, 250.0, 100.0),
            ),
            site(
                10,
                "Укриття «Виноградар»",
                FacilityType.SHELTER,
                ReliabilityCategory.FIRST,
                PowerStatus.GRID,
                50.5070,
                30.3970,
                "Подільський р-н",
                "Пункт незламності",
                15.0,
                9.0,
                "2.2",
                listOf(25.0, 120.0, 30.0, 8.0),
                listOf(10.0, 10.0, 60.0),
            ),
            site(
                11,
                "Дитяча лікарня",
                FacilityType.HOSPITAL,
                ReliabilityCategory.SPECIAL,
                PowerStatus.FAULT,
                50.4520,
                30.3800,
                "Святошинський р-н",
                "Збій запуску ДГУ, резерв лише від АКБ",
                95.0,
                55.0,
                "3.1",
                listOf(150.0, 800.0, 240.0, 38.0),
                listOf(60.0, 120.0, 84.0),
            ),
            site(
                12,
                "Насосна «Теремки»",
                FacilityType.WATER,
                ReliabilityCategory.SECOND,
                PowerStatus.GRID,
                50.3620,
                30.4560,
                "Голосіївський р-н",
                "Підкачка води, ДГУ не встановлено",
                40.0,
                22.0,
                "3.2",
                emptyList(),
                listOf(45.0, 90.0, 100.0),
            ),
        )
    }

    /** Дані сервера відрізняються від локальних: новий об'єкт і свіжіші показники двох наявних. */
    fun serverSites(now: Long): List<Site> {
        val base = sites(now)
        val extra = Site(
            Facility(
                "F-13",
                "Пункт зв'язку «Центр»",
                FacilityType.DATA_CENTER,
                ReliabilityCategory.FIRST,
                PowerStatus.GRID,
                GeoPoint(50.4540, 30.5060),
                "Шевченківський р-н",
                "Вузол диспетчерського зв'язку",
                18.0,
                14.0,
                "1.2",
                BASE,
            ),
            listOf(
                ReserveUnit(
                    0,
                    "F-13",
                    UnitKind.GENSET,
                    "DGU-0013",
                    40.0,
                    250.0,
                    210.0,
                    11.0,
                    engineerEmail = "dgu13@reserve.example",
                    servicedAt = now - 25 * DAY_MS,
                ),
                ReserveUnit(
                    0,
                    "F-13",
                    UnitKind.UPS,
                    "UPS-0013",
                    20.0,
                    batteryKwh = 24.0,
                    socPercent = 100.0,
                    engineerEmail = "ups13@reserve.example",
                    servicedAt = now - 25 * DAY_MS,
                ),
            ),
        )
        return base.map { s ->
            when (s.id) {
                // Паливо привезли: сервер знає новіший рівень
                "F-02" -> s.copy(
                    facility = s.facility.copy(updatedAt = BASE + HOUR_MS),
                    units = s.units.map { if (it.kind == UnitKind.GENSET) it.copy(fuelL = 420.0) else it },
                )
                "F-10" -> s.copy(
                    facility = s.facility.copy(updatedAt = BASE + HOUR_MS),
                    units = s.units.map { if (it.kind == UnitKind.GENSET) it.copy(fuelL = 70.0) else it.copy(socPercent = 85.0) },
                )
                else -> s
            }
        } + extra
    }

    /** Графік відключень на добу: для кожної черги детермінований набір вікон. */
    fun schedule(date: String): List<QueueSchedule> {
        val seed = date.hashCode()
        return (1..6).flatMap { a -> (1..2).map { b -> "$a.$b" to (a * 2 + b) } }.map { (queue, index) ->
            val random = Random(seed * 31 + index)
            val first = (index * 3 + (seed and 7)) % 8
            val windows = buildList {
                add(OutageWindow(first, first + 3 + random.nextInt(0, 2)))
                val second = first + 10 + random.nextInt(0, 3)
                if (random.nextDouble() < 0.8) add(OutageWindow(second, (second + 2 + random.nextInt(0, 3)).coerceAtMost(24)))
            }
            QueueSchedule(queue, windows)
        }
    }

    /** Журнал за [days] діб: відключення за графіком, аварії, планові роботи та щотижневі випробування. */
    fun journal(sites: List<Site>, now: Long, days: Int = 90, seed: Int = 18): List<OutageEvent> = sites.flatMap { site ->
        val random = Random(seed * 1000 + site.id.hashCode())
        (days downTo 1).flatMap { back ->
            val day = TimeText.startOfDay(TimeText.addDays(now, -back))
            val planned = buildList {
                if (TimeText.isMonday(day) && site.genset != null) add(Triple(10 * 60, 20, OutageCause.TEST))
                if (TimeText.dayOfMonth(day) == 15) add(Triple(9 * 60, 150, OutageCause.MAINTENANCE))
                if (random.nextDouble() < 0.28) add(
                    Triple(
                        listOf(6, 12, 16, 20).random(random) * 60 + random.nextInt(0, 4) * 5,
                        listOf(90, 120, 180, 240).random(random) + random.nextInt(0, 10),
                        OutageCause.SCHEDULE,
                    )
                )
                if (random.nextDouble() < 0.07) add(Triple(random.nextInt(0, 23) * 60, 4 + random.nextInt(0, 90), OutageCause.GRID_FAILURE))
            }
            // Перекриття в межах доби відкидаються: лишається подія, що почалась раніше
            val accepted = mutableListOf<Triple<Int, Int, OutageCause>>()
            planned.sortedBy { it.first }.forEach { p ->
                if (accepted.none { it.first + it.second > p.first }) accepted += p
            }
            accepted.map { (start, duration, cause) -> event(site, day + start * MINUTE_MS, duration, cause, random) }
        }
    }.sortedBy { it.startedAt }

    private fun event(site: Site, startedAt: Long, duration: Int, cause: OutageCause, random: Random): OutageEvent {
        val genset = site.genset
        val source = if (genset == null || (cause == OutageCause.GRID_FAILURE && duration <= 8)) SupplySource.UPS else SupplySource.GENSET
        val f = site.facility
        val load = if (source == SupplySource.UPS || (genset != null && genset.ratedKw < f.totalLoadKw)) f.criticalLoadKw else f.totalLoadKw
        val actual = (load * (0.8 + random.nextDouble() * 0.2) * 10).roundToInt() / 10.0
        val roll = random.nextDouble()
        val status = when {
            source != SupplySource.GENSET || cause == OutageCause.TEST && roll > 0.05 -> OutageStatus.OK
            roll < 0.02 -> OutageStatus.FAILED
            roll < 0.09 -> OutageStatus.DELAYED
            else -> OutageStatus.OK
        }
        val note = when {
            status == OutageStatus.FAILED -> "АВР не перемкнув, ручне перемикання"
            status == OutageStatus.DELAYED -> "Пуск ДГУ з другої спроби"
            cause == OutageCause.SCHEDULE -> "Черга ${f.queue}"
            cause == OutageCause.TEST -> "Щотижневе випробування"
            else -> ""
        }
        val fuel = if (source == SupplySource.GENSET && genset != null) {
            (FuelModel.consumptionLph(genset.fullLoadLph, actual, genset.ratedKw) * duration / 60 * 10).roundToInt() / 10.0
        } else 0.0
        return OutageEvent(0, f.id, startedAt, duration, source, cause, actual, fuel, status, note)
    }

    /** Погодинна телеметрія за [days] діб, узгоджена з журналом: під час відключення працює джерело події. */
    fun telemetry(sites: List<Site>, events: List<OutageEvent>, now: Long, days: Int = 30): List<TelemetryReading> {
        val end = TimeText.startOfHour(now)
        val byFacility = events.groupBy { it.facilityId }
        return sites.flatMap { site ->
            val random = Random(site.id.hashCode() + 7)
            val own = byFacility[site.id].orEmpty().filter { it.endedAt >= end - days * DAY_MS }
            (days * 24 downTo 1).map { back ->
                val time = end - back * HOUR_MS
                val outage = own.firstOrNull { it.startedAt < time + HOUR_MS * 2 / 3 && it.endedAt > time + HOUR_MS / 3 }
                val hour = TimeText.hourOfDay(time)
                val shape = if (hour in 8..20) 0.92 else 0.68
                val power = (outage?.loadKw ?: site.facility.totalLoadKw) * (if (outage == null) shape else 1.0) * (0.96 + random.nextDouble() * 0.08)
                val voltage = 226 + random.nextDouble() * 8
                val pf = if (outage?.source == SupplySource.UPS) 0.98 else 0.92
                TelemetryReading(
                    facilityId = site.id,
                    timestamp = time + HOUR_MS / 2,
                    power = power,
                    voltage = voltage,
                    current = power * 1000 / (3 * voltage * pf),
                    frequency = 49.95 + random.nextDouble() * 0.1,
                    powerFactor = pf,
                    source = outage?.source ?: SupplySource.GRID,
                    socPercent = site.ups?.socPercent ?: 0.0,
                    fuelL = site.genset?.fuelL ?: 0.0,
                )
            }
        }
    }
}
