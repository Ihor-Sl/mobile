package ua.kpi.tv32.reservecontrol.data.alert

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.flow.first
import ua.kpi.tv32.reservecontrol.ReserveApp
import ua.kpi.tv32.reservecontrol.core.time.DAY_MS
import ua.kpi.tv32.reservecontrol.core.time.TimeText
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory
import ua.kpi.tv32.reservecontrol.domain.model.AlertOrigin
import ua.kpi.tv32.reservecontrol.domain.model.ReserveUnit
import java.util.concurrent.TimeUnit

/** Відкладена тривога: задача WorkManager переживає закриття застосунку й перезапуск телефона. */
class WorkSnoozeScheduler(private val context: Context) : SnoozeScheduler {
    override fun schedule(alertId: Long, delayMs: Long) {
        val request = OneTimeWorkRequestBuilder<SnoozeWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(KEY_ID to alertId))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("snooze_$alertId", ExistingWorkPolicy.REPLACE, request)
    }

    companion object {
        const val KEY_ID = "id"
    }
}

class SnoozeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getLong(WorkSnoozeScheduler.KEY_ID, -1).takeIf { it >= 0 } ?: return Result.failure()
        (applicationContext as ReserveApp).container.alertCenter.reactivate(id)
        return Result.success()
    }
}

/** Правила планових нагадувань; винесено окремо, щоб перевіряти модульними тестами. */
object MaintenanceRules {
    const val SERVICE_PERIOD_DAYS = 120

    fun overdue(units: List<ReserveUnit>, now: Long): List<ReserveUnit> =
        units.filter { it.servicedAt > 0 && now - it.servicedAt > SERVICE_PERIOD_DAYS * DAY_MS }
}

/** Щоденна перевірка: прострочене ТО джерел і нагадування про випробування АВР щопонеділка. */
class MaintenanceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as ReserveApp).container
        val now = System.currentTimeMillis()
        val sites = container.sites.sites.first()
        val names = sites.associate { it.id to it.facility.name }
        MaintenanceRules.overdue(sites.flatMap { it.units }, now).forEach { u ->
            container.alertCenter.raise(
                "service:${u.inventory}", AlertCategory.REMINDER, "Прострочене ТО ${u.inventory}",
                "${names[u.facilityId]}: останнє обслуговування ${TimeText.date(u.servicedAt)}", AlertOrigin.SCHEDULE, u.facilityId,
            )
        }
        if (TimeText.isMonday(now)) {
            container.alertCenter.raise(
                "weekly:${TimeText.isoDate(now)}", AlertCategory.REMINDER, "Щотижневе випробування АВР",
                "Проведіть випробування перемикання на резерв для об'єктів із ДГУ", AlertOrigin.SCHEDULE, null,
            )
        }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<MaintenanceWorker>(1, TimeUnit.DAYS).setInitialDelay(2, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("maintenance", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
