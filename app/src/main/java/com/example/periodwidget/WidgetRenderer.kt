package com.example.periodwidget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * Builds the RemoteViews for one widget instance.
 *
 * The two sizes use different layouts with different view ids, so each size gets
 * its own branch: RemoteViews.setTextViewText on an id the layout does not define
 * throws at bind time. Colours are resolved through Context.getColor because
 * setTextColor takes an ARGB int, not a colour resource id.
 */
object WidgetRenderer {

    private const val ADD_REQUEST_OFFSET = 1000

    fun render(
        context: Context,
        appWidgetId: Int,
        compact: Boolean,
        stats: CycleStats,
        kind: DayKind,
        todayStatus: String
    ): RemoteViews =
        if (compact) renderCompact(context, appWidgetId, stats, kind, todayStatus)
        else renderFull(context, appWidgetId, stats, kind, todayStatus)

    /** 2x1: status plus the next period date, nothing else fits. */
    private fun renderCompact(
        context: Context,
        appWidgetId: Int,
        stats: CycleStats,
        kind: DayKind,
        todayStatus: String
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_layout_small)
        val look = WidgetStyle.forKind(kind)

        views.setTextViewText(R.id.tv_today_status, todayStatus)
        // The 2x1 cell has room for the date alone; "下次：" plus a date is enough
        // to squeeze the status text into an ellipsis.
        views.setTextViewText(R.id.tv_next_period, compactNextLabel(context, stats))
        views.setImageViewResource(R.id.iv_status_icon, look.icon)
        views.setTextColor(R.id.tv_today_status, context.getColor(look.colorRes))
        views.setTextColor(R.id.tv_next_period, context.getColor(look.colorRes))
        views.setOnClickPendingIntent(R.id.widget_root, openApp(context, appWidgetId))
        return views
    }

    /** Date only, or a two-character state when there is no usable date. */
    private fun compactNextLabel(context: Context, stats: CycleStats): String {
        val next = stats.nextPredicted
            ?: return context.getString(R.string.widget_no_data)
        return when {
            stats.staleOpenDays > 0 -> context.getString(R.string.widget_compact_stale)
            stats.overdueDays > 0 -> context.getString(R.string.widget_compact_overdue)
            else -> next.takeLast(5)
        }
    }

    /** 2x2: status, cycle summary, next period, quick-add chip. */
    private fun renderFull(
        context: Context,
        appWidgetId: Int,
        stats: CycleStats,
        kind: DayKind,
        todayStatus: String
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_layout)
        val look = WidgetStyle.forKind(kind)

        views.setTextViewText(R.id.tv_today_status, todayStatus)
        views.setTextViewText(R.id.tv_cycle_info, cycleInfo(context, stats))
        views.setTextViewText(R.id.tv_next_period, nextPeriodLabel(context, stats))
        views.setImageViewResource(R.id.iv_status_icon, look.icon)
        views.setTextColor(R.id.tv_today_status, context.getColor(look.colorRes))

        views.setOnClickPendingIntent(R.id.widget_root, openApp(context, appWidgetId))
        views.setOnClickPendingIntent(
            R.id.btn_add_period,
            openApp(context, appWidgetId + ADD_REQUEST_OFFSET, WIDGET_EXTRA_OPEN_ADD)
        )
        return views
    }

    /**
     * The summary line. It says how many cycles the average came from, because
     * "周期 28 天" when the number is really the fallback default is a lie the user
     * would act on.
     */
    private fun cycleInfo(context: Context, stats: CycleStats): String = when {
        stats.usingDefaultCycle ->
            context.getString(R.string.widget_cycle_default, stats.periodLength)
        else ->
            context.getString(
                R.string.widget_cycle_info,
                stats.cycleLength,
                stats.periodLength,
                stats.cycleSamples
            )
    }

    /**
     * Next-period line. Two states replace the date, both for the same reason: a
     * number the user cannot act on is worse than a sentence telling them what to
     * fix. An overdue forecast is late; an unclosed record makes every number
     * downstream unreliable.
     */
    private fun nextPeriodLabel(context: Context, stats: CycleStats): String {
        val next = stats.nextPredicted
            ?: return context.getString(R.string.widget_no_prediction)
        return when {
            stats.staleOpenDays > 0 ->
                context.getString(R.string.widget_stale_open, stats.staleOpenDays)
            stats.overdueDays > 0 ->
                context.getString(R.string.widget_overdue, stats.overdueDays)
            else -> context.getString(R.string.widget_next_period, next.takeLast(5))
        }
    }

    private fun openApp(context: Context, requestCode: Int, extra: String? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (extra != null) putExtra(extra, true)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
