package com.schooldiary.school_diary

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.appwidget.AppWidgetManager
import android.util.SizeF
import androidx.core.graphics.ColorUtils
import org.json.JSONObject
import java.util.Calendar

/**
 * Общий слой данных нативного виджета.
 *
 * Провайдер и [ScheduleWidgetService] читают один и тот же снимок, поэтому
 * заголовок, пустое состояние и строки списка не расходятся. Любая ошибка
 * разбора или построения строк превращается в безопасное «Нет данных»
 * вместо падения виджета.
 *
 * Прошедшие уроки остаются в полном списке 4×2: их можно посмотреть,
 * прокрутив виджет вверх. Компактная вёрстка по-прежнему начинается
 * с текущего или ближайшего следующего урока.
 */
object ScheduleWidgetData {

    const val PREFERENCES = "HomeWidgetPreferences"
    const val DATA_KEY = "schedule_data"

    const val STYLE_CARD = "card"
    const val STYLE_WHEEL = "wheel"

    data class Lesson(
        val subject: String,
        val start: Int,
        val end: Int,
        val startText: String,
        val endText: String,
        val room: String?,
        val number: Int?,
    )

    data class Payload(
        val lessonsByDay: Map<Int, List<Lesson>>,
        val showRooms: Boolean,
        val saturdayOff: Boolean,
        val dark: Boolean,
        val english: Boolean,
        val dynamicColors: Boolean,
        val compactStyle: String,
        val translucent: Boolean,
        val simulatedMinutes: Int?,
        val simulatedWeekday: Int?,
    )

    enum class RowStyle { PAST, CURRENT, NEXT, NORMAL, BREAK }

    data class Row(
        val text: String,
        val time: String?,
        val style: RowStyle,
        val number: Int?,
        /** «NEXT» / «СЛЕД» у следующего урока, у остальных строк null. */
        val badgeText: String? = null,
        /** Только время начала — для компактных стилей. */
        val startTime: String? = null,
    )

    /** Готовый к отрисовке снимок: шапка, пустое состояние и строки. */
    data class Snapshot(
        val title: String,
        /** Короткий заголовок для компактной вёрстки 2×2. */
        val compactTitle: String,
        val emptyText: String,
        val dark: Boolean,
        val dynamicColors: Boolean,
        val english: Boolean,
        val rows: List<Row>,
        /** Строки для полного списка 4×2, включая прошедшие уроки. */
        val fullRows: List<Row> = rows,
        /** Индекс текущего/ближайшего урока в [fullRows] для скролла. */
        val activeIndex: Int = 0,
        /** Стиль компактного виджета: `card` или `wheel`. */
        val compactStyle: String = STYLE_CARD,
        /** Полупрозрачный фон: обои мягко просвечивают сквозь виджет. */
        val translucent: Boolean = true,
        /** Название предыдущего урока сегодня (для стиля «Барабан»). */
        val previous: String? = null,
    )

    /**
     * Палитра виджета. В обычном режиме — монохромная палитра приложения,
     * в режиме Material You — системные цвета обоев (Android 12+).
     */
    class Palette(
        val primary: Int,
        val muted: Int,
        val onAccent: Int,
        val accent: Int,
        val background: Int,
        val badgeBackground: Int,
        val currentRow: Int,
        val nextRow: Int,
        val breakRow: Int,
        val dark: Boolean,
        /**
         * ARGB для тонировки круглого фона виджета (Material You).
         * `null` — использовать [background] как есть, без тонировки.
         */
        val backgroundTint: Int? = null,
        /** ARGB мягкой заливки текущего урока; `null` — drawable [currentRow]. */
        val currentRowTint: Int? = null,
        /** ARGB мягкого бейджа «СЛЕД»; `null` — drawable [badgeBackground]. */
        val badgeTint: Int? = null,
    ) {
        fun rowBackground(style: RowStyle): Int = when (style) {
            RowStyle.CURRENT -> currentRow
            RowStyle.NEXT -> nextRow
            RowStyle.BREAK -> breakRow
            RowStyle.PAST, RowStyle.NORMAL -> R.drawable.widget_row_transparent
        }

        fun nameColor(style: RowStyle): Int = when (style) {
            RowStyle.CURRENT -> onAccent
            RowStyle.PAST -> withAlpha(primary, 0.45f)
            RowStyle.BREAK -> muted
            else -> primary
        }

        fun timeColor(style: RowStyle): Int = when (style) {
            RowStyle.CURRENT -> onAccent
            RowStyle.PAST -> withAlpha(muted, 0.45f)
            else -> muted
        }

        fun stripeColor(style: RowStyle): Int = when (style) {
            // Ярким остаётся только индикатор слева, текст — контрастный.
            RowStyle.CURRENT -> accent
            RowStyle.PAST -> withAlpha(primary, 0.18f)
            RowStyle.NEXT -> accent
            else -> withAlpha(primary, 0.38f)
        }

        /** Приглушённый цвет верхней/нижней строки «Барабана» (~38%). */
        fun compactMuted(): Int {
            val alpha = (0xFF * 0.38f).toInt().coerceIn(0, 0xFF)
            return Color.argb(
                alpha,
                Color.red(muted),
                Color.green(muted),
                Color.blue(muted),
            )
        }
    }

    // ---------------------------------------------------------------------
    // Снимок
    // ---------------------------------------------------------------------

    fun snapshot(context: Context): Snapshot {
        return try {
            buildSnapshot(context)
        } catch (_: Throwable) {
            Snapshot(
                title = context.getString(R.string.widget_title),
                compactTitle = context.getString(R.string.widget_title),
                emptyText = context.getString(R.string.widget_not_loaded),
                dark = systemDark(context),
                dynamicColors = false,
                english = false,
                rows = emptyList(),
            )
        }
    }

    private fun buildSnapshot(context: Context): Snapshot {
        val payload = readPayload(context)
        val dark = payload?.dark ?: systemDark(context)
        val dynamicColors = payload?.dynamicColors ?: false
        val labels = Labels(payload?.english ?: false)

        if (payload == null) {
            return Snapshot(
                title = context.getString(R.string.widget_title),
                compactTitle = context.getString(R.string.widget_title),
                emptyText = context.getString(R.string.widget_not_loaded),
                dark = dark,
                dynamicColors = dynamicColors,
                english = false,
                rows = emptyList(),
            )
        }

        // Пустая база или сброшенное расписание: ни одного урока нет ни в
        // одном дне. Показываем статичное состояние вместо пустого списка.
        val hasAnyLessons = payload.lessonsByDay.values.any { it.isNotEmpty() }
        if (!hasAnyLessons) {
            return Snapshot(
                title = context.getString(R.string.widget_title),
                compactTitle = context.getString(R.string.widget_title),
                emptyText = context.getString(R.string.widget_not_loaded),
                dark = dark,
                dynamicColors = dynamicColors,
                english = payload.english,
                rows = emptyList(),
                compactStyle = payload.compactStyle,
                translucent = payload.translucent,
            )
        }

        val calendar = Calendar.getInstance()
        // Отладочная симуляция дня важнее системного дня недели.
        val day = payload.simulatedWeekday ?: dartDayOf(calendar)
        val systemMinutes = calendar.get(Calendar.HOUR_OF_DAY) * 60 +
            calendar.get(Calendar.MINUTE)
        // Отладочная симуляция времени важнее системных часов.
        val nowMinutes = payload.simulatedMinutes ?: systemMinutes
        val dayOff = isDayOff(day, payload)
        val todayTitle = "${labels.today} · ${labels.dayName(day)}"
        val compactToday = "${labels.today} · ${labels.shortDayName(day)}"

        // Выходной: сразу показываем ближайший учебный день, а не пустую
        // плашку «Выходной». Логика та же, что и вечером после последнего
        // урока.
        if (dayOff) {
            val upcoming = upcomingDay(payload, day)
            if (upcoming != null) {
                return upcomingSnapshot(upcoming, payload, labels, dark)
            }
            return Snapshot(
                title = todayTitle,
                compactTitle = compactToday,
                emptyText = labels.dayOff,
                dark = dark,
                dynamicColors = dynamicColors,
                english = payload.english,
                rows = emptyList(),
                compactStyle = payload.compactStyle,
                translucent = payload.translucent,
            )
        }

        val lessons = payload.lessonsByDay[day].orEmpty()
        if (lessons.isEmpty()) {
            return Snapshot(
                title = todayTitle,
                compactTitle = compactToday,
                emptyText = labels.noLessons,
                dark = dark,
                dynamicColors = dynamicColors,
                english = payload.english,
                rows = emptyList(),
                compactStyle = payload.compactStyle,
                translucent = payload.translucent,
            )
        }

        // Последний урок сегодня уже закончился: показываем расписание
        // следующего учебного дня, а не пустой вечер. Время для такого дня
        // отрицательное, поэтому первый урок сразу получает стиль NEXT.
        // `>=`, а не `>`: в минуту окончания последнего урока список
        // обязан сразу перескочить на следующий день, не показывая
        // «Сегодня уроков нет» ни на один кадр.
        if (nowMinutes >= lessons.maxOf { it.end }) {
            val upcoming = upcomingDay(payload, day)
            if (upcoming != null) {
                return upcomingSnapshot(upcoming, payload, labels, dark)
            }
            return Snapshot(
                title = todayTitle,
                compactTitle = compactToday,
                emptyText = labels.noLessons,
                dark = dark,
                dynamicColors = dynamicColors,
                english = payload.english,
                rows = emptyList(),
                compactStyle = payload.compactStyle,
                translucent = payload.translucent,
            )
        }

        // Компактная вёрстка начинается с текущего урока, а полный список
        // 4×2 сохраняет прошедшие уроки выше: пользователь может прокрутить
        // виджет вверх и посмотреть, что уже было.
        val rows = buildLessonRows(
            lessons,
            nowMinutes,
            payload.showRooms,
            labels,
            skipPast = true,
        )
        if (rows.isEmpty()) {
            return Snapshot(
                title = todayTitle,
                compactTitle = compactToday,
                emptyText = labels.noLessons,
                dark = dark,
                dynamicColors = dynamicColors,
                english = payload.english,
                rows = emptyList(),
                compactStyle = payload.compactStyle,
                translucent = payload.translucent,
            )
        }
        val fullRows = buildLessonRows(
            lessons,
            nowMinutes,
            payload.showRooms,
            labels,
            skipPast = false,
        )
        // Первая видимая строка полного списка — текущий урок или ближайший
        // следующий; прошедшие остаются выше неё.
        val activeIndex = fullRows.indexOfFirst {
            it.style == RowStyle.CURRENT || it.style == RowStyle.NEXT
        }.coerceAtLeast(0)
        // Предыдущий урок нужен только компактному стилю «Барабан».
        val previousLesson = lessons
            .lastOrNull { it.end <= nowMinutes }
            ?.let { labels.lessonName(it.subject, it.room, payload.showRooms) }
        return Snapshot(
            title = todayTitle,
            compactTitle = compactToday,
            emptyText = "",
            dark = dark,
            dynamicColors = dynamicColors,
            english = payload.english,
            rows = rows,
            fullRows = fullRows,
            activeIndex = activeIndex,
            compactStyle = payload.compactStyle,
            translucent = payload.translucent,
            previous = previousLesson,
        )
    }

    /** Ближайший непустой учебный день в пределах недели вперёд. */
    private data class Upcoming(
        val day: Int,
        val offset: Int,
        val lessons: List<Lesson>,
    )

    private fun upcomingSnapshot(
        upcoming: Upcoming,
        payload: Payload,
        labels: Labels,
        dark: Boolean,
    ): Snapshot {
        val prefix = labels.offsetPrefix(upcoming.offset)
        val rows = buildLessonRows(
            upcoming.lessons,
            -1,
            payload.showRooms,
            labels,
            skipPast = false,
        )
        return Snapshot(
            title = "$prefix · ${labels.dayName(upcoming.day)}",
            compactTitle = "$prefix · ${labels.shortDayName(upcoming.day)}",
            emptyText = "",
            dark = dark,
            dynamicColors = payload.dynamicColors,
            english = payload.english,
            rows = rows,
            compactStyle = payload.compactStyle,
            translucent = payload.translucent,
            previous = null,
        )
    }

    private fun upcomingDay(payload: Payload, fromDay: Int): Upcoming? {
        for (offset in 1..7) {
            val day = ((fromDay - 1 + offset) % 7) + 1
            if (isDayOff(day, payload)) continue
            val lessons = payload.lessonsByDay[day].orEmpty()
            if (lessons.isEmpty()) continue
            return Upcoming(day, offset, lessons)
        }
        return null
    }

    private fun isDayOff(day: Int, payload: Payload): Boolean =
        day == 7 || (payload.saturdayOff && day == 6)

    private fun buildLessonRows(
        lessons: List<Lesson>,
        nowMinutes: Int,
        showRooms: Boolean,
        labels: Labels,
        skipPast: Boolean,
    ): List<Row> {
        val rows = ArrayList<Row>(lessons.size + 1)
        var markedNext = false

        lessons.forEachIndexed { index, lesson ->
            // Узкая полоска перемены — только в полном списке, где прошлые
            // уроки не отфильтрованы (сейчас используется для будущего дня).
            if (!skipPast &&
                index > 0 &&
                nowMinutes >= lessons[index - 1].end &&
                nowMinutes < lesson.start
            ) {
                rows.add(Row("", null, RowStyle.BREAK, null))
            }

            val style = when {
                nowMinutes >= lesson.end -> RowStyle.PAST
                nowMinutes >= lesson.start -> RowStyle.CURRENT
                !markedNext -> {
                    markedNext = true
                    RowStyle.NEXT
                }
                else -> RowStyle.NORMAL
            }

            if (skipPast && style == RowStyle.PAST) return@forEachIndexed

            rows.add(
                Row(
                    labels.lessonName(lesson.subject, lesson.room, showRooms),
                    labels.interval(lesson.startText, lesson.endText),
                    style,
                    lesson.number,
                    if (style == RowStyle.NEXT) labels.nextBadge else null,
                    lesson.startText,
                ),
            )
        }

        return rows
    }

    // ---------------------------------------------------------------------
    // Чтение payload из Flutter
    // ---------------------------------------------------------------------

    fun readPayload(context: Context): Payload? {
        return try {
            val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            // Жёсткая проверка типа и пустоты: после сброса расписания или
            // первого запуска ключа может не быть вовсе.
            val raw = prefs.all[DATA_KEY] as? String
            if (raw.isNullOrBlank()) return null
            val root = JSONObject(raw)
            val daysJson = root.optJSONObject("days") ?: return null
            val placeholderSubject = Labels(
                root.optBoolean("english", false),
            ).placeholderSubject
            val byDay = HashMap<Int, List<Lesson>>()
            for (day in 1..7) {
                val array = daysJson.optJSONArray(day.toString()) ?: continue
                val lessons = ArrayList<Lesson>(array.length())
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val startText = stringOrNull(item.opt("start")) ?: "08:00"
                    val endText = stringOrNull(item.opt("end")) ?: "08:40"
                    // «number» может прийти как null, строкой, пустой строкой
                    // или отсутствовать — уроки вроде РОВ остаются без номера.
                    val number = parseNumberOrNull(item.opt("number"))
                    val room = stringOrNull(item.opt("room"))
                    val subject = stringOrNull(item.opt("subject"))
                        ?: placeholderSubject
                    lessons.add(
                        Lesson(
                            subject = subject,
                            start = minutesOf(startText),
                            end = minutesOf(endText),
                            startText = startText,
                            endText = endText,
                            room = room,
                            number = number,
                        ),
                    )
                }
                lessons.sortBy { it.start }
                byDay[day] = lessons
            }
            Payload(
                lessonsByDay = byDay,
                showRooms = root.optBoolean("showRooms", true),
                saturdayOff = root.optBoolean("saturdayOff", false),
                dark = root.optBoolean("dark", false),
                english = root.optBoolean("english", false),
                dynamicColors = root.optBoolean("dynamicColors", false),
                compactStyle = normalizeCompactStyle(root.optString("compactStyle", "")),
                translucent = root.optBoolean("translucent", true),
                simulatedMinutes = parseTimeOrNull(
                    root.optString("simulatedTime", ""),
                ),
                simulatedWeekday = root.optInt("simulatedWeekday", 0)
                    .takeIf { it in 1..7 },
            )
        } catch (_: Throwable) {
            null
        }
    }

    // ---------------------------------------------------------------------
    // Обновления по расписанию
    // ---------------------------------------------------------------------

    fun nextBoundary(payload: Payload): Long? {
        val now = System.currentTimeMillis()
        var best: Long? = null

        fun consider(time: Long) {
            if (time <= now + 1_500) return
            val current = best
            if (current == null || time < current) best = time
        }

        for (offset in 0..7) {
            val base = Calendar.getInstance()
            base.timeInMillis = now
            base.add(Calendar.DAY_OF_MONTH, offset)

            // Полночь следующего дня: виджет переключается на новый день.
            if (offset > 0) {
                val midnight = Calendar.getInstance()
                midnight.timeInMillis = base.timeInMillis
                midnight.set(Calendar.HOUR_OF_DAY, 0)
                midnight.set(Calendar.MINUTE, 0)
                midnight.set(Calendar.SECOND, 2)
                midnight.set(Calendar.MILLISECOND, 0)
                consider(midnight.timeInMillis)
            }

            val day = dartDayOf(base)
            if (day == 7 || (payload.saturdayOff && day == 6)) continue
            val lessons = payload.lessonsByDay[day] ?: continue

            for (lesson in lessons) {
                for (minutes in intArrayOf(lesson.start, lesson.end)) {
                    val boundary = Calendar.getInstance()
                    boundary.timeInMillis = base.timeInMillis
                    boundary.set(Calendar.HOUR_OF_DAY, minutes / 60)
                    boundary.set(Calendar.MINUTE, minutes % 60)
                    boundary.set(Calendar.SECOND, 0)
                    boundary.set(Calendar.MILLISECOND, 0)
                    consider(boundary.timeInMillis)
                }
            }
        }

        return best
    }

    // ---------------------------------------------------------------------
    // Палитра
    // ---------------------------------------------------------------------

    fun palette(context: Context, snapshot: Snapshot): Palette {
        val dark = snapshot.dark
        if (snapshot.dynamicColors && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val primary = systemColor(
                context,
                if (dark) android.R.color.system_neutral1_50
                else android.R.color.system_neutral1_900,
                if (dark) DARK_TEXT else LIGHT_TEXT,
            )
            val muted = systemColor(
                context,
                if (dark) android.R.color.system_neutral1_300
                else android.R.color.system_neutral1_700,
                if (dark) DARK_MUTED else LIGHT_MUTED,
            )
            val rawAccent = systemColor(
                context,
                if (dark) android.R.color.system_accent1_200
                else android.R.color.system_accent1_600,
                primary,
            )
            // Material You на устройстве выглядит слишком ярко: снижаем
            // насыщенность и слегка затемняем системный акцент, оставляя
            // его в оттенках обоев.
            val accent = calm(rawAccent)
            // Мягкая тонировка акцента: светлый текст в тёмной теме,
            // тёмный — в светлой.
            val onAccent = systemColor(
                context,
                if (dark) android.R.color.system_neutral1_50
                else android.R.color.system_neutral1_900,
                if (dark) DARK_TEXT else LIGHT_TEXT,
            )
            val rawContainer = systemColor(
                context,
                if (dark) android.R.color.system_neutral2_800
                else android.R.color.system_neutral2_50,
                if (dark) DARK_BACKGROUND else LIGHT_BACKGROUND,
            )
            val container = calm(
                rawContainer,
                saturationScale = 0.6f,
                lightnessDelta = -0.04f,
            )
            return Palette(
                primary = primary,
                muted = muted,
                onAccent = onAccent,
                accent = accent,
                // Единый круглый drawable под программную тонировку: так
                // «Непрозрачный» и «Полупрозрачный» гарантированно
                // отличаются, а старый тинт не остаётся от прошлого режима.
                background = R.drawable.widget_background_tintable,
                badgeBackground = if (dark) {
                    R.drawable.widget_badge_dynamic_dark
                } else {
                    R.drawable.widget_badge_dynamic_light
                },
                currentRow = if (dark) {
                    R.drawable.widget_row_current_dynamic_dark
                } else {
                    R.drawable.widget_row_current_dynamic_light
                },
                nextRow = if (dark) {
                    R.drawable.widget_row_next_dynamic_dark
                } else {
                    R.drawable.widget_row_next_dynamic_light
                },
                breakRow = if (dark) {
                    R.drawable.widget_row_break_dark
                } else {
                    R.drawable.widget_row_break_light
                },
                dark = dark,
                backgroundTint = ColorUtils.setAlphaComponent(
                    container,
                    if (snapshot.translucent) 0xB3 else 0xFF,
                ),
                // Сплошную заливку акцентом заменяем на ~18% (46/255):
                // текст остаётся контрастным, а яркой остаётся только
                // вертикальная полоска слева.
                currentRowTint = ColorUtils.setAlphaComponent(accent, 46),
                badgeTint = ColorUtils.setAlphaComponent(accent, 46),
            )
        }

        val primary = if (dark) DARK_TEXT else LIGHT_TEXT
        val muted = if (dark) DARK_MUTED else LIGHT_MUTED
        return Palette(
            primary = primary,
            muted = muted,
            onAccent = if (dark) Color.BLACK else Color.WHITE,
            accent = primary,
            background = when {
                snapshot.translucent && dark ->
                    R.drawable.widget_background_dark_translucent
                snapshot.translucent -> R.drawable.widget_background_light_translucent
                dark -> R.drawable.widget_background_dark
                else -> R.drawable.widget_background_light
            },
            badgeBackground = if (dark) {
                R.drawable.widget_badge_dark
            } else {
                R.drawable.widget_badge_light
            },
            currentRow = if (dark) {
                R.drawable.widget_row_current_dark
            } else {
                R.drawable.widget_row_current_light
            },
            nextRow = if (dark) {
                R.drawable.widget_row_next_dark
            } else {
                R.drawable.widget_row_next_light
            },
            breakRow = if (dark) {
                R.drawable.widget_row_break_dark
            } else {
                R.drawable.widget_row_break_light
            },
            dark = dark,
        )
    }

    // ---------------------------------------------------------------------
    // Помощники
    // ---------------------------------------------------------------------

    /**
     * Приглушает системный цвет обоев: снижает насыщенность и слегка
     * затемняет, чтобы Material You оставался в оттенках обоев, но не резал
     * глаз. Используется для акцента и контейнера виджета.
     */
    private fun calm(
        color: Int,
        saturationScale: Float = 0.55f,
        lightnessDelta: Float = -0.06f,
    ): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[1] = (hsl[1] * saturationScale).coerceIn(0f, 1f)
        hsl[2] = (hsl[2] + lightnessDelta).coerceIn(0f, 1f)
        return ColorUtils.HSLToColor(hsl)
    }

    fun systemDark(context: Context): Boolean {
        val mode = context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    /**
     * Ширина виджета в dp. На Realme UI и некоторых других лаунчерах
     * `OPTION_APPWIDGET_SIZES` и `OPTION_APPWIDGET_MIN_WIDTH` при старте
     * могут возвращать 0, поэтому берём максимум из обоих источников.
     * Если оба нулевые, провайдер сам выбирает вёрстку по умолчанию.
     */
    @Suppress("DEPRECATION")
    fun widgetWidthDp(
        context: Context,
        manager: AppWidgetManager,
        widgetId: Int,
        overrideOptions: android.os.Bundle? = null,
    ): Float {
        return try {
            val density = context.resources.displayMetrics.density
                .coerceAtLeast(1f)
            val options = overrideOptions ?: manager.getAppWidgetOptions(widgetId)
            val minWidth = options
                .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                .toFloat()
            var sizeWidth = 0f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val sizes = options.getParcelableArrayList<SizeF>(
                    AppWidgetManager.OPTION_APPWIDGET_SIZES,
                )
                val widest = sizes?.maxOfOrNull { it.width } ?: 0f
                if (widest > 0f) sizeWidth = widest / density
            }
            maxOf(minWidth, sizeWidth)
        } catch (_: Throwable) {
            0f
        }
    }

    fun dartDayOf(calendar: Calendar): Int {
        val day = calendar.get(Calendar.DAY_OF_WEEK)
        return if (day == Calendar.SUNDAY) 7 else day - 1
    }

    private fun systemColor(context: Context, resId: Int, fallback: Int): Int {
        return try {
            context.getColor(resId)
        } catch (_: Throwable) {
            fallback
        }
    }

    /** Неизвестное или пустое значение стиля трактуем как «Карточка». */
    fun normalizeCompactStyle(value: String?): String {
        return if (value?.trim()?.lowercase() == STYLE_WHEEL) STYLE_WHEEL else STYLE_CARD
    }

    /// «HH:mm» → минуты от полуночи, либо null для пустой/битой строки.
    private fun parseTimeOrNull(value: String): Int? {
        val trimmed = value.trim()
        if (trimmed.isEmpty() || !trimmed.contains(":")) return null
        val parts = trimmed.split(":")
        val hours = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: return null
        val minutes = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: return null
        if (hours !in 0..23 || minutes !in 0..59) return null
        return hours * 60 + minutes
    }

    /** JSON-значение → непустая строка либо null (включая `JSONObject.NULL`). */
    private fun stringOrNull(value: Any?): String? {
        if (value == null || value == JSONObject.NULL) return null
        return value.toString().trim().takeIf { it.isNotEmpty() }
    }

    /** Номер урока: null, пустая строка, 0 и отрицательные → null. */
    private fun parseNumberOrNull(value: Any?): Int? {
        if (value == null || value == JSONObject.NULL) return null
        val number = when (value) {
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull()
            else -> value.toString().trim().toIntOrNull()
        } ?: return null
        return number.takeIf { it > 0 }
    }

    private fun minutesOf(value: String): Int {
        val parts = value.split(":")
        val hours = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 8
        val minutes = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
        return (hours * 60 + minutes).coerceIn(0, 24 * 60)
    }

    private fun withAlpha(color: Int, factor: Float): Int {
        val alpha = (0xFF * factor).toInt().coerceIn(0, 0xFF)
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
    }

    /** Подписи, зависящие от выбранного в приложении языка. */
    class Labels(private val english: Boolean) {
        val today: String get() = if (english) "Today" else "Сегодня"
        val tomorrow: String get() = if (english) "Tomorrow" else "Завтра"
        val afterTomorrow: String get() = if (english) "In 2 days" else "Послезавтра"
        val next: String get() = if (english) "Next" else "Далее"
        val dayOff: String get() = if (english) "Day off" else "Выходной"
        val noLessons: String
            get() = if (english) "No lessons today" else "Сегодня уроков нет"
        val nextBadge: String get() = if (english) "NEXT" else "СЛЕД"
        val endOfDay: String get() = if (english) "End of day" else "Конец дня"
        val placeholderSubject: String
            get() = if (english) "Lesson" else "Предмет"

        fun offsetPrefix(offset: Int): String = when (offset) {
            1 -> tomorrow
            2 -> afterTomorrow
            else -> next
        }

        fun dayName(day: Int): String {
            val index = (day - 1).coerceIn(0, 6)
            return if (english) DAYS_EN[index] else DAYS_RU[index]
        }

        fun shortDayName(day: Int): String {
            val index = (day - 1).coerceIn(0, 6)
            return if (english) SHORT_DAYS_EN[index] else SHORT_DAYS_RU[index]
        }

        fun interval(start: String, end: String): String = "$start–$end"

        fun nextLine(text: String, time: String?): String {
            return if (time == null) "$next · $text" else "$next · $text · $time"
        }

        fun lessonName(subject: String, room: String?, showRooms: Boolean): String {
            if (!showRooms || room.isNullOrBlank()) return subject
            return if (english) "$subject · rm $room" else "$subject · каб. $room"
        }
    }

    private val LIGHT_TEXT = Color.parseColor("#18181B")
    private val LIGHT_MUTED = Color.parseColor("#71717A")
    private val DARK_TEXT = Color.parseColor("#FAFAFA")
    private val DARK_MUTED = Color.parseColor("#A1A1AA")
    private val LIGHT_BACKGROUND = Color.parseColor("#FFFFFF")
    private val DARK_BACKGROUND = Color.parseColor("#18181B")

    private val DAYS_RU = arrayOf(
        "Понедельник",
        "Вторник",
        "Среда",
        "Четверг",
        "Пятница",
        "Суббота",
        "Воскресенье",
    )
    private val DAYS_EN = arrayOf(
        "Monday",
        "Tuesday",
        "Wednesday",
        "Thursday",
        "Friday",
        "Saturday",
        "Sunday",
    )
    private val SHORT_DAYS_RU = arrayOf(
        "Пн",
        "Вт",
        "Ср",
        "Чт",
        "Пт",
        "Сб",
        "Вс",
    )
    private val SHORT_DAYS_EN = arrayOf(
        "Mon",
        "Tue",
        "Wed",
        "Thu",
        "Fri",
        "Sat",
        "Sun",
    )
}
