package ua.kpi.tv32.reservecontrol.data.alert

import kotlinx.coroutines.flow.first
import ua.kpi.tv32.reservecontrol.domain.model.Alert
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory
import ua.kpi.tv32.reservecontrol.domain.model.AlertOrigin
import ua.kpi.tv32.reservecontrol.domain.model.AlertStatus
import ua.kpi.tv32.reservecontrol.domain.repository.AlertCenter
import ua.kpi.tv32.reservecontrol.domain.repository.AlertRepository
import ua.kpi.tv32.reservecontrol.domain.repository.SettingsRepository

/** Показ системних сповіщень (у тестах — підміна). */
interface AlertPoster {
    fun post(alert: Alert)
    fun cancel(id: Long)
}

/** Відкладений повтор тривоги. */
fun interface SnoozeScheduler {
    fun schedule(alertId: Long, delayMs: Long)
}

/** Життєвий цикл тривоги в одному місці: його викликають екран, кнопки сповіщення та WorkManager. */
class AlertCenterImpl(
    private val alerts: AlertRepository,
    private val settings: SettingsRepository,
    private val poster: AlertPoster,
    private val scheduler: SnoozeScheduler,
    private val now: () -> Long = System::currentTimeMillis,
) : AlertCenter {

    override suspend fun raise(
        key: String,
        category: AlertCategory,
        title: String,
        text: String,
        origin: AlertOrigin,
        facilityId: String?,
    ): Alert? {
        if (alerts.hasOpen(key)) return null
        val draft = Alert(
            key = key,
            category = category,
            title = title,
            text = text,
            origin = origin,
            facilityId = facilityId,
            createdAt = now(),
        )
        val alert = draft.copy(id = alerts.insert(draft))
        post(alert)
        return alert
    }

    override suspend fun acknowledge(id: Long, by: String?) {
        change(id) { it.copy(status = AlertStatus.ACKNOWLEDGED, snoozedUntil = null, handledBy = by) }
        poster.cancel(id)
    }

    override suspend fun snooze(id: Long, delayMs: Long) {
        change(id) { it.copy(status = AlertStatus.SNOOZED, snoozedUntil = now() + delayMs) } ?: return
        poster.cancel(id)
        scheduler.schedule(id, delayMs)
    }

    override suspend fun reactivate(id: Long) {
        // Підтверджена за час відкладення тривога не повертається
        if (alerts.find(id)?.status != AlertStatus.SNOOZED) return
        change(id) { it.copy(status = AlertStatus.ACTIVE, snoozedUntil = null) }?.let { post(it) }
    }

    private suspend fun change(id: Long, transform: (Alert) -> Alert): Alert? {
        val updated = alerts.find(id)?.let(transform)?.copy(updatedAt = now()) ?: return null
        alerts.update(updated)
        return updated
    }

    private suspend fun post(alert: Alert) {
        if (alert.category in settings.enabledCategories.first()) poster.post(alert)
    }
}
