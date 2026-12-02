package com.schooldiary.school_diary

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Планировщик «Капсулы» (Live Alerts).
 *
 * Источник данных тот же, что у виджета: `schedule_data` в
 * `HomeWidgetPreferences`, включая симуляцию дня и времени. На каждой
 * границе урока/перемены [CapsuleAlarmReceiver] пересчитывает состояние;
 * уведомление публикуется один раз на смену состояния, секунды рисует
 * системный Chronometer.
 */
object CapsuleCoordinator {

    const val PREFERENCES = "diary_capsule"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_AUTO_START = "autoStart"
    private const val KEY_RUNNING = "running"

    const val ACTION_TICK = "com.schooldiary.school_diary.CAPSULE_TICK"
    private const val REQUEST_CODE = 7421
    private const val SHOW_REQUEST = 7422

    /** Длительность демонстрационной Капсулы для кнопки «Проверка». */
    private const val DEMO_DURATION_MS = 10L * 60L * 1_000L

    data class Plan(
        val shouldRun: Boolean,
        val isLesson: Boolean,
        val simulated: Boolean,
        val title: String,
        val content: String,
        val subText: String,
        val bigText: String,
        /** Ближайший звонок для `setShortCriticalText` на API 36. */
        val nearBell: String,
        /** База системного Chronometer: время звонка в epoch millis. */
        val targetMillis: Long,
        /** Следующая граница для AlarmManager (только реальное время). */
        val nextBoundaryMillis: Long?,
    )

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    fun isAutoStart(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_START, true)

    fun isRunning(context: Context): Boolean =
        prefs(context).getBoolean(KEY_RUNNING, false)

    fun setRunning(context: Context, running: Boolean) {
        prefs(context).edit().putBoolean(KEY_RUNNING, running).apply()
    }

    /**
     * Сохранить настройки из Flutter. Если включён автозапуск — Капсула
     * стартует прямо сейчас (когда идёт урок/перемена) или ставит будильник
     * на ближайший звонок. Выключение мгновенно убирает уведомление.
     */
    fun sync(context: Context, enabled: Boolean, autoStart: Boolean) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putBoolean(KEY_AUTO_START, autoStart)
            .apply()

        if (!enabled) {
            stop(context)
            return
        }
        if (!autoStart && !isRunning(context)) {
            cancelAlarm(context)
            return
        }

        val plan = plan(context) ?: run {
            stop(context)
            return
        }
        if (plan.shouldRun) {
            if (!canPostNotifications(context)) return
            startService(context)
        } else {
            if (isRunning(context)) {
                stopService(context)
                setRunning(context, false)
            }
            scheduleNext(context)
        }
    }

    /**
     * Ручная проверка: всегда запускает демонстрационную Капсулу с
     * обратным отсчётом на 10 минут. Расписание и текущее время не важны,
     * поэтому кнопка работает и на каникулах, и вечером.
     */
    fun startNow(context: Context): String? {
        val started = try {
            val intent = Intent(context, CapsuleService::class.java)
                .setAction(CapsuleService.ACTION_DEMO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            true
        } catch (_: Throwable) {
            false
        }
        if (!started) return "unavailable"
        return if (canPromote(context)) "promoted" else "legacy"
    }

    /** Демо-план: не зависит от расписания, таймер — ровно 10 минут. */
    fun demoPlan(context: Context): Plan {
        val english = ScheduleWidgetData.readPayload(context)?.english ?: false
        val target = System.currentTimeMillis() + DEMO_DURATION_MS
        val targetText = timeText(target)
        val title = if (english) "Capsule test" else "Капсула · проверка"
        val content = if (english) "Until $targetText" else "До $targetText"
        val subText = if (english) "Demo · 10 minutes" else "Демо · 10 минут"
        return Plan(
            shouldRun = true,
            isLesson = true,
            simulated = false,
            title = title,
            content = content,
            subText = subText,
            bigText = "$title\n$content\n$subText",
            nearBell = targetText,
            targetMillis = target,
            nextBoundaryMillis = null,
        )
    }

    /** Разбудить сервис в конце демо: он либо вернётся к реальному
     * расписанию, либо остановится и уберёт уведомление. */
    fun scheduleDemoStop(context: Context, trigger: Long) {
        setExactAlarm(context, trigger)
    }

    fun stopNow(context: Context) {
        stop(context)
    }

    fun stop(context: Context) {
        stopService(context)
        cancelAlarm(context)
        setRunning(context, false)
    }

    fun startService(context: Context): Boolean {
        return try {
            val intent = Intent(context, CapsuleService::class.java)
                .setAction(CapsuleService.ACTION_REFRESH)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            true
        } catch (_: Throwable) {
            // Фоновый запуск мог быть запрещён OEM-прошивкой.
            false
        }
    }

    fun stopService(context: Context) {
        try {
            context.stopService(Intent(context, CapsuleService::class.java))
        } catch (_: Throwable) {
            // Сервис уже остановлен.
        }
    }

    /**
     * Пересчитать текущее состояние. `null` — расписания нет или в нём
     * вообще нет уроков.
     */
    fun plan(context: Context): Plan? {
        val payload = ScheduleWidgetData.readPayload(context) ?: return null
        val hasLessons = payload.lessonsByDay.values.any { it.isNotEmpty() }
        if (!hasLessons) return null

        val systemNow = System.currentTimeMillis()
        val simulated = payload.simulatedMinutes != null ||
            payload.simulatedWeekday != null

        // Симуляция: сдвигаем календарь на выбранный день и берём выбранное
        // время. Chronometer всё равно тикает в реальном времени, поэтому
        // целимся на «оставшиеся» минуты от текущего момента.
        val dayCalendar = Calendar.getInstance().apply {
            timeInMillis = systemNow
            val targetDay = payload.simulatedWeekday
            if (targetDay != null) {
                val delta = targetDay - ScheduleWidgetData.dartDayOf(this)
                add(Calendar.DAY_OF_MONTH, delta)
            }
        }
        val day = ScheduleWidgetData.dartDayOf(dayCalendar)
        val minutes = payload.simulatedMinutes
            ?: (dayCalendar.get(Calendar.HOUR_OF_DAY) * 60 +
                dayCalendar.get(Calendar.MINUTE))
        val seconds = if (payload.simulatedMinutes == null) {
            dayCalendar.get(Calendar.SECOND)
        } else {
            0
        }
        val dayOff = day == 7 || (payload.saturdayOff && day == 6)
        val lessons = if (dayOff) {
            emptyList()
        } else {
            payload.lessonsByDay[day].orEmpty()
        }

        if (lessons.isNotEmpty()) {
            val first = lessons.first()
            if (minutes < first.start) {
                return beforeSchool(
                    payload,
                    dayCalendar,
                    first,
                    minutes,
                    seconds,
                    simulated,
                )
            }

            for (index in lessons.indices) {
                val lesson = lessons[index]
                if (minutes >= lesson.start && minutes < lesson.end) {
                    return lessonPlan(
                        payload,
                        dayCalendar,
                        lessons,
                        index,
                        minutes,
                        seconds,
                        simulated,
                    )
                }
            }

            for (index in lessons.indices) {
                val lesson = lessons[index]
                if (minutes < lesson.start) {
                    return breakPlan(
                        payload,
                        dayCalendar,
                        lessons,
                        index,
                        minutes,
                        seconds,
                        simulated,
                    )
                }
            }
        }

        // Уроки закончились, сегодня выходной или уроков нет: показывать
        // нечего, но автозапуск должен знать время следующего первого звонка.
        val next = nextSchoolDay(payload, dayCalendar, 1) ?: return null
        val target = boundary(
            next.calendar,
            next.lessons.first().start,
            dayCalendar,
            minutes,
            seconds,
            simulated,
        )
        return Plan(
            shouldRun = false,
            isLesson = false,
            simulated = simulated,
            title = "",
            content = "",
            subText = "",
            bigText = "",
            nearBell = next.lessons.first().startText,
            targetMillis = target,
            nextBoundaryMillis = target.takeIf { !simulated },
        )
    }

    private fun beforeSchool(
        payload: ScheduleWidgetData.Payload,
        dayCalendar: Calendar,
        first: ScheduleWidgetData.Lesson,
        minutes: Int,
        seconds: Int,
        simulated: Boolean,
    ): Plan {
        val target = boundary(
            dayCalendar,
            first.start,
            dayCalendar,
            minutes,
            seconds,
            simulated,
        )
        return Plan(
            shouldRun = false,
            isLesson = false,
            simulated = simulated,
            title = "",
            content = "",
            subText = "",
            bigText = "",
            nearBell = first.startText,
            targetMillis = target,
            nextBoundaryMillis = target.takeIf { !simulated },
        )
    }

    private fun lessonPlan(
        payload: ScheduleWidgetData.Payload,
        dayCalendar: Calendar,
        lessons: List<ScheduleWidgetData.Lesson>,
        index: Int,
        minutes: Int,
        seconds: Int,
        simulated: Boolean,
    ): Plan {
        val lesson = lessons[index]
        val next = lessons.getOrNull(index + 1)
        val english = payload.english
        val title = lessonName(payload, lesson)
        val content = if (english) {
            "Until ${lesson.endText}"
        } else {
            "До конца урока · ${lesson.endText}"
        }
        val nextLine = if (next == null) {
            if (english) "End of school day" else "Конец учебного дня"
        } else {
            if (english) {
                "Next: ${lessonName(payload, next)}"
            } else {
                "Далее: ${lessonName(payload, next)}"
            }
        }
        val target = boundary(
            dayCalendar,
            lesson.end,
            dayCalendar,
            minutes,
            seconds,
            simulated,
        )
        return Plan(
            shouldRun = true,
            isLesson = true,
            simulated = simulated,
            title = title,
            content = content,
            subText = nextLine,
            bigText = "$title\n$content\n$nextLine",
            nearBell = lesson.endText,
            targetMillis = target,
            nextBoundaryMillis = target.takeIf { !simulated },
        )
    }

    private fun breakPlan(
        payload: ScheduleWidgetData.Payload,
        dayCalendar: Calendar,
        lessons: List<ScheduleWidgetData.Lesson>,
        index: Int,
        minutes: Int,
        seconds: Int,
        simulated: Boolean,
    ): Plan {
        val next = lessons[index]
        val english = payload.english
        val title = lessonName(payload, next)
        val content = if (english) {
            "Break · until ${next.startText}"
        } else {
            "Перемена · до ${next.startText}"
        }
        val target = boundary(
            dayCalendar,
            next.start,
            dayCalendar,
            minutes,
            seconds,
            simulated,
        )
        return Plan(
            shouldRun = true,
            isLesson = false,
            simulated = simulated,
            title = title,
            content = content,
            subText = if (english) "Next lesson" else "Следующий урок",
            bigText = "$title\n$content",
            nearBell = next.startText,
            targetMillis = target,
            nextBoundaryMillis = target.takeIf { !simulated },
        )
    }

    // ---------------------------------------------------------------------
    // Будильники
    // ---------------------------------------------------------------------

    fun scheduleNext(context: Context) {
        if (!isEnabled(context)) {
            cancelAlarm(context)
            return
        }
        // Симуляция статична: реальные границы к ней неприменимы.
        val plan = plan(context) ?: run {
            cancelAlarm(context)
            return
        }
        if (plan.simulated) {
            cancelAlarm(context)
            return
        }
        if (!isAutoStart(context) && !isRunning(context)) {
            cancelAlarm(context)
            return
        }
        val trigger = plan.nextBoundaryMillis ?: run {
            cancelAlarm(context)
            return
        }
        setExactAlarm(context, trigger)
    }

    fun cancelAlarm(context: Context) {
        try {
            val manager = context.getSystemService(Context.ALARM_SERVICE)
                as AlarmManager
            manager.cancel(tickIntent(context))
        } catch (_: Throwable) {
            // Нечего отменять.
        }
    }

    private fun setExactAlarm(context: Context, trigger: Long) {
        try {
            val manager = context.getSystemService(Context.ALARM_SERVICE)
                as AlarmManager
            val pending = tickIntent(context)
            manager.cancel(pending)

            val exactAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                manager.canScheduleExactAlarms()
            // AlarmClock — самый надёжный тип на Realme UI: он будит
            // устройство даже в Doze и не даёт Chronometer уйти в минус.
            if (exactAllowed) {
                try {
                    manager.setAlarmClock(
                        AlarmManager.AlarmClockInfo(
                            trigger,
                            alarmClockShowIntent(context),
                        ),
                        pending,
                    )
                    return
                } catch (_: SecurityException) {
                    // Разрешение могли отозвать между проверкой и вызовом.
                }
                try {
                    manager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        trigger,
                        pending,
                    )
                    return
                } catch (_: SecurityException) {
                    // Переходим к неточному будильнику.
                }
            }
            manager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                trigger,
                pending,
            )
        } catch (_: Throwable) {
            // Будильник не критичен: состояние обновится при открытии app.
        }
    }

    private fun alarmClockShowIntent(context: Context): PendingIntent {
        val launch = context.packageManager.getLaunchIntentForPackage(
            context.packageName,
        ) ?: Intent(context, MainActivity::class.java)
        launch.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
        )
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getActivity(
            context,
            SHOW_REQUEST,
            launch,
            flags,
        )
    }

    private fun tickIntent(context: Context): PendingIntent {
        val intent = Intent(context, CapsuleAlarmReceiver::class.java)
            .setAction(ACTION_TICK)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags)
    }

    // ---------------------------------------------------------------------
    // Помощники
    // ---------------------------------------------------------------------

    private data class NextDay(
        val day: Int,
        val calendar: Calendar,
        val lessons: List<ScheduleWidgetData.Lesson>,
    )

    private fun nextSchoolDay(
        payload: ScheduleWidgetData.Payload,
        from: Calendar,
        startOffset: Int,
    ): NextDay? {
        for (offset in startOffset..7) {
            val calendar = Calendar.getInstance().apply {
                timeInMillis = from.timeInMillis
                add(Calendar.DAY_OF_MONTH, offset)
            }
            val day = ScheduleWidgetData.dartDayOf(calendar)
            if (day == 7 || (payload.saturdayOff && day == 6)) continue
            val lessons = payload.lessonsByDay[day].orEmpty()
            if (lessons.isEmpty()) continue
            return NextDay(day, calendar, lessons)
        }
        return null
    }

    /**
     * Epoch ближайшей границы. Для реального времени — точная дата/время,
     * для симуляции — «сейчас + оставшиеся минуты», иначе Chronometer
     * показывал бы отрицательный отсчёт.
     */
    private fun boundary(
        dayCalendar: Calendar,
        minutes: Int,
        reference: Calendar,
        currentMinutes: Int,
        currentSeconds: Int,
        simulated: Boolean,
    ): Long {
        if (!simulated) {
            val target = Calendar.getInstance().apply {
                timeInMillis = dayCalendar.timeInMillis
                set(Calendar.HOUR_OF_DAY, minutes / 60)
                set(Calendar.MINUTE, minutes % 60)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            return target.timeInMillis
        }
        val dayDiff = ((dayCalendar.timeInMillis - reference.timeInMillis) /
            (24L * 60L * 60L * 1_000L)).toInt()
        val remainingMinutes = dayDiff * 24 * 60 + minutes - currentMinutes
        return System.currentTimeMillis() +
            remainingMinutes.coerceAtLeast(0) * 60_000L -
            currentSeconds * 1_000L
    }

    private fun lessonName(
        payload: ScheduleWidgetData.Payload,
        lesson: ScheduleWidgetData.Lesson,
    ): String {
        val room = lesson.room
        if (!payload.showRooms || room.isNullOrBlank()) return lesson.subject
        return if (payload.english) {
            "${lesson.subject} · rm $room"
        } else {
            "${lesson.subject} · каб. $room"
        }
    }

    fun timeText(millis: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))

    fun canPromote(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        return try {
            context.getSystemService(android.app.NotificationManager::class.java)
                .canPostPromotedNotifications()
        } catch (_: Throwable) {
            false
        }
    }

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return context.checkSelfPermission(
            android.Manifest.permission.POST_NOTIFICATIONS,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}
