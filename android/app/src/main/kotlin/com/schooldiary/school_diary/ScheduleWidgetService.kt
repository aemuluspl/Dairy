package com.schooldiary.school_diary

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService

/**
 * Коллекция строк виджета. `RemoteViewsService` даёт настоящий `ListView`
 * на домашнем экране: расписание из 7+ уроков прокручивается, а не
 * обрезается по высоте виджета.
 *
 * Прошедшие уроки в снимок не попадают, поэтому список начинается
 * с активного или ближайшего следующего урока без прокрутки.
 */
class ScheduleWidgetService : RemoteViewsService() {

    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val widgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        )
        return ScheduleWidgetFactory(applicationContext, widgetId)
    }
}

/**
 * Фабрика строк. Каждый вызов [getViewAt] защищён от исключений: лучше
 * показать пустую строку, чем уронить виджет.
 */
class ScheduleWidgetFactory(
    private val context: Context,
    private val widgetId: Int,
) : RemoteViewsService.RemoteViewsFactory {

    private var snapshot: ScheduleWidgetData.Snapshot =
        ScheduleWidgetData.snapshot(context)
    private var palette: ScheduleWidgetData.Palette =
        ScheduleWidgetData.palette(context, snapshot)
    private val density = context.resources.displayMetrics.density
        .coerceAtLeast(1f)

    override fun onCreate() {
        reload()
    }

    override fun onDataSetChanged() {
        reload()
    }

    override fun onDestroy() {
        // Ничего не держим: данные читаются из SharedPreferences.
    }

    private fun reload() {
        snapshot = try {
            ScheduleWidgetData.snapshot(context)
        } catch (_: Throwable) {
            ScheduleWidgetData.Snapshot(
                title = context.getString(R.string.widget_title),
                compactTitle = context.getString(R.string.widget_title),
                emptyText = context.getString(R.string.widget_not_loaded),
                dark = ScheduleWidgetData.systemDark(context),
                dynamicColors = false,
                english = false,
                rows = emptyList(),
            )
        }
        palette = ScheduleWidgetData.palette(context, snapshot)
    }

    override fun getCount(): Int = snapshot.fullRows.size

    /**
     * Каждая строка собирается внутри try/catch: любая ошибка маппинга
     * возвращает валидный RemoteViews с текстом «Error», иначе лаунчер
     * показывает системное «Couldn't add widget» на каждом элементе.
     */
    override fun getViewAt(position: Int): RemoteViews {
        return try {
            val rows = snapshot.fullRows
            if (position !in rows.indices) return errorViews()

            val views = RemoteViews(context.packageName, R.layout.schedule_widget_item)
            bind(views, rows[position])
            views
        } catch (e: Exception) {
            errorViews()
        }
    }

    /** Безопасная строка-заглушка для сбойного элемента списка. */
    private fun errorViews(): RemoteViews {
        return try {
            RemoteViews(context.packageName, R.layout.widget_error_item).apply {
                setTextViewText(R.id.error_text, "Error")
            }
        } catch (_: Throwable) {
            // Последний рубеж: даже простая TextView-разметка недоступна.
            RemoteViews(context.packageName, R.layout.widget_error_item)
        }
    }

    private fun bind(views: RemoteViews, row: ScheduleWidgetData.Row) {
        // Material You: вместо сплошной акцентной заливки — ~18% акцента.
        // Альфа задаётся программно и тонирует круглый drawable: alpha
        // внутри layer-list RemoteViews на устройстве не применяется.
        val rowTint = palette.currentRowTint
        if (row.style == ScheduleWidgetData.RowStyle.CURRENT &&
            rowTint != null &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        ) {
            views.setInt(
                R.id.widget_item_root,
                "setBackgroundResource",
                R.drawable.widget_row_tintable,
            )
            views.setColorStateList(
                R.id.widget_item_root,
                "setBackgroundTintList",
                ColorStateList.valueOf(rowTint),
            )
        } else {
            views.setInt(
                R.id.widget_item_root,
                "setBackgroundResource",
                palette.rowBackground(row.style),
            )
        }

        val isBreak = row.style == ScheduleWidgetData.RowStyle.BREAK
        val number = row.number

        views.setViewVisibility(
            R.id.widget_item_name,
            if (isBreak) View.GONE else View.VISIBLE,
        )
        views.setTextViewText(R.id.widget_item_name, row.text)
        views.setTextColor(R.id.widget_item_name, palette.nameColor(row.style))
        // Имя не должно выдавливать бейдж и время: ограничиваем ширину
        // по фактическому размеру виджета, а ellipsize обрежет длинный
        // предмет многоточием.
        views.setInt(
            R.id.widget_item_name,
            "setMaxWidth",
            nameMaxWidthPx(),
        )

        if (isBreak || row.time == null) {
            views.setViewVisibility(R.id.widget_item_time, View.GONE)
        } else {
            views.setViewVisibility(R.id.widget_item_time, View.VISIBLE)
            views.setTextViewText(R.id.widget_item_time, row.time)
            views.setTextColor(R.id.widget_item_time, palette.timeColor(row.style))
        }

        // number приходит из JSON как null у уроков вроде РОВ. Ширина номера
        // фиксированная, поэтому INVISIBLE сохраняет вертикаль названий.
        if (isBreak) {
            views.setViewVisibility(R.id.widget_item_number, View.GONE)
        } else if (number == null) {
            views.setViewVisibility(R.id.widget_item_number, View.INVISIBLE)
        } else {
            views.setViewVisibility(R.id.widget_item_number, View.VISIBLE)
            views.setTextViewText(R.id.widget_item_number, number.toString())
            views.setTextColor(R.id.widget_item_number, palette.timeColor(row.style))
        }

        // Бейдж «NEXT» / «СЛЕД» стоит сразу после названия предмета.
        val badge = row.badgeText
        if (!isBreak && !badge.isNullOrBlank()) {
            views.setViewVisibility(R.id.widget_item_badge, View.VISIBLE)
            views.setTextViewText(R.id.widget_item_badge, badge)
            views.setTextColor(R.id.widget_item_badge, palette.onAccent)
            val badgeTint = palette.badgeTint
            if (badgeTint != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                views.setInt(
                    R.id.widget_item_badge,
                    "setBackgroundResource",
                    R.drawable.widget_badge_tintable,
                )
                views.setColorStateList(
                    R.id.widget_item_badge,
                    "setBackgroundTintList",
                    ColorStateList.valueOf(badgeTint),
                )
            } else {
                views.setInt(
                    R.id.widget_item_badge,
                    "setBackgroundResource",
                    palette.badgeBackground,
                )
            }
        } else {
            views.setViewVisibility(R.id.widget_item_badge, View.GONE)
        }

        // Вертикальная черта как на экране расписания.
        if (isBreak) {
            views.setViewVisibility(R.id.widget_item_stripe, View.GONE)
        } else {
            views.setViewVisibility(R.id.widget_item_stripe, View.VISIBLE)
            views.setInt(
                R.id.widget_item_stripe,
                "setBackgroundColor",
                palette.stripeColor(row.style),
            )
        }

        // Тап по строке открывает приложение; шаблон задаёт провайдер.
        views.setOnClickFillInIntent(R.id.widget_item_root, Intent())
    }

    /**
     * Сколько места остаётся названию после номера, черты, бейджа и времени.
     * Ширина виджета берётся из options; при неизвестном размере — 250dp.
     */
    private fun nameMaxWidthPx(): Int {
        val widthDp = try {
            if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
                0f
            } else {
                ScheduleWidgetData.widgetWidthDp(
                    context,
                    AppWidgetManager.getInstance(context),
                    widgetId,
                )
            }
        } catch (_: Throwable) {
            0f
        }
        val effective = if (widthDp > 0f) widthDp else 250f
        // Отступы строки 18 + номер 16 + черта 11 + бейдж 34 + время 64
        // + промежутки 14.
        val available = (effective - 157f).coerceIn(48f, 240f)
        return (available * density).toInt()
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long = position.toLong()

    override fun hasStableIds(): Boolean = false
}
