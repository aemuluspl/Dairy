package com.schooldiary.school_diary

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.IBinder

/**
 * «Капсула» (Android 16 Live Updates / promoted notifications).
 *
 * Уведомление публикуется **один раз на смену состояния**: урок → перемена →
 * следующий урок. Секунды рисует системный `Chronometer`, привязанный к
 * времени ближайшего звонка. Никаких ежесекундных `notify()`.
 *
 * Ограничения Realme UI 7 (сохранены с 1.1.10):
 * - обычное (не colorized) уведомление;
 * - без `ProgressStyle`;
 * - `setOngoing(true)`;
 * - extra `android.requestPromotedOngoing = true`;
 * - системный Chronometer с обратным отсчётом.
 */
class CapsuleService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            CapsuleCoordinator.stopService(this)
            stopSelf()
            return START_NOT_STICKY
        }

        // Демо-режим тестовой кнопки: показываем Капсулу даже без урока.
        if (intent?.action == ACTION_DEMO) {
            val plan = CapsuleCoordinator.demoPlan(this)
            CapsuleCoordinator.setRunning(this, true)
            startForegroundCompat(buildNotification(plan))
            CapsuleCoordinator.scheduleDemoStop(this, plan.targetMillis)
            return START_NOT_STICKY
        }

        if (!CapsuleCoordinator.isEnabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        val plan = CapsuleCoordinator.plan(this)
        if (plan == null || !plan.shouldRun) {
            // Последний урок закончился: уведомление убираем и, если включён
            // автозапуск, ставим будильник на следующий учебный день.
            stopSelf()
            CapsuleCoordinator.scheduleNext(this)
            return START_NOT_STICKY
        }

        CapsuleCoordinator.setRunning(this, true)
        startForegroundCompat(buildNotification(plan))
        // Одна публикация на состояние; следующая — по будильнику границы.
        CapsuleCoordinator.scheduleNext(this)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        CapsuleCoordinator.setRunning(this, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(plan: CapsuleCoordinator.Plan): Notification {
        ensureChannel()
        // Страховка от отрицательного Chronometer: если будильник опоздал,
        // показываем 00:00, а не «-01:00».
        val target = maxOf(
            plan.targetMillis,
            System.currentTimeMillis() + 1_000L,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        builder
            .setSmallIcon(R.drawable.ic_capsule_test)
            .setContentTitle(plan.title)
            .setContentText(plan.content)
            .setSubText(plan.subText)
            .setStyle(Notification.BigTextStyle().bigText(plan.bigText))
            .setColor(ACCENT)
            // Без setColorized(true): Realme UI / ColorOS перестают
            // показывать Островок для цветных уведомлений.
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(true)
            // База Chronometer — ближайший звонок, а не момент публикации.
            .setWhen(target)
            .setUsesChronometer(true)
            .setContentIntent(contentIntent())
            .addExtras(promotionExtras())
            .addAction(stopAction())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            builder.setChronometerCountDown(true)
        }
        if (Build.VERSION.SDK_INT >= 36) {
            // Время ближайшего звонка «HH:mm».
            builder.setShortCriticalText(plan.nearBell)
        }
        return builder.build()
    }

    /**
     * Extra `android.requestPromotedOngoing` — то же, что делает
     * `NotificationCompat.Builder.setRequestPromotedOngoing(true)`.
     */
    private fun promotionExtras(): Bundle {
        return Bundle().apply {
            putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
        }
    }

    private fun stopAction(): Notification.Action {
        return Notification.Action.Builder(
            null as android.graphics.drawable.Icon?,
            getString(R.string.capsule_stop),
            stopIntent(),
        ).build()
    }

    private fun contentIntent(): PendingIntent {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(this, MainActivity::class.java)
        launch.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
        )
        return PendingIntent.getActivity(
            this,
            CONTENT_REQUEST,
            launch,
            pendingFlags(),
        )
    }

    private fun stopIntent(): PendingIntent {
        val intent = Intent(this, CapsuleService::class.java)
            .setAction(ACTION_STOP)
        return PendingIntent.getService(
            this,
            STOP_REQUEST,
            intent,
            pendingFlags(),
        )
    }

    private fun pendingFlags(): Int {
        return PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.capsule_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = getString(R.string.capsule_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_REFRESH =
            "com.schooldiary.school_diary.CAPSULE_REFRESH"
        const val ACTION_DEMO =
            "com.schooldiary.school_diary.CAPSULE_DEMO"
        const val ACTION_STOP =
            "com.schooldiary.school_diary.CAPSULE_STOP"

        private const val CHANNEL_ID = "diary_capsule"
        private const val NOTIFICATION_ID = 7413
        private const val CONTENT_REQUEST = 7414
        private const val STOP_REQUEST = 7415

        private const val EXTRA_REQUEST_PROMOTED_ONGOING =
            "android.requestPromotedOngoing"

        private val ACCENT = Color.parseColor("#5B5BD6")
    }
}

/** Будильник границ уроков: обновляет Капсулу или останавливает её. */
class CapsuleAlarmReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: android.content.Context, intent: Intent) {
        CapsuleCoordinator.sync(
            context,
            CapsuleCoordinator.isEnabled(context),
            CapsuleCoordinator.isAutoStart(context),
        )
    }
}
