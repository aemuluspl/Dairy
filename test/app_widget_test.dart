import 'dart:async';
import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:hive_flutter/hive_flutter.dart';
import 'package:provider/provider.dart';
import 'package:school_diary/app.dart';
import 'package:school_diary/core/i18n/app_strings.dart';
import 'package:school_diary/core/utils/school_day.dart';
import 'package:school_diary/data/models/lesson.dart';
import 'package:school_diary/data/repositories/backup_repository.dart';
import 'package:school_diary/data/repositories/schedule_repository.dart';
import 'package:school_diary/data/repositories/settings_repository.dart';
import 'package:school_diary/data/repositories/task_repository.dart';
import 'package:school_diary/features/schedule/schedule_screen.dart';
import 'package:school_diary/features/settings/settings_common.dart';
import 'package:school_diary/features/settings/settings_screen.dart';
import 'package:school_diary/features/tasks/task_card.dart';
import 'package:school_diary/features/tasks/task_detail_screen.dart';
import 'package:school_diary/state/app_state.dart';
import 'package:school_diary/widgets/pill_nav_bar.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  late Directory tempDir;
  late AppState state;

  setUpAll(() async {
    tempDir = await Directory.systemTemp.createTemp('school_diary_test_');
    Hive.init(tempDir.path);

    final taskRepository = TaskRepository();
    final scheduleRepository = ScheduleRepository();
    final settingsRepository = SettingsRepository();
    final backupRepository = BackupRepository();
    await Future.wait<void>(<Future<void>>[
      taskRepository.init(),
      scheduleRepository.init(),
      settingsRepository.init(),
      backupRepository.init(),
    ]);

    state = AppState(
      taskRepository: taskRepository,
      scheduleRepository: scheduleRepository,
      settingsRepository: settingsRepository,
      backupRepository: backupRepository,
    );
    await state.load();

    // Zero-seed: приложение стартует с пустым расписанием. Для сценариев
    // ниже засеваем понедельник вручную — как это сделал бы пользователь.
    await state.saveScheduleDay(DateTime.monday, const <Lesson>[
      Lesson(subject: 'Алгебра', start: '08:00', end: '08:40', room: '204'),
      Lesson(subject: 'Физика', start: '08:50', end: '09:30', room: '310'),
    ]);
  });

  testWidgets('полный сценарий: вброс, задачи, календарь, детали', (
    WidgetTester tester,
  ) async {
    tester.view.physicalSize = const Size(1290, 2790);
    tester.view.devicePixelRatio = 3;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(
      ChangeNotifierProvider<AppState>.value(
        value: state,
        child: const SchoolDiaryApp(),
      ),
    );
    await tester.pumpAndSettle();

    // Стартовый экран — New.
    expect(find.text('New'), findsWidgets);
    expect(find.text('Распределить'), findsOneWidget);

    // Две задачи в одном вбросе.
    await tester.enterText(
      find.byType(TextField),
      '#алгебра упр 15 #физика параграф 5',
    );
    await tester.pumpAndSettle();

    expect(find.textContaining('Распределить · 2'), findsOneWidget);
    await tester.tap(find.textContaining('Распределить · 2'));
    await tester.pump();

    // Hive пишет на диск настоящими Future — даём им завершиться вне
    // фейкового времени теста, иначе спиннер крутится бесконечно.
    await tester.runAsync(() async {
      final deadline = DateTime.now().add(const Duration(seconds: 10));
      while (state.tasks.length < 2 && DateTime.now().isBefore(deadline)) {
        await Future<void>.delayed(const Duration(milliseconds: 20));
      }
    });
    await tester.pump(const Duration(milliseconds: 1500));
    await tester.pumpAndSettle();

    expect(state.tasks, hasLength(2));

    // Переключаемся на «Задачи» через нижнюю навигацию.
    await tester.tap(
      find.descendant(
        of: find.byType(PillNavBar),
        matching: find.text('Tasks'),
      ),
    );
    await tester.pumpAndSettle();

    final algebraCard = find.ancestor(
      of: find.text('Алгебра'),
      matching: find.byType(TaskCard),
    );
    expect(algebraCard, findsOneWidget);

    // Тап по карточке открывает календарь.
    await tester.tap(algebraCard);
    await tester.pumpAndSettle();
    expect(find.text('Дата сдачи'), findsOneWidget);
    await tester.tap(find.text('Отмена'));
    await tester.pumpAndSettle();

    // Долгое нажатие открывает экран деталей.
    await tester.longPress(algebraCard);
    await tester.pumpAndSettle();
    expect(find.byType(TaskDetailScreen), findsOneWidget);
    expect(find.text('ДОМАШНЕЕ ЗАДАНИЕ'), findsOneWidget);
    expect(find.text('Изменить дату'), findsOneWidget);

    await tester.tap(find.byIcon(Icons.close_rounded));
    await tester.pumpAndSettle();
    expect(find.byType(TaskDetailScreen), findsNothing);

    // Расписание и база открываются без ошибок.
    await tester.tap(
      find.descendant(
        of: find.byType(PillNavBar),
        matching: find.text('Schedule'),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.textContaining('урок'), findsWidgets);
    expect(find.text('Понедельник'), findsOneWidget);

    // Суббота ниже по списку — прокручиваем.
    await tester.drag(find.text('Понедельник'), const Offset(0, -1200));
    await tester.pumpAndSettle();
    expect(find.text('Суббота'), findsOneWidget);

    await tester.tap(
      find.descendant(
        of: find.byType(PillNavBar),
        matching: find.text('Settings'),
      ),
    );
    await tester.pumpAndSettle();

    // Оформление — отдельный экран: тема, язык и навигация.
    await tester.tap(find.text('Оформление'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Тема'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Тёмная'));
    await tester.pumpAndSettle();
    expect(state.themeMode, ThemeMode.dark);
    await tester.tap(find.byIcon(Icons.arrow_back_rounded));
    await tester.pumpAndSettle();

    // Данные приложения — отдельный экран, карточка ниже по списку.
    final dataCard = find.text('Данные приложения');
    for (var attempt = 0; attempt < 6; attempt++) {
      if (dataCard.evaluate().isNotEmpty) break;
      await tester.drag(find.byType(SettingsScreen), const Offset(0, -220));
      await tester.pumpAndSettle();
    }
    await tester.tap(dataCard);
    await tester.pumpAndSettle();
    expect(find.text('Резервная копия'), findsOneWidget);
    expect(find.text('Журнал'), findsOneWidget);

    // Даём снекбарам исчезнуть, чтобы не осталось таймеров.
    await tester.pump(const Duration(seconds: 3));
    await tester.pumpAndSettle();
  });

  testWidgets('языковые режимы переключают подписи', (
    WidgetTester tester,
  ) async {
    tester.view.physicalSize = const Size(1290, 2790);
    tester.view.devicePixelRatio = 3;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(
      ChangeNotifierProvider<AppState>.value(
        value: state,
        child: const SchoolDiaryApp(),
      ),
    );
    await tester.pumpAndSettle();

    await tester.tap(
      find.descendant(
        of: find.byType(PillNavBar),
        matching: find.text('Settings'),
      ),
    );
    await tester.pumpAndSettle();

    // Оформление открывает отдельный экран, где живёт выбор языка.
    await tester.tap(find.text('Оформление'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Язык'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('English'));
    await tester.pumpAndSettle();
    expect(state.language, AppLanguage.english);
    expect(find.text('Appearance'), findsWidgets);

    // Смешанный режим: вкладки английские, содержимое русское.
    await tester.tap(find.text('Mixed'));
    await tester.pumpAndSettle();
    expect(state.language, AppLanguage.mixed);

    await tester.tap(find.byIcon(Icons.arrow_back_rounded));
    await tester.pumpAndSettle();
    expect(find.text('ОФОРМЛЕНИЕ'), findsOneWidget);
    expect(find.text('ШКОЛА'), findsOneWidget);
    expect(find.text('Settings'), findsOneWidget);

    // «Данные приложения» ниже: прокручиваем корень настроек.
    final dataCard = find.text('Данные приложения');
    for (var attempt = 0; attempt < 6; attempt++) {
      if (dataCard.evaluate().isNotEmpty) break;
      await tester.drag(find.byType(SettingsScreen), const Offset(0, -220));
      await tester.pumpAndSettle();
    }
    expect(dataCard, findsOneWidget);

    await tester.pump(const Duration(seconds: 3));
    await tester.pumpAndSettle();
  });

  testWidgets('Material You и фон виджета живут в настройках виджета', (
    WidgetTester tester,
  ) async {
    tester.view.physicalSize = const Size(1290, 2790);
    tester.view.devicePixelRatio = 3;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(
      ChangeNotifierProvider<AppState>.value(
        value: state,
        child: const SchoolDiaryApp(),
      ),
    );
    await tester.pumpAndSettle();

    await tester.tap(
      find.descendant(
        of: find.byType(PillNavBar),
        matching: find.text('Settings'),
      ),
    );
    await tester.pumpAndSettle();

    final widgetCard = find.text('Настройки виджета');
    for (var attempt = 0; attempt < 4; attempt++) {
      if (widgetCard.evaluate().isNotEmpty) break;
      await tester.drag(find.byType(SettingsScreen), const Offset(0, -220));
      await tester.pumpAndSettle();
    }
    await tester.tap(widgetCard);
    await tester.pumpAndSettle();

    final dynamicRow = find.widgetWithText(
      SettingsSwitchRow,
      'Динамические цвета (Material You)',
    );
    expect(dynamicRow, findsOneWidget);
    expect(state.dynamicColors, isFalse);

    await tester.tap(
      find.descendant(of: dynamicRow, matching: find.byType(Switch)),
    );
    await tester.pumpAndSettle();

    expect(state.dynamicColors, isTrue);
    expect(state.settingsRepository.loadDynamicColors(), isTrue);

    await tester.tap(
      find.descendant(of: dynamicRow, matching: find.byType(Switch)),
    );
    await tester.pumpAndSettle();

    expect(state.dynamicColors, isFalse);
    expect(state.settingsRepository.loadDynamicColors(), isFalse);

    // Полупрозрачный фон включён по умолчанию, переключается на непрозрачный.
    expect(find.text('Полупрозрачный'), findsOneWidget);
    expect(state.widgetTranslucent, isTrue);
    await tester.tap(find.text('Фон виджета'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Непрозрачный'));
    await tester.pumpAndSettle();
    expect(state.widgetTranslucent, isFalse);
    expect(state.settingsRepository.loadWidgetTranslucent(), isFalse);

    await tester.pump(const Duration(seconds: 3));
    await tester.pumpAndSettle();
  });

  testWidgets('стиль компактного виджета сохраняется в настройках', (
    WidgetTester tester,
  ) async {
    tester.view.physicalSize = const Size(1290, 2790);
    tester.view.devicePixelRatio = 3;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(
      ChangeNotifierProvider<AppState>.value(
        value: state,
        child: const SchoolDiaryApp(),
      ),
    );
    await tester.pumpAndSettle();

    await tester.tap(
      find.descendant(
        of: find.byType(PillNavBar),
        matching: find.text('Settings'),
      ),
    );
    await tester.pumpAndSettle();

    final widgetCard = find.text('Настройки виджета');
    for (var attempt = 0; attempt < 4; attempt++) {
      if (widgetCard.evaluate().isNotEmpty) break;
      await tester.drag(find.byType(SettingsScreen), const Offset(0, -220));
      await tester.pumpAndSettle();
    }
    await tester.tap(widgetCard);
    await tester.pumpAndSettle();

    expect(find.text('Стиль компактного виджета'), findsOneWidget);
    expect(state.compactStyle, 'card');

    await tester.tap(find.text('Стиль компактного виджета'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Барабан'));
    await tester.pumpAndSettle();

    expect(state.compactStyle, 'wheel');
    expect(state.settingsRepository.loadCompactStyle(), 'wheel');

    await tester.tap(find.text('Карточка'));
    await tester.pumpAndSettle();

    expect(state.compactStyle, 'card');
    expect(state.settingsRepository.loadCompactStyle(), 'card');

    await tester.pump(const Duration(seconds: 3));
    await tester.pumpAndSettle();
  });

  testWidgets('редактор расписания добавляет и удаляет урок', (
    WidgetTester tester,
  ) async {
    tester.view.physicalSize = const Size(1290, 2790);
    tester.view.devicePixelRatio = 3;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(
      ChangeNotifierProvider<AppState>.value(
        value: state,
        child: const SchoolDiaryApp(),
      ),
    );
    await tester.pumpAndSettle();

    await tester.tap(
      find.descendant(
        of: find.byType(PillNavBar),
        matching: find.text('Schedule'),
      ),
    );
    await tester.pumpAndSettle();

    await tester.tap(
      find.descendant(
        of: find.byType(ScheduleScreen),
        matching: find.byIcon(Icons.edit_rounded),
      ),
    );
    await tester.pumpAndSettle();

    // Подписи зависят от текущего языкового режима.
    String label(String ru, String en) => state.strings.isEnglish ? en : ru;

    expect(find.text(label('Редактировать', 'Edit')), findsOneWidget);
    expect(find.text(label('Добавить урок', 'Add lesson')), findsOneWidget);

    final mondayBefore = state.lessonsFor(DateTime.monday).length;

    await tester.tap(find.text(label('Добавить урок', 'Add lesson')));
    await tester.pumpAndSettle();

    await tester.enterText(find.byType(TextField).first, 'Тестовый предмет');
    await tester.enterText(find.byType(TextField).at(1), '999');
    await tester.tap(find.text(label('Сохранить', 'Save')));
    await tester.pump();

    await tester.runAsync(() async {
      final deadline = DateTime.now().add(const Duration(seconds: 10));
      while (state.lessonsFor(DateTime.monday).length == mondayBefore &&
          DateTime.now().isBefore(deadline)) {
        await Future<void>.delayed(const Duration(milliseconds: 20));
      }
      // Даём Hive дописать и notifyListeners сработать.
      await Future<void>.delayed(const Duration(milliseconds: 1500));
    });
    await tester.pumpAndSettle();

    expect(state.lessonsFor(DateTime.monday).length, mondayBefore + 1);
    expect(
      state.lessonsFor(DateTime.monday).last.subject,
      'Тестовый предмет',
    );

    // Новый урок в конце списка — прокручиваем к нему.
    final listCenter = tester.getCenter(find.byType(ReorderableListView));
    for (var attempt = 0; attempt < 6; attempt++) {
      if (find.text('Тестовый предмет').evaluate().isNotEmpty) break;
      await tester.dragFrom(listCenter, const Offset(0, -220));
      await tester.pumpAndSettle();
    }

    // Удаляем добавленный урок через диалог.
    await tester.tap(find.text('Тестовый предмет'));
    await tester.pumpAndSettle();
    await tester.tap(find.text(label('Удалить', 'Delete')));
    await tester.pump();

    await tester.runAsync(() async {
      final deadline = DateTime.now().add(const Duration(seconds: 10));
      while (state.lessonsFor(DateTime.monday).length != mondayBefore &&
          DateTime.now().isBefore(deadline)) {
        await Future<void>.delayed(const Duration(milliseconds: 20));
      }
      await Future<void>.delayed(const Duration(milliseconds: 1500));
    });
    await tester.pumpAndSettle();

    expect(state.lessonsFor(DateTime.monday).length, mondayBefore);

    await tester.tap(find.byIcon(Icons.check_rounded));
    await tester.pumpAndSettle();
    expect(find.text(label('Расписание', 'Schedule')), findsOneWidget);
  });

  testWidgets('симуляция дня недели меняет день виджета и расписания', (
    WidgetTester tester,
  ) async {
    tester.view.physicalSize = const Size(1290, 2790);
    tester.view.devicePixelRatio = 3;
    addTearDown(tester.view.reset);

    await tester.pumpWidget(
      ChangeNotifierProvider<AppState>.value(
        value: state,
        child: const SchoolDiaryApp(),
      ),
    );
    await tester.pumpAndSettle();

    await tester.tap(
      find.descendant(
        of: find.byType(PillNavBar),
        matching: find.text('Settings'),
      ),
    );
    await tester.pumpAndSettle();

    // «Настройки виджета» — карточка прямо в корне Settings.
    final widgetCard = find.text('Настройки виджета');
    for (var attempt = 0; attempt < 4; attempt++) {
      if (widgetCard.evaluate().isNotEmpty) break;
      await tester.drag(find.byType(SettingsScreen), const Offset(0, -220));
      await tester.pumpAndSettle();
    }
    await tester.tap(widgetCard);
    await tester.pumpAndSettle();

    expect(find.text('Симуляция дня'), findsOneWidget);

    await tester.tap(find.byType(DropdownButton<int>));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Среда').last);
    await tester.pumpAndSettle();

    expect(state.widgetSimulatedWeekday, DateTime.wednesday);
    expect(state.nowForDisplay.weekday, DateTime.wednesday);

    // Возврат к системному дню.
    await tester.tap(find.byType(DropdownButton<int>));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Системный день').last);
    await tester.pumpAndSettle();
    expect(state.widgetSimulatedWeekday, isNull);

    await tester.pump(const Duration(seconds: 3));
    await tester.pumpAndSettle();
  });

  testWidgets('глобальная симуляция времени управляет активным днём', (
    WidgetTester tester,
  ) async {
    // Hive и плагин виджета пишут настоящими Future — выполняем настройки
    // вне фейкового времени testWidgets.
    // Сеттеры меняют состояние синхронно, а запись Hive продолжается в фоне.
    // Не ждём её: в общем прогоне предыдущие UI-тесты могут держать lock
    // Hive, и ожидание внутри runAsync приводит к взаимной блокировке.
    unawaited(state.setWidgetSimulatedWeekday(DateTime.monday));
    unawaited(state.setWidgetSimulatedTime('23:00'));
    await tester.pump();

    expect(state.nowForDisplay.weekday, DateTime.monday);
    expect(state.nowForDisplay.hour, 23);
    expect(state.nowForDisplay.minute, 0);

    final marks = resolveDayMarks(
      state.nowForDisplay,
      state.schedule,
      saturdayOff: state.saturdayOff,
    );
    expect(marks.today, isNull);
    expect(marks.active, DateTime.tuesday);

    // Время внутри урока: тот же единый источник, что и у виджета.
    unawaited(state.setWidgetSimulatedTime('08:10'));
    await tester.pump();
    final live = resolveLiveStatus(
      state.nowForDisplay,
      state.schedule,
      saturdayOff: state.saturdayOff,
    );
    expect(live.kind, LiveStatusKind.inLesson);
    expect(live.lesson?.subject, 'Алгебра');

    unawaited(state.setWidgetSimulatedTime(null));
    unawaited(state.setWidgetSimulatedWeekday(null));
    await tester.pump();
  });

  testWidgets('сброс расписания очищает уроки, звонки и алиасы', (
    WidgetTester tester,
  ) async {
    tester.view.physicalSize = const Size(1290, 2790);
    tester.view.devicePixelRatio = 3;
    addTearDown(tester.view.reset);

    expect(state.lessonsFor(DateTime.monday), isNotEmpty);

    await tester.pumpWidget(
      ChangeNotifierProvider<AppState>.value(
        value: state,
        child: const SchoolDiaryApp(),
      ),
    );
    await tester.pumpAndSettle();

    await tester.tap(
      find.descendant(
        of: find.byType(PillNavBar),
        matching: find.text('Settings'),
      ),
    );
    await tester.pumpAndSettle();

    final dataCard = find.text('Данные приложения');
    for (var attempt = 0; attempt < 6; attempt++) {
      if (dataCard.evaluate().isNotEmpty) break;
      await tester.drag(find.byType(SettingsScreen), const Offset(0, -220));
      await tester.pumpAndSettle();
    }
    await tester.tap(dataCard);
    await tester.pumpAndSettle();

    await tester.tap(find.text('Сбросить расписание'));
    await tester.pumpAndSettle();

    expect(find.text('Удалить расписание?'), findsOneWidget);
    await tester.tap(find.text('Удалить'));
    await tester.pumpAndSettle();

    expect(state.lessonsFor(DateTime.monday), isEmpty);
    expect(state.schedule.values.every((day) => day.isEmpty), isTrue);
    expect(state.customAliases, isEmpty);

    // Пустое состояние Schedule: кнопка должна быть над прозрачным навбаром,
    // а не под ним.
    await tester.tap(find.byIcon(Icons.arrow_back_rounded));
    await tester.pumpAndSettle();
    await tester.tap(
      find.descendant(
        of: find.byType(PillNavBar),
        matching: find.text('Schedule'),
      ),
    );
    await tester.pumpAndSettle();

    final addButton = find.widgetWithText(FilledButton, 'Добавить урок');
    expect(addButton, findsOneWidget);
    final buttonRect = tester.getRect(addButton);
    final navRect = tester.getRect(find.byType(PillNavBar));
    expect(buttonRect.bottom, lessThanOrEqualTo(navRect.top));

    await tester.pump(const Duration(seconds: 3));
    await tester.pumpAndSettle();
  });
}
