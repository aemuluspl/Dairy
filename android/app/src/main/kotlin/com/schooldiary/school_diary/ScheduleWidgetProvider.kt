package com.schooldiary.school_diary

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews

/**
 * Общая логика нативных виджетов расписания.
 *
 * Один и тот же провайдер умеет рисовать две вёрстки:
 * - полный список уроков (4×2 и шире);
 * - компактную карточку с текущим/ближайшим уроком (2×2).
 *
 * Вёрстка выбирается по фактической ширине виджета: на Android 12+ через
 * SizeF из [AppWidgetManager.OPTION_APPWIDGET_SIZES], на старых версиях —
 * через minWidth. Прошедшие уроки в список не попадают, поэтому
 * setScrollPosition больше не нужен.
 *
 * Данные приходят из Flutter через `home_widget` в SharedPreferences
 * `HomeWidgetPreferences` под ключом `schedule_data` (JSON).
 */
abstract class BaseScheduleWidgetProvider : AppWidgetProvider() {

    /** Какая вёрстка используется, если размер ещё неизвестен. */
    protected open val compactByDefault: Boolean get() = false

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { id ->
            updateSafely(context, appWidgetManager, id)
        }
        notifySafely(context, appWidgetIds)
        scheduleNextUpdate(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle,
    ) {
        super.onAppWidgetOptionsChanged(
            context,
            appWidgetManager,
            appWidgetId,
            newOptions,
        )
        updateSafely(context, appWidgetManager, appWidgetId, newOptions)
        notifySafely(context, intArrayOf(appWidgetId))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_REFRESH,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_BOOT_COMPLETED,
            -> {
                refreshAll(context)
                scheduleNextUpdate(context)
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val manager = AppWidgetManager.getInstance(context)
        val remaining = manager.getAppWidgetIds(
            ComponentName(context, javaClass),
        )
        if (remaining.isEmpty()) cancelUpdate(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        cancelUpdate(context)
    }

    private fun refreshAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            ComponentName(context, javaClass),
        )
        if (ids.isEmpty()) return
        ids.forEach { id ->
            updateSafely(context, manager, id)
        }
        notifySafely(context, ids)
    }

    /** Обновление списка не должно ронять процесс лаунчера. */
    private fun notifySafely(context: Context, ids: IntArray) {
        try {
            AppWidgetManager.getInstance(context)
                .notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
        } catch (_: Throwable) {
            // Компактная вёрстка не содержит списка.
        }
    }

    // ---------------------------------------------------------------------
    // Отрисовка
    // ---------------------------------------------------------------------

    private fun updateSafely(
        context: Context,
        manager: AppWidgetManager,
        widgetId: Int,
        options: android.os.Bundle? = null,
    ) {
        val views = try {
            buildViews(context, manager, widgetId, options)
        } catch (_: Throwable) {
            fallbackViews(context)
        } ?: return
        try {
            manager.updateAppWidget(widgetId, views)
        } catch (_: Throwable) {
            // Лаунчер мог удалить виджет между выборкой и обновлением.
        }
    }

    private fun buildViews(
        context: Context,
        manager: AppWidgetManager,
        widgetId: Int,
        options: android.os.Bundle? = null,
    ): RemoteViews {
        val snapshot = ScheduleWidgetData.snapshot(context)
        val palette = ScheduleWidgetData.palette(context, snapshot)
        val widthDp = ScheduleWidgetData.widgetWidthDp(
            context,
            manager,
            widgetId,
            options,
        )
        val compact = if (widthDp > 0f) {
            widthDp < COMPACT_WIDTH_DP
        } else {
            compactByDefault
        }

        return if (compact) {
            buildCompactViews(context, snapshot, palette)
        } else {
            buildFullViews(context, snapshot, palette, widgetId)
        }
    }

    /** Полная вёрстка: шапка + прокручиваемый список уроков. */
    private fun buildFullViews(
        context: Context,
        snapshot: ScheduleWidgetData.Snapshot,
        palette: ScheduleWidgetData.Palette,
        widgetId: Int,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.schedule_widget)
        views.setInt(
            R.id.widget_root,
            "setBackgroundResource",
            palette.background,
        )
        views.setTextViewText(R.id.widget_day, snapshot.title)
        views.setTextColor(R.id.widget_day, palette.primary)
        views.setTextViewText(R.id.widget_note, "")
        views.setTextColor(R.id.widget_note, palette.muted)

        views.setTextViewText(R.id.widget_empty, snapshot.emptyText)
        views.setTextColor(R.id.widget_empty, palette.muted)

        val hasRows = snapshot.rows.isNotEmpty()
        views.setViewVisibility(
            R.id.widget_list,
            if (hasRows) View.VISIBLE else View.GONE,
        )
        views.setViewVisibility(
            R.id.widget_empty,
            if (hasRows) View.GONE else View.VISIBLE,
        )

        if (hasRows) {
            val adapterIntent = Intent(context, ScheduleWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                // Уникальные данные на каждый экземпляр: иначе система
                // переиспользует один и тот же Intent и фабрику.
                data = Uri.parse("hash://schedule-widget/$widgetId")
            }
            views.setRemoteAdapter(R.id.widget_list, adapterIntent)
            views.setEmptyView(R.id.widget_list, R.id.widget_empty)
            views.setPendingIntentTemplate(
                R.id.widget_list,
                launchIntent(context, templateFlags()),
            )
        }

        attachClick(context, views, R.id.widget_root)
        return views
    }

    /**
     * Компактная вёрстка 2×2. Стиль приходит из Flutter (`compactStyle`):
     * «Карточка» — акцентная полоска и плашка «Далее», «Барабан» — три
     * строки с фокусом на текущем уроке.
     */
    private fun buildCompactViews(
        context: Context,
        snapshot: ScheduleWidgetData.Snapshot,
        palette: ScheduleWidgetData.Palette,
    ): RemoteViews {
        return if (snapshot.compactStyle == ScheduleWidgetData.STYLE_WHEEL) {
            buildCompactWheelViews(context, snapshot, palette)
        } else {
            buildCompactCardViews(context, snapshot, palette)
        }
    }

    /** Стиль «Карточка»: день, акцентная полоска, урок и плашка «Далее». */
    private fun buildCompactCardViews(
        context: Context,
        snapshot: ScheduleWidgetData.Snapshot,
        palette: ScheduleWidgetData.Palette,
    ): RemoteViews {
        val views = RemoteViews(
            context.packageName,
            R.layout.schedule_widget_compact_card,
        )
        views.setInt(
            R.id.widget_compact_root,
            "setBackgroundResource",
            palette.background,
        )
        views.setTextViewText(R.id.widget_compact_day, snapshot.compactTitle)
        views.setTextColor(R.id.widget_compact_day, palette.muted)

        val primary = snapshot.rows.firstOrNull()
        val next = snapshot.rows.getOrNull(1)
        val labels = ScheduleWidgetData.Labels(snapshot.english)

        if (primary == null) {
            views.setTextViewText(
                R.id.widget_compact_subject,
                snapshot.emptyText,
            )
            views.setTextColor(R.id.widget_compact_subject, palette.muted)
            views.setViewVisibility(R.id.widget_compact_time, View.GONE)
            views.setViewVisibility(R.id.widget_compact_stripe, View.GONE)
        } else {
            views.setViewVisibility(R.id.widget_compact_stripe, View.VISIBLE)
            views.setInt(
                R.id.widget_compact_stripe,
                "setBackgroundColor",
                palette.accent,
            )
            views.setTextViewText(R.id.widget_compact_subject, primary.text)
            views.setTextColor(R.id.widget_compact_subject, palette.primary)
            if (primary.time == null) {
                views.setViewVisibility(R.id.widget_compact_time, View.GONE)
            } else {
                views.setViewVisibility(R.id.widget_compact_time, View.VISIBLE)
                views.setTextViewText(R.id.widget_compact_time, primary.time)
                views.setTextColor(R.id.widget_compact_time, palette.muted)
            }
        }

        views.setInt(
            R.id.widget_compact_next_plate,
            "setBackgroundResource",
            palette.nextRow,
        )
        views.setViewVisibility(
            R.id.widget_compact_next_plate,
            if (primary == null) View.GONE else View.VISIBLE,
        )
        if (next == null) {
            views.setTextViewText(R.id.widget_compact_next, labels.endOfDay)
            views.setTextViewText(R.id.widget_compact_next_time, "")
        } else {
            views.setTextViewText(
                R.id.widget_compact_next,
                "${labels.next} · ${next.text}",
            )
            views.setTextViewText(
                R.id.widget_compact_next_time,
                next.startTime.orEmpty(),
            )
        }
        views.setTextColor(R.id.widget_compact_next, palette.muted)
        views.setTextColor(R.id.widget_compact_next_time, palette.muted)

        attachClick(context, views, R.id.widget_compact_root)
        return views
    }

    /** Стиль «Барабан»: предыдущий, текущий в фокусе и следующий урок. */
    private fun buildCompactWheelViews(
        context: Context,
        snapshot: ScheduleWidgetData.Snapshot,
        palette: ScheduleWidgetData.Palette,
    ): RemoteViews {
        val views = RemoteViews(
            context.packageName,
            R.layout.schedule_widget_compact_wheel,
        )
        views.setInt(
            R.id.widget_compact_root,
            "setBackgroundResource",
            palette.background,
        )
        // Верхняя строка: предыдущий урок, а если его нет — заголовок дня.
        views.setTextViewText(
            R.id.widget_compact_prev,
            snapshot.previous ?: snapshot.compactTitle,
        )
        views.setTextColor(R.id.widget_compact_prev, palette.compactMuted())

        val primary = snapshot.rows.firstOrNull()
        val next = snapshot.rows.getOrNull(1)
        val labels = ScheduleWidgetData.Labels(snapshot.english)

        views.setInt(
            R.id.widget_compact_center,
            "setBackgroundResource",
            palette.nextRow,
        )
        if (primary == null) {
            views.setTextViewText(
                R.id.widget_compact_subject,
                snapshot.emptyText,
            )
            views.setTextColor(R.id.widget_compact_subject, palette.muted)
            views.setViewVisibility(R.id.widget_compact_time, View.GONE)
        } else {
            views.setTextViewText(R.id.widget_compact_subject, primary.text)
            views.setTextColor(R.id.widget_compact_subject, palette.primary)
            if (primary.time == null) {
                views.setViewVisibility(R.id.widget_compact_time, View.GONE)
            } else {
                views.setViewVisibility(R.id.widget_compact_time, View.VISIBLE)
                views.setTextViewText(R.id.widget_compact_time, primary.time)
                views.setTextColor(R.id.widget_compact_time, palette.muted)
            }
        }

        // Нижняя строка: следующий урок с временем начала или «Конец дня».
        val nextText = when {
            primary == null -> ""
            next == null -> labels.endOfDay
            else -> next.startTime?.let { "${next.text} · $it" } ?: next.text
        }
        views.setTextViewText(R.id.widget_compact_next, nextText)
        views.setTextColor(R.id.widget_compact_next, palette.compactMuted())

        attachClick(context, views, R.id.widget_compact_root)
        return views
    }

    /** Минимальный безопасный виджет: шапка и «Расписание не загружено». */
    private fun fallbackViews(context: Context): RemoteViews? {
        return try {
            val views = RemoteViews(context.packageName, R.layout.schedule_widget)
            val dark = ScheduleWidgetData.systemDark(context)
            val palette = ScheduleWidgetData.palette(
                context,
                ScheduleWidgetData.Snapshot(
                    title = context.getString(R.string.widget_title),
                    compactTitle = context.getString(R.string.widget_title),
                    emptyText = context.getString(R.string.widget_not_loaded),
                    dark = dark,
                    dynamicColors = false,
                    english = false,
                    rows = emptyList(),
                ),
            )
            views.setInt(
                R.id.widget_root,
                "setBackgroundResource",
                palette.background,
            )
            views.setTextViewText(
                R.id.widget_day,
                context.getString(R.string.widget_title),
            )
            views.setTextColor(R.id.widget_day, palette.primary)
            views.setTextViewText(R.id.widget_note, "")
            views.setTextViewText(
                R.id.widget_empty,
                context.getString(R.string.widget_not_loaded),
            )
            views.setTextColor(R.id.widget_empty, palette.muted)
            views.setViewVisibility(R.id.widget_list, View.GONE)
            views.setViewVisibility(R.id.widget_empty, View.VISIBLE)
            attachClick(context, views, R.id.widget_root)
            views
        } catch (_: Throwable) {
            null
        }
    }

    private fun attachClick(context: Context, views: RemoteViews, rootId: Int) {
        try {
            views.setOnClickPendingIntent(
                rootId,
                launchIntent(context, pendingFlags()),
            )
        } catch (_: Throwable) {
            // Клик не критичен для отрисовки.
        }
    }

    private fun launchIntent(context: Context, flags: Int): PendingIntent {
        val launch = context.packageManager
            .getLaunchIntentForPackage(context.packageName)
            ?: Intent(context, MainActivity::class.java)
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, CLICK_REQUEST, launch, flags)
    }

    // ---------------------------------------------------------------------
    // Обновления по расписанию
    // ---------------------------------------------------------------------

    private fun scheduleNextUpdate(context: Context) {
        try {
            val payload = ScheduleWidgetData.readPayload(context)
            if (payload == null || payload.simulatedMinutes != null ||
                payload.simulatedWeekday != null
            ) {
                cancelUpdate(context)
                return
            }
            val trigger = ScheduleWidgetData.nextBoundary(payload) ?: return
            val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pending = refreshIntent(context)
            manager.cancel(pending)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                !manager.canScheduleExactAlarms()
            ) {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending)
            } else {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending)
            }
        } catch (_: SecurityException) {
            // Нет разрешения на точные будильники — виджет обновится при
            // следующем открытии приложения или по системному времени.
        } catch (_: Throwable) {
            // Планирование не должно ломать обновление виджета.
        }
    }

    private fun refreshIntent(context: Context): PendingIntent {
        val intent = Intent(context, javaClass).setAction(ACTION_REFRESH)
        return PendingIntent.getBroadcast(
            context,
            REFRESH_REQUEST,
            intent,
            pendingFlags(),
        )
    }

    private fun cancelUpdate(context: Context) {
        try {
            val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            manager.cancel(refreshIntent(context))
        } catch (_: Throwable) {
            // Нечего отменять.
        }
    }

    private fun pendingFlags(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
    }

    /**
     * Шаблон клика по строке списка: конкретную строку система дополняет
     * fill-in intent'ом, поэтому PendingIntent должен быть изменяемым.
     */
    private fun templateFlags(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
    }

    companion object {
        private const val ACTION_REFRESH =
            "com.schooldiary.school_diary.SCHEDULE_WIDGET_REFRESH"
        private const val REFRESH_REQUEST = 7411
        private const val CLICK_REQUEST = 7412

        /** Ниже этой ширины показываем компактную карточку 2×2. */
        private const val COMPACT_WIDTH_DP = 200f
    }
}

/** Полный виджет расписания (по умолчанию 4×2). */
class ScheduleWidgetProvider : BaseScheduleWidgetProvider()

/** Компактный виджет (по умолчанию 2×2), растягивается до полного списка. */
class CompactScheduleWidgetProvider : BaseScheduleWidgetProvider() {
    override val compactByDefault: Boolean get() = true
}
