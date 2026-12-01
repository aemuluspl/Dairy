import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

/// Мост к нативной «Капсуле» (Live Alerts) на Android.
///
/// Настройки хранятся в Hive (`SettingsRepository`), а Kotlin получает их
/// через `syncCapsule`, чтобы сервис мог работать без запущенного Flutter.
class CapsuleBridge {
  const CapsuleBridge._();

  static const MethodChannel _channel = MethodChannel('hash/capsule');

  static bool get _supported =>
      !kIsWeb && defaultTargetPlatform == TargetPlatform.android;

  /// Сохранить настройки и пересинхронизировать расписание/будильники.
  static Future<void> sync({
    required bool enabled,
    required bool autoStart,
  }) async {
    if (!_supported) return;
    try {
      await _channel.invokeMethod<String>('syncCapsule', <String, dynamic>{
        'enabled': enabled,
        'autoStart': autoStart,
      });
    } on MissingPluginException {
      // Тесты и не-Android сборки: нативного сервиса нет.
    } on PlatformException {
      // Капсула необязательна — сбой не должен ломать настройки.
    }
  }

  /// Ручной запуск для проверки. Возвращает `promoted`, `legacy` или
  /// `permission`, если нужно разрешение на уведомления.
  static Future<String?> start() async {
    if (!_supported) return null;
    try {
      return await _channel.invokeMethod<String>('startCapsule');
    } on MissingPluginException {
      return null;
    } on PlatformException {
      return null;
    }
  }

  static Future<void> stop() async {
    if (!_supported) return;
    try {
      await _channel.invokeMethod<String>('stopCapsule');
    } on MissingPluginException {
      // Ничего останавливать не нужно.
    } on PlatformException {
      // Сервис уже остановлен.
    }
  }
}
