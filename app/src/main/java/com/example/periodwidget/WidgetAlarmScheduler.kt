package com.example.periodwidget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.LocalDate
import java.time.ZoneId

/**
 * Fires a refresh at local midnight.
 *
 * WorkManager's periodic job is deferred past a day on some OEMs and in Doze,
 * which leaves the widget showing yesterday's "in period, day N" and a stale
 * prediction until the app is opened again. A daily exact alarm is not subject
 * to those deferrals. It is re-armed on delivery, boot, app update and whenever
 * a widget is added.
 */
object WidgetAlarmScheduler {
    private const val REQUEST_CODE = 2001

    fun schedule(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val next = nextMidnightMillis()
        val pi = pending(context)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        }
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pending(context))
    }

    private fun pending(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, WidgetRefreshReceiver::class.java)
                .setAction(WidgetRefreshReceiver.ACTION_REFRESH),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /** Five seconds past midnight so the date has already flipped when we read it. */
    private fun nextMidnightMillis(): Long {
        val tomorrow = LocalDate.now().plusDays(1)
        return tomorrow.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 5_000L
    }
}

/** Re-arms the daily alarm and refreshes the widget right after midnight. */
class WidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REFRESH) return
        WidgetUpdateWorker.enqueueNow(context)
        WidgetAlarmScheduler.schedule(context)
    }

    companion object {
        const val ACTION_REFRESH = "com.example.periodwidget.action.WIDGET_REFRESH"
    }
}
