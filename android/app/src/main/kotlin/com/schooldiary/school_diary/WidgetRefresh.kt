package com.schooldiary.school_diary

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Единая точка обновления обоих виджетов.
 *
 * Будильник на каждой границе урока приходит в [ScheduleWidgetRefreshReceiver],
 * а не в один конкретный провайдер: так полный 4×2 и компактный 2×2
 * обновляются гарантированно вместе, даже если лаунчер держит только один
 * из них. После перерисовки список получает `notifyAppWidgetViewDataChanged`,
 * иначе `ListView` остаётся на старом уроке во время перемены.
 */
object WidgetRefresh {

    const val ACTION_REFRESH =
        "com.schooldiary.school_diary.SCHEDULE_WIDGET_REFRESH"

    private const val REQUEST_CODE = 7411

    /** Оба провайдера: полный и компактный. */
    private fun providers(): List<BaseScheduleWidgetProvider> = listOf(
        ScheduleWidgetProvider(),
        CompactScheduleWidgetProvider(),
    )

    fun refreshAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)

        providers().forEach { provider ->
            try {
                provider.refreshOwn(context)
            } catch (_: Throwable) {
                // Один сломанный виджет не должен мешать второму.
            }
            // У компактной вёрстки списка нет, поэтому уведомляем набор
            // id каждого провайдера отдельно: ошибка одного не сорвёт другой.
            val ids = manager.getAppWidgetIds(
                ComponentName(context, provider.javaClass),
            )
            if (ids.isEmpty()) return@forEach
            try {
                manager.notifyAppWidgetViewDataChanged(
                    ids,
                    R.id.widget_list,
                )
            } catch (_: Throwable) {
                // Компактная вёрстка не содержит ListView.
            }
        }
    }

    fun hasAnyWidget(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context)
        return providers().any { provider ->
            manager.getAppWidgetIds(
                ComponentName(context, provider.javaClass),
            ).isNotEmpty()
        }
    }

    fun scheduleNext(context: Context) {
        try {
            val payload = ScheduleWidgetData.readPayload(context)
            // При включённой симуляции системные будильники не нужны:
            // снимок и время статичны до следующей синхронизации с Flutter.
            if (payload == null ||
                payload.simulatedMinutes != null ||
                payload.simulatedWeekday != null
            ) {
                cancel(context)
                return
            }
            val trigger = ScheduleWidgetData.nextBoundary(payload)
            if (trigger == null) {
                cancel(context)
                return
            }

            val manager = context.getSystemService(Context.ALARM_SERVICE)
                as AlarmManager
            val pending = refreshIntent(context)
            manager.cancel(pending)

            val exactAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                manager.canScheduleExactAlarms()
            if (exactAllowed) {
                try {
                    manager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        trigger,
                        pending,
                    )
                    return
                } catch (_: SecurityException) {
                    // OEM отозвал разрешение между проверкой и вызовом.
                }
            }
            manager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                trigger,
                pending,
            )
        } catch (_: Throwable) {
            // Планирование не должно ломать текущую перерисовку.
        }
    }

    fun cancel(context: Context) {
        try {
            val manager = context.getSystemService(Context.ALARM_SERVICE)
                as AlarmManager
            manager.cancel(refreshIntent(context))
        } catch (_: Throwable) {
            // Нечего отменять.
        }
    }

    private fun refreshIntent(context: Context): PendingIntent {
        val intent = Intent(context, ScheduleWidgetRefreshReceiver::class.java)
            .setAction(ACTION_REFRESH)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags)
    }
}

/** Будильник границы урока: обновляет оба виджета и планирует следующий. */
class ScheduleWidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != WidgetRefresh.ACTION_REFRESH) return
        WidgetRefresh.refreshAll(context)
        WidgetRefresh.scheduleNext(context)
    }
}
