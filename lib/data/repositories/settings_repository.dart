import 'package:flutter/material.dart';
import 'package:hive_flutter/hive_flutter.dart';

import '../../core/i18n/app_strings.dart';
import '../models/holiday.dart';
import '../models/nav_bar_style.dart';

class SettingsRepository {
  static const String boxName = 'settings';
  static const String _themeKey = 'themeMode';
  static const String _languageKey = 'language';
  static const String _showRoomsKey = 'showRooms';
  static const String _navBarStyleKey = 'navBarStyle';
  static const String _dynamicColorsKey = 'dynamicColors';
  static const String _compactStyleKey = 'compactStyle';
  static const String _widgetTranslucentKey = 'widgetTranslucent';
  static const String _capsuleEnabledKey = 'capsuleEnabled';
  static const String _capsuleAutoStartKey = 'capsuleAutoStart';
  static const String _widgetSimulatedTimeKey = 'widgetSimulatedTime';
  static const String _widgetSimulatedWeekdayKey = 'widgetSimulatedWeekday';
  static const String _holidaysKey = 'holidays';
  static const String _saturdayOffKey = 'saturdayOff';
  static const String _latestVersionKey = 'latestVersion';
  static const String _updateUrlKey = 'updateUrl';
  static const String _lastUpdateCheckKey = 'lastUpdateCheck';

  late final Box<dynamic> _box;

  Future<void> init() async {
    _box = await Hive.openBox<dynamic>(boxName);
  }

  ThemeMode loadThemeMode() {
    switch (_box.get(_themeKey)) {
      case 'light':
        return ThemeMode.light;
      case 'dark':
        return ThemeMode.dark;
      default:
        return ThemeMode.system;
    }
  }

  Future<void> saveThemeMode(ThemeMode mode) => _box.put(_themeKey, mode.name);

  AppLanguage loadLanguage() => AppLanguage.fromId(_box.get(_languageKey));

  Future<void> saveLanguage(AppLanguage language) =>
      _box.put(_languageKey, language.id);

  bool loadShowRooms() => _box.get(_showRoomsKey) as bool? ?? true;

  Future<void> saveShowRooms(bool value) => _box.put(_showRoomsKey, value);

  /// Динамические цвета Material You для нативного виджета (Android 12+).
  bool loadDynamicColors() => _box.get(_dynamicColorsKey) as bool? ?? false;

  Future<void> saveDynamicColors(bool value) =>
      _box.put(_dynamicColorsKey, value);

  /// Стиль компактного виджета: `card` («Карточка») или `wheel` («Барабан»).
  String loadCompactStyle() {
    final value = _box.get(_compactStyleKey);
    return value == 'wheel' ? 'wheel' : 'card';
  }

  Future<void> saveCompactStyle(String value) =>
      _box.put(_compactStyleKey, value == 'wheel' ? 'wheel' : 'card');

  /// Полупрозрачный фон нативного виджета (по умолчанию включён).
  bool loadWidgetTranslucent() =>
      _box.get(_widgetTranslucentKey) as bool? ?? true;

  Future<void> saveWidgetTranslucent(bool value) =>
      _box.put(_widgetTranslucentKey, value);

  /// «Капсула» (Live Alerts): главный тумблер и автозапуск в учебные дни.
  bool loadCapsuleEnabled() => _box.get(_capsuleEnabledKey) as bool? ?? false;

  Future<void> saveCapsuleEnabled(bool value) =>
      _box.put(_capsuleEnabledKey, value);

  bool loadCapsuleAutoStart() =>
      _box.get(_capsuleAutoStartKey) as bool? ?? true;

  Future<void> saveCapsuleAutoStart(bool value) =>
      _box.put(_capsuleAutoStartKey, value);

  NavBarStyle loadNavBarStyle() =>
      NavBarStyle.fromId(_box.get(_navBarStyleKey));

  Future<void> saveNavBarStyle(NavBarStyle style) =>
      _box.put(_navBarStyleKey, style.name);

  /// Ручное время для отладки нативного виджета: «HH:mm» или `null`.
  String? loadWidgetSimulatedTime() {
    final value = _box.get(_widgetSimulatedTimeKey);
    return value is String && value.isNotEmpty ? value : null;
  }

  Future<void> saveWidgetSimulatedTime(String? value) async {
    if (value == null) {
      await _box.delete(_widgetSimulatedTimeKey);
      return;
    }
    await _box.put(_widgetSimulatedTimeKey, value);
  }

  /// Отладочный день недели нативного виджета: 1–7 или `null`.
  int? loadWidgetSimulatedWeekday() {
    final value = _box.get(_widgetSimulatedWeekdayKey);
    if (value is int && value >= DateTime.monday && value <= DateTime.sunday) {
      return value;
    }
    return null;
  }

  Future<void> saveWidgetSimulatedWeekday(int? value) async {
    if (value == null) {
      await _box.delete(_widgetSimulatedWeekdayKey);
      return;
    }
    await _box.put(_widgetSimulatedWeekdayKey, value);
  }

  bool loadSaturdayOff() => _box.get(_saturdayOffKey) as bool? ?? false;

  Future<void> saveSaturdayOff(bool value) => _box.put(_saturdayOffKey, value);

  List<HolidayPeriod> loadHolidays() {
    final raw = _box.get(_holidaysKey);
    if (raw is! List) return <HolidayPeriod>[];
    final result = <HolidayPeriod>[];
    for (final item in raw) {
      final period = HolidayPeriod.fromMap(item);
      if (period != null) result.add(period);
    }
    result.sort((a, b) => a.start.compareTo(b.start));
    return result;
  }

  Future<void> saveHolidays(List<HolidayPeriod> holidays) => _box.put(
        _holidaysKey,
        holidays.map((period) => period.toMap()).toList(growable: false),
      );

  String? loadLatestVersion() {
    final value = _box.get(_latestVersionKey);
    return value is String && value.isNotEmpty ? value : null;
  }

  String? loadUpdateUrl() {
    final value = _box.get(_updateUrlKey);
    return value is String && value.isNotEmpty ? value : null;
  }

  DateTime? loadLastUpdateCheck() {
    final value = _box.get(_lastUpdateCheckKey);
    if (value is String) return DateTime.tryParse(value);
    return null;
  }

  Future<void> saveUpdateCache({
    required String latestVersion,
    required String url,
    required DateTime checkedAt,
  }) async {
    await _box.put(_latestVersionKey, latestVersion);
    await _box.put(_updateUrlKey, url);
    await _box.put(_lastUpdateCheckKey, checkedAt.toIso8601String());
  }
}
