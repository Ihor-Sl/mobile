package ua.kpi.tv32.reservecontrol.data.alert

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import ua.kpi.tv32.reservecontrol.MainActivity
import ua.kpi.tv32.reservecontrol.R
import ua.kpi.tv32.reservecontrol.ReserveApp
import ua.kpi.tv32.reservecontrol.domain.model.Alert
import ua.kpi.tv32.reservecontrol.domain.model.AlertCategory

/** Системні сповіщення з кнопками «Підтвердити» та «Відкласти», які працюють без відкриття застосунку. */
class AlertNotifier(context: Context) : AlertPoster {
    private val app = context.applicationContext
    private val manager = NotificationManagerCompat.from(app)

    /** Канали потрібні з Android 8; NotificationChannelCompat на старіших версіях нічого не робить. */
    fun ensureChannels() {
        AlertCategory.entries.forEach { c ->
            val importance = if (c == AlertCategory.ALARM) NotificationManagerCompat.IMPORTANCE_HIGH else NotificationManagerCompat.IMPORTANCE_DEFAULT
            manager.createNotificationChannel(
                NotificationChannelCompat.Builder(c.channelId, importance).setName(c.label).setDescription(c.description)
                    .setVibrationEnabled(c != AlertCategory.REMINDER).build()
            )
        }
    }

    override fun post(alert: Alert) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        if (!manager.areNotificationsEnabled()) return
        val notification = NotificationCompat.Builder(app, alert.category.channelId)
            .setSmallIcon(R.drawable.ic_stat_power)
            .setContentTitle(alert.title)
            .setContentText(alert.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alert.text))
            .setPriority(
                if (alert.category == AlertCategory.ALARM) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT
            )
            .setCategory(
                if (alert.category == AlertCategory.REMINDER) NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_ALARM
            )
            .setColor(accent(alert.category))
            .setWhen(alert.createdAt)
            .setGroup(GROUP)
            .setContentIntent(open(alert.id))
            .addAction(0, "Підтвердити", action(ACTION_ACK, alert.id, 1))
            .addAction(0, "Відкласти 1 хв", action(ACTION_SNOOZE, alert.id, 2))
            .build()
        manager.notify(alert.id.toInt(), notification)
    }

    override fun cancel(id: Long) = manager.cancel(id.toInt())

    /** requestCode унікальний для пари «тривога — дія», інакше кнопки різних сповіщень збіглися б. */
    private fun action(action: String, id: Long, slot: Int): PendingIntent {
        val intent = Intent(app, AlertActionReceiver::class.java).setAction(action).putExtra(EXTRA_ID, id)
        return PendingIntent.getBroadcast(app, id.toInt() * 10 + slot, intent, FLAGS)
    }

    private fun open(id: Long): PendingIntent {
        val intent = Intent(app, MainActivity::class.java).setAction(ACTION_OPEN).putExtra(EXTRA_ID, id)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(app, id.toInt() * 10, intent, FLAGS)
    }

    private fun accent(c: AlertCategory) = when (c) {
        AlertCategory.ALARM -> 0xFFC62828.toInt()
        AlertCategory.WARNING -> 0xFFE08A00.toInt()
        AlertCategory.REMINDER -> 0xFF1F5FA8.toInt()
    }

    companion object {
        const val ACTION_ACK = "ua.kpi.tv32.reservecontrol.ACK"
        const val ACTION_SNOOZE = "ua.kpi.tv32.reservecontrol.SNOOZE"
        const val ACTION_OPEN = "ua.kpi.tv32.reservecontrol.OPEN_ALERT"
        const val EXTRA_ID = "alert_id"
        private const val GROUP = "alerts"
        private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    }
}

/** Кнопки сповіщення: goAsync дозволяє дочекатися запису в базу після завершення onReceive. */
class AlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(AlertNotifier.EXTRA_ID, -1).takeIf { it >= 0 } ?: return
        val container = (context.applicationContext as ReserveApp).container
        val pending = goAsync()
        container.scope.launch {
            try {
                when (intent.action) {
                    AlertNotifier.ACTION_ACK -> container.alertCenter.acknowledge(id, container.auth.session.value?.name)
                    AlertNotifier.ACTION_SNOOZE -> container.alertCenter.snooze(id)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
