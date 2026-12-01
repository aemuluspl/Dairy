package com.schooldiary.school_diary

import android.Manifest
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

/**
 * Точка входа Flutter-приложения.
 *
 * Канал `hash/capsule` связывает настройки Hive с нативной «Капсулой»:
 * Flutter присылает включённость и автозапуск, а Kotlin сам планирует
 * будильники границ уроков и обновляет уведомление.
 */
class MainActivity : FlutterActivity() {

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            CHANNEL,
        ).setMethodCallHandler { call, result ->
            when (call.method) {
                "syncCapsule" -> {
                    val enabled = call.argument<Boolean>("enabled") ?: false
                    val autoStart = call.argument<Boolean>("autoStart") ?: true
                    CapsuleCoordinator.sync(this, enabled, autoStart)
                    result.success(null)
                }

                "startCapsule" -> startCapsule(result)
                "stopCapsule" -> {
                    CapsuleCoordinator.stopNow(this)
                    result.success("stopped")
                }

                "capsuleStatus" -> result.success(capsuleStatus())
                else -> result.notImplemented()
            }
        }
    }

    private fun startCapsule(result: MethodChannel.Result) {
        if (!hasNotificationPermission()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQUEST_POST_NOTIFICATIONS,
                )
            }
            result.success("permission")
            return
        }
        try {
            result.success(CapsuleCoordinator.startNow(this))
        } catch (error: Throwable) {
            result.error("capsule_start_failed", error.message, null)
        }
    }

    private fun capsuleStatus(): Map<String, Any> {
        return mapOf(
            "sdkInt" to Build.VERSION.SDK_INT,
            "canPromote" to canPromote(),
            "notificationsAllowed" to hasNotificationPermission(),
        )
    }

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** Android 16: умеет ли система выводить promoted notifications. */
    private fun canPromote(): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        return try {
            getSystemService(NotificationManager::class.java)
                .canPostPromotedNotifications()
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        private const val CHANNEL = "hash/capsule"
        private const val REQUEST_POST_NOTIFICATIONS = 7416
    }
}
