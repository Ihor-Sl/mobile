package ua.kpi.tv32.reservecontrol.data.sample

import androidx.room.withTransaction
import ua.kpi.tv32.reservecontrol.core.time.DAY_MS
import ua.kpi.tv32.reservecontrol.core.time.HOUR_MS
import ua.kpi.tv32.reservecontrol.data.local.ReserveDatabase
import ua.kpi.tv32.reservecontrol.data.local.toDomain
import ua.kpi.tv32.reservecontrol.data.local.toEntity

/** Наповнення бази під час першого запуску, щоб графіки й журнал одразу мали дані. */
class DatabaseSeeder(private val db: ReserveDatabase, private val now: () -> Long = System::currentTimeMillis) {

    suspend fun seedIfEmpty() {
        val time = now()
        if (db.siteDao().count() == 0) {
            val sites = SampleData.sites(time)
            val events = SampleData.journal(sites, time)
            db.withTransaction {
                sites.forEach { s -> db.siteDao().replaceSite(s.facility.toEntity(), s.units.map { it.toEntity() }) }
                db.journalDao().insertAll(events.map { it.toEntity() })
                SampleData.telemetry(
                    sites,
                    events,
                    time,
                ).chunked(500).forEach { part -> db.telemetryDao().insertAll(part.map { it.toEntity() }) }
            }
        } else {
            backfill(time)
        }
        db.telemetryDao().prune(time - KEEP_DAYS * DAY_MS)
    }

    /** Години, коли застосунок не працював, заповнюються нормальним режимом, щоб на графіку не було розривів. */
    private suspend fun backfill(time: Long) {
        val last = db.telemetryDao().lastTimestamp() ?: return
        val gapHours = ((time - last) / HOUR_MS).toInt().coerceAtMost(30 * 24)
        if (gapHours < 1) return
        val sites = db.siteDao().allSites().map { it.toDomain() }
        val events = db.journalDao().since(last - DAY_MS).map { it.toDomain() }
        SampleData.telemetry(sites, events, time, days = gapHours / 24 + 1).filter { it.timestamp > last }.chunked(500)
            .forEach { part -> db.telemetryDao().insertAll(part.map { it.toEntity() }) }
    }

    private companion object {
        const val KEEP_DAYS = 35
    }
}
