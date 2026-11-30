package ua.kpi.tv32.reservecontrol.domain.model

/** Причина відключення основного вводу. */
enum class OutageCause(val label: String) {
    GRID_FAILURE("Аварія в мережі"),
    SCHEDULE("Графік відключень"),
    MAINTENANCE("Планові роботи"),
    TEST("Випробування АВР"),
}

/** Як спрацювала система аварійного живлення. */
enum class OutageStatus(val label: String) {
    OK("Успішно"),
    DELAYED("Затримка пуску"),
    FAILED("Збій АВР"),
}

/** Запис журналу відключень. Енергія від резерву обчислюється з навантаження й тривалості. */
data class OutageEvent(
    val id: Long = 0,
    val facilityId: String,
    val startedAt: Long,
    val durationMin: Int,
    val source: SupplySource,
    val cause: OutageCause,
    val loadKw: Double,
    val fuelL: Double = 0.0,
    val status: OutageStatus = OutageStatus.OK,
    val note: String = "",
    /** Ідентифікатор події у SCADA; null — подію створив застосунок або оператор. */
    val remoteId: String? = null,
) {
    val energyKwh: Double get() = loadKw * durationMin / 60.0
    val endedAt: Long get() = startedAt + durationMin * 60_000L

    /** Перевірка бізнес-правил: порожній список означає коректний запис. */
    fun problems(): List<String> = buildList {
        if (durationMin !in 1..MAX_DURATION_MIN) add("тривалість $durationMin хв поза межами 1…$MAX_DURATION_MIN")
        if (!loadKw.isFinite() || loadKw !in 0.0..MAX_LOAD_KW) add("навантаження поза межами 0…${MAX_LOAD_KW.toInt()} кВт")
        if (!fuelL.isFinite() || fuelL < 0) add("витрата палива не може бути від'ємною")
        if (source != SupplySource.GENSET && fuelL > 0) add("паливо витрачає лише ДГУ")
        if (note.length > MAX_NOTE) add("примітка довша за $MAX_NOTE символів")
    }

    companion object {
        const val MAX_DURATION_MIN = 7 * 24 * 60
        const val MAX_LOAD_KW = 2000.0
        const val MAX_NOTE = 200
    }
}
