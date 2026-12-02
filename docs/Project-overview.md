# Diary — обзор проекта

Описание того, что представляет собой приложение на текущий момент: стек, данные, логика, UI, нативные компоненты, тесты и состояние веток.

Снимок кодовой базы:

| Параметр | Значение |
|---|---|
| Рабочая ветка | `main` |
| HEAD | `main` (актуальный) |
| Версия | `1.4.1+20` |
| Стабильная ветка | `main` |
| Dart-файлов в `lib/` | 61 |
| Строк в `lib/` | ~11 200 |
| Файлов тестов | 9, ~1 900 строк, 81 сценарий |
| Стек | Flutter 3.47.9, Dart 3.6+, Hive, Provider, Kotlin |

---

## 1. Что делает приложение

Diary — школьный дневник и менеджер домашних заданий для Android.

Основной сценарий: пользователь вводит одну строку вида

```
#алг параграф 12 №3-5 завтра #лит стих Пушкина к понедельнику
```

и получает две задачи с предметами и сроками. Приложение само разбирает хэштеги, разрешает предметы по словарю и расписанию и считает дедлайн.

Кроме задач есть расписание на шесть учебных дней (Пн–Сб), редактор уроков и звонков, импорт/экспорт расписания, сводка ДЗ в один тап, проверка обновлений и нативный виджет на домашнем экране Android.

Инварианты, зафиксированные в коде:

- база на старте пустая — демо-задач и обучающих экранов нет;
- расписание используется как источник алиасов предметов и как основа для расчёта дедлайнов;
- все данные хранятся локально, сеть нужна только для запроса GitHub Releases.

---

## 2. Стек и зависимости

`pubspec.yaml`:

| Пакет | Версия | Назначение |
|---|---|---|
| `hive` | ^2.2.3 | локальная база |
| `hive_flutter` | ^1.1.0 | инициализация Hive во Flutter |
| `provider` | ^6.1.2 | доступ к `AppState` |
| `home_widget` | ^0.10.0 | передача данных нативному виджету |
| `http` | ^1.6.0 | GitHub Releases API |
| `url_launcher` | ^6.3.3 | открытие ссылок |
| `uuid` | ^4.5.1 | идентификаторы задач |
| `cupertino_icons` | ^1.0.8 | иконки |
| `flutter_lints` | ^4.0.0 | правила анализатора |

Ограничения SDK: `>=3.6.0 <4.0.0`. Android: `compileSdk 36`, `minSdk = flutter.minSdkVersion`, Kotlin, Gradle.

Шрифт Nunito (400, 500, 600, 700, 800) лежит в `assets/fonts` и подключён через `pubspec.yaml`.

Локализация сделана вручную: класс `Strings` в `lib/core/i18n/app_strings.dart` хранит пары «русская строка / английская строка». Генерации через ARB и `flutter gen-l10n` нет.

---

## 3. Структура каталогов

```
lib/
├── main.dart              инициализация Flutter, Hive, репозиториев, AppState
├── app.dart               MaterialApp, темы, локализация, Provider
├── core/
│   ├── app_info.dart      версия, URL релизов
│   ├── diagnostics/       AppLog — журнал ошибок
│   ├── i18n/              Strings, AppLanguage
│   ├── theme/             AppPalette, AppRadii, AppTheme
│   └── utils/             date_text, plural, school_day, subject_icons, max_width_box
├── data/
│   ├── models/            Task, Lesson, Bell, Holiday, NavBarStyle
│   ├── repositories/      Task, Schedule, Settings, Backup
│   └── seed/              default_aliases, default_schedule
├── domain/
│   ├── homework_parser.dart
│   ├── school_calendar.dart
│   ├── subject_aliases.dart
│   └── subject_resolver.dart
├── services/
│   ├── schedule_transfer_service.dart
│   ├── home_widget_service.dart
│   ├── update_service.dart
│   └── export_service.dart
├── state/app_state.dart
├── features/
│   ├── inbox/             ввод домашки
│   ├── tasks/             список, карточка, детали, выбор дедлайна
│   ├── schedule/          просмотр и редактор расписания
│   ├── settings/          корень и подэкраны настроек
│   ├── shell/             нижняя навигация
│   ├── logs/              журнал ошибок
│   └── capsule/           карточка эксперимента «Капля»
└── widgets/               PillNavBar, TaskCard-компоненты, SettingsCard, TimeWheelPicker и др.
```

`main.dart` включает режим edge-to-edge, подписывается на `FlutterError.onError` и `PlatformDispatcher.instance.onError` (оба пишут в `AppLog`), инициализирует Hive и четыре репозитория, создаёт `AppState` и вызывает `load()`.

`app.dart` держит `ChangeNotifierProvider<AppState>`, выбирает `ThemeMode`, собирает `ThemeData` из `AppTheme.light()` / `AppTheme.dark()` и передаёт `Strings` вниз по дереву.

---

## 4. Данные

### 4.1 Hive без адаптеров

Hive используется в «сыром» режиме: модели не аннотированы `@HiveType`, каждая умеет `toMap()` и `fromMap()` вручную.

| Бокс | Ключ | Значение |
|---|---|---|
| `tasks` | UUID задачи | `Task.toMap()` |
| `schedule` | номер дня (1–7) | список `Lesson.toMap()` |
| `aliases` | название предмета | список строк-синонимов |
| `bells` | номер дня | список `Bell.toMap()` |
| `settings` | строковый ключ | примитивы и списки |
| `diary_backups` | `latest`, `previous` | JSON-снимок всех задач |

Репозитории тонкие:

- `TaskRepository` — `loadAll`, `save`, `saveAll`, `delete`.
- `ScheduleRepository` — загрузка и сохранение дней, алиасов, звонков; отсутствующие дни заполняются пустыми списками.
- `SettingsRepository` — чтение и запись темы, языка, кабинетов, стиля навбара, каникул, выходной субботы, симуляции виджета, данных об обновлении.
- `BackupRepository` — две копии задач (последняя и предыдущая) после каждого изменения; восстановление из Settings → «Данные».

### 4.2 Модели

`Task` содержит `id`, `subject`, `description`, `deadline`, `createdAt`, `isCompleted`, `completedAt`, `metadata`. `metadata` — зарезервированное поле типа `Map<String, dynamic>`, сейчас не заполняется. Метод `copyWith` поддерживает явный сброс `completedAt` через `clearCompletedAt`.

`Lesson` хранит время строками `"08:30"`, поля: `subject`, `start`, `end`, `room`, `number`. `number` может быть `null` (РОВ, внеурочные занятия).

`Bell` описывает звонок, `Holiday` — период каникул, `NavBarStyle` — вариант оформления нижней панели.

### 4.3 Устойчивость

- `TaskRepository.loadAll()` пропускает записи, которые не удалось разобрать.
- `Task.fromMap` подставляет значения по умолчанию для отсутствующих полей.
- `BackupRepository.loadLatest()` возвращает `null`, если JSON повреждён.

---

## 5. Домен

### 5.1 `HomeworkParser`

Файл `lib/domain/homework_parser.dart`, 404 строки. Вход — строка, выход — список `ParsedHomework` с полями `subject`, `description`, `deadline`, `rawTag`, `due`, `usedSchedule`.

Этапы разбора:

1. Строка делится на задачи по хэштегам (`RegExp(r'#([^\s#]+)', unicode: true)`).
2. Из описания удаляются хэштеги; теги чистятся от пунктуации по краям, слипшиеся теги разделяются.
3. Предмет разрешается через `SubjectResolver` (точное совпадение, префикс, алиас).
4. Ищется явная дата в трёх форматах:
   - `12.05`, `12/05`, `12/05/2027`;
   - `12 мая`, `12 мая 2027`;
   - день недели: `в понедельник`, `к среде`, `пн`.
5. Если дата не указана, дедлайн считается по расписанию: берётся первый урок предмета в ближайшие 28 дней, выходные, каникулы и границы месяца перешагиваются, воскресенье сдвигается на понедельник. Дедлайн ставится на 20:00 накануне дня урока.

`ParsedHomework.due` хранит день урока до сдвига на вечер, `usedSchedule` показывает, что срок посчитан по расписанию.

### 5.2 Предметы и алиасы

`SubjectResolver` работает с базовым словарём `default_aliases.dart` и с алиасами, сгенерированными из расписания. Ручные алиасы из настроек полностью заменяют сгенерированные для конкретного предмета. Резолвер перестраивается при изменении расписания или словаря.

### 5.3 `SchoolCalendar`

Определяет учебные и неучебные дни, активные каникулы и следующий учебный день. Учитывает флаг выходной субботы и список периодов каникул из настроек.

### 5.4 `ScheduleTransferService`

Файл `lib/services/schedule_transfer_service.dart`, 536 строк. Поддерживает:

- JSON `hash.schedule` версии 2 — словарь дней;
- JSON версии 1 — массив дней;
- человекочитаемый текст с русскими и английскими названиями дней, дни словарём и массивом;
- `number: null` для РОВ и внеурочных;
- время уроков из их собственных `start` / `end`;
- `deriveBells()` — восстановление звонков из расписания.

Импорт возвращает число принятых дней; некорректные дни пропускаются.

---

## 6. Состояние приложения

`lib/state/app_state.dart` — 592 строки, один `ChangeNotifier`, около 40 публичных членов. Это единственная точка доступа UI к данным: экраны не обращаются к Hive напрямую.

Состав по группам:

| Группа | Члены |
|---|---|
| Загрузка | `load`, `_rebuildResolver` |
| Задачи | `distribute`, `parseText`, `toggleCompleted`, `updateTask`, `deleteTask`, `taskById` |
| Настройки | `setThemeMode`, `setLanguage`, `setShowRooms`, `setNavBarStyle`, `setSaturdayOff` |
| Каникулы | `addHoliday`, `removeHoliday` |
| Расписание | `saveScheduleDay`, `setDayBells`, `setSubjectAliases`, `lessonsFor`, `bellsFor` |
| Перенос | `exportScheduleJson`, `exportScheduleText`, `importSchedule`, `resetSchedule` |
| Бэкап | `restoreBackup`, `_saveBackup` |
| Обновления | `checkForUpdates`, `updateAvailable`, `updateChecking`, `lastUpdateCheck` |
| Виджет | `setWidgetSimulatedTime`, `setWidgetSimulatedWeekday`, `_syncWidget` |
| Производные | `nowForDisplay`, `activeCount`, `completedCount`, `subjectCount`, `calendar` |

Геттеры отдают неизменяемые списки (`List.unmodifiable`). После мутаций вызываются `_saveBackup()` и `_syncWidget()`. `_sortTasks()` задаёт единый порядок: по дедлайну, затем по дате создания.

`nowForDisplay` — общая точка «текущего времени» с поддержкой симуляции, которая используется виджетом и настройками виджета.

---

## 7. UI

### 7.1 Палитра и типографика

`AppPalette` — `ThemeExtension<AppPalette>` с семантическими ролями. Значения:

| Роль | Светлая | Тёмная |
|---|---|---|
| `background` | `#F4F4F5` | `#09090B` |
| `card` | `#FFFFFF` | `#18181B` |
| `cardElevated` | `#FAFAFC` | `#1E1E22` |
| `border` | `#EDEDF0` | `#27272A` |
| `textPrimary` | `#18181B` | `#FAFAFA` |
| `textSecondary` | `#71717A` | `#A1A1AA` |
| `textMuted` | `#A1A1AA` | `#71717A` |
| `accent` | `#18181B` | `#FAFAFA` |
| `success` | `#16A34A` | `#4ADE80` |
| `danger` | `#DC2626` | `#F87171` |
| `chip` | `#F4F4F5` | `#27272A` |

`AppTheme` собирает Material 3 `ColorScheme` из палитры, задаёт `fontFamily: 'Nunito'`, `scaffoldBackgroundColor` и шкалу текста: headline 34 / 28 / 22 с отрицательным `letter-spacing` (−1.2 / −0.9 / −0.5), title 18 / 15.5, body 16 / 14 с высотой строки 1.45.

Радиусы карточек и элементов — 24–32 px (`app_radii.dart`).

### 7.2 Компоненты

- `PillNavBar` — плавающая нижняя панель с эффектом стекла, три вкладки (New, Tasks, Schedule), вариант оформления задаётся `NavBarStyle`.
- `SettingsCard` и `SettingsExpandableCard` — карточка настроек с заголовком, подписью, шевроном и раскрытием; используются всеми подэкранами Settings.
- `TaskCard` — карточка задачи: свайп, подложка со скруглением, счётчик, бейдж срока.
- `AnimatedCount` — анимированные числовые счётчики.
- `TimeWheelPicker` — колесо выбора времени.
- `GhostTextController` — подсказка-автодополнение прямо у курсора в поле ввода; пробел превращает слово в полный хэштег.
- `MaxWidthBox` — ограничение ширины контента на широких экранах.
- `SubjectAvatar`, `SoftChip`, `EmptyState`, `AppSnackbar`, `TopBar`, `AppInput`.

### 7.3 Экраны

| Файл | Строк | Содержимое |
|---|---|---|
| `features/inbox/inbox_screen.dart` | 397 | поле ввода, чипсы предметов, счётчик распознанных задач |
| `features/tasks/tasks_screen.dart` | 430 | список задач с группировкой по датам, свайпы, прогресс |
| `features/tasks/task_card.dart` | 478 | карточка задачи и её состояния |
| `features/tasks/task_detail_screen.dart` | 406 | детали задачи, дата, редактирование |
| `features/schedule/schedule_screen.dart` | 644 | Пн–Сб, раскрывающиеся дни, подсветка текущего дня, плашки «Сейчас» / «Далее» |
| `features/schedule/schedule_edit_screen.dart` | 1021 | перетаскивание уроков, добавление и удаление, время, кабинет, звонки, выходные, каникулы |
| `features/settings/*` | ~1 600 суммарно | корень настроек, виджет, внешний вид, данные, алиасы, обновления, логи, эксперимент |
| `features/shell/home_shell.dart` | 179 | нижняя навигация и переключение вкладок |
| `features/logs/logs_screen.dart` | 158 | просмотр журнала ошибок |

Навигация: `IndexedStack` в `HomeShell` для трёх вкладок и обычный `Navigator.push` для детальных экранов.

---

## 8. Нативные компоненты

### 8.1 Виджет расписания

Есть в `main`; два провайдера-наследника общей базы.

| Файл | Роль |
|---|---|
| `ScheduleWidgetProvider.kt` | `BaseScheduleWidgetProvider`: выбор вёрстки по ширине, `RemoteViews`, `AlarmManager`, клики; плюс `ScheduleWidgetProvider` и `CompactScheduleWidgetProvider` |
| `ScheduleWidgetService.kt` | `RemoteViewsService` и `RemoteViewsFactory` для полного списка |
| `ScheduleWidgetData.kt` | снимок, строки полного и компактного списков, заголовки, приглушённая палитра Material You |
| `res/layout/schedule_widget.xml` | контейнер полного списка |
| `res/layout/schedule_widget_compact_card.xml` | компактная вёрстка 2×2, стиль «Карточка» |
| `res/layout/schedule_widget_compact_wheel.xml` | компактная вёрстка 2×2, стиль «Барабан» |
| `res/layout/schedule_widget_item.xml` | строка урока: номер, черта, предмет, бейдж, время |
| `res/layout/widget_error_item.xml` | безопасная строка ошибки |
| `res/drawable/widget_*`, `res/drawable-v31/widget_*_dynamic_*` | фоны, бейджи, разделители и динамические цвета Material You |
| `res/xml/schedule_widget_info.xml` | параметры полного виджета 4×2 |
| `res/xml/schedule_widget_compact_info.xml` | параметры компактного виджета 2×2 |

Данные передаются из Flutter через `HomeWidgetService.sync()`: JSON кладётся в `SharedPreferences` плагина `home_widget` под ключ `schedule_data`, затем обновляются оба провайдера — `ScheduleWidgetProvider` и `CompactScheduleWidgetProvider`. Ключ и имена провайдеров совпадают с константами Kotlin.

Параметры и поведение:

- `updatePeriodMillis = 0` — система виджет по расписанию не обновляет;
- обновление через `AlarmManager` (`setExactAndAllowWhileIdle` / `setAndAllowWhileIdle`) на границах уроков и в полночь;
- прошедшие уроки остаются в полном списке 4×2 выше текущего; `setScrollPosition` на API 31+ ставит текущий или ближайший следующий урок на верхнюю видимую строку, а компактная вёрстка начинается с активного урока;
- после последнего урока и в выходной показывается ближайший учебный день с префиксом «Завтра» / «Послезавтра» / «Далее»;
- два виджета в выборе: «Расписание (4×2)» и «Компактный (2×2)»; оба адаптируются по ширине (`SizeF` на API 31+), `minResizeWidth/Height = 110dp`; при неизвестной ширине (`<= 0`) 4×2 всегда рисует полный список, а компактный — карточку;
- компактная вёрстка выбирается тумблером в «Настройках виджета»: «Карточка» (`card`) или «Барабан» (`wheel`); оба стиля поддерживают светлую/тёмную тему и Material You;
- «Карточка»: день сверху, акцентная полоска и предмет в центре, снизу плашка «Далее · предмет» и только время начала следующего урока;
- «Барабан»: три строки как у колеса времени — предыдущий урок сверху, текущий в фокусной плашке по центру, следующий снизу; если предыдущего нет — заголовок дня, если следующего нет — «Конец дня»;
- бейдж «СЛЕД» / «NEXT» стоит сразу после названия предмета; имя ограничивается по ширине и обрезается `ellipsize="end"`;
- динамические цвета Material You (Android 12+) включаются тумблером в «Оформлении»: тёмная тема — фон `system_neutral2_800`, подложки `system_neutral2_700`, акцент `system_accent1_200` с текстом `system_neutral1_900`; светлая — фон `system_neutral2_50`, подложки `system_neutral1_100`, акцент `system_accent1_600` со светлым текстом;
- системные цвета обоев программно приглушаются через `ColorUtils.colorToHSL` / `HSLToColor`: насыщенность акцента снижается примерно на 45%, контейнера — на 40%, яркость слегка уменьшается;
- текущий урок и бейдж «СЛЕД» в Material You не заливаются сплошным акцентом: фон тонируется `ColorUtils.setAlphaComponent(accent, 46)` (~18%), яркой остаётся только вертикальная полоска;
- «Непрозрачный» фон — альфа `0xFF`, «Полупрозрачный» — `0xB3` (~70%); в Material You оба режима используют общий `widget_background_tintable`, тинт выставляется всегда и сбрасывается в `null` вне динамической палитры, поэтому старый полупрозрачный слой не остаётся после переключения; оба провайдера обновляются сразу;
- светлая и тёмная темы, русский и английский языки, отображение кабинетов, выходная суббота;
- симуляция времени и дня недели из настроек приложения.

`ScheduleWidgetData.snapshot()` строит заголовок, пустое состояние и строки из одного снимка. Любое исключение при разборе или построении `RemoteViews` перехватывается и заменяется на «Нет данных».

### 8.2 Эксперимент «Капля»

Компоненты:

| Файл | Роль |
|---|---|
| `lib/features/capsule/capsule_test_card.dart` | карточка в Settings → «ЭКСПЕРИМЕНТ», кнопки запуска и остановки |
| `MainActivity.kt` | `MethodChannel('hash/capsule_test')`: `startCapsule`, `stopCapsule`, `capsuleStatus`; проверка `POST_NOTIFICATIONS` |
| `CapsuleTestService.kt` | foreground-сервис `specialUse` с постоянным уведомлением |
| `res/drawable/ic_capsule_test.xml` | иконка уведомления |

Разрешения и манифест: `POST_NOTIFICATIONS`, `POST_PROMOTED_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`.

Текущая реализация (1.1.10):

- уведомление публикуется один раз, ежесекундных `notify()` нет;
- секунды отображает системный `Chronometer`: `setWhen(endsAt)` + `setUsesChronometer(true)` + `setChronometerCountDown(true)`;
- `setOngoing(true)`, extra `android.requestPromotedOngoing = true`;
- `setColorized(true)` и `ProgressStyle` не используются;
- на API 36 задаётся статичный `setShortCriticalText` с временем окончания;
- длительность 10 минут, затем сервис останавливается; есть действие «Остановить».

История версий эксперимента:

| Версия | Изменение |
|---|---|
| 1.1.8 | ручной `notify()` раз в секунду |
| 1.1.9 | `Chronometer`, добавлен `setColorized(true)` и `ProgressStyle` |
| 1.1.10 | `setColorized(true)` и `ProgressStyle` удалены; Chronometer и одна публикация сохранены |

Причина отката в 1.1.10: на Realme UI 7 цветное уведомление с бесконечным прогрессом перестаёт отображаться в Островке и разворачивается в блок в шторке.

---

## 9. Тесты и проверки

| Файл | Строк | Содержание |
|---|---|---|
| `test/app_widget_test.dart` | 623 | UI-сценарии на реальном `AppState` и Hive во временном каталоге |
| `test/homework_digest_test.dart` | 99 | сводка ДЗ за сегодня: группировка, пустой день, английский формат |
| `test/homework_parser_test.dart` | 480 | теги, алиасы, даты, дедлайны, каникулы, выходные, границы месяца |
| `test/schedule_transfer_test.dart` | 225 | импорт и экспорт JSON v2/v1, текстовый формат, ошибки |
| `test/swipe_action_test.dart` | 174 | свайпы задач и завершение |
| `test/school_day_test.dart` | 123 | учебные дни, каникулы, суббота |
| `test/diagnostics_test.dart` | 80 | журнал ошибок |
| `test/subject_aliases_test.dart` | 66 | генерация и приоритет алиасов |
| `test/update_service_test.dart` | 47 | разбор GitHub API, сравнение версий |

Всего 81 тест. `dart analyze` завершается без замечаний. Release APK собирается детерминированно: повторная сборка даёт одинаковый SHA-256.

Kotlin-тестов и `integration_test` в проекте нет; нативные компоненты проверяются на устройстве.

---

## 10. Ветки и релизы

| Ветка | HEAD | Версия | Статус |
|---|---|---|---|
| `main` | актуальный | 1.4.1+20 | единственная рабочая ветка |
| `dev` | совпадает с `main` | 1.4.1+20 | синхронизирована |

Ветка `feature/capsule-test` влита в `main` и удалена; её коммиты (`6445023`, `8f0b738`, `f669a6c`) теперь в истории `main`.

Релизы эксперимента: `v1.1.8-capsule-test`, `v1.1.9-capsule-test`, `v1.1.10-capsule-test` — все опубликованы как pre-release с APK и SHA-256 в описании.

Старая история `origin/main` (1.0.x) сохранена тегами `backup-origin-main` и `backup-main-1.0.3`.

Версия хранится в трёх местах: `pubspec.yaml`, `lib/core/app_info.dart`, `docs/Hash-internals.md`.

---

## 11. Документация

| Файл | Содержание |
|---|---|
| `README.md` | продуктовая витрина: возможности, форматы импорта, «Капсула» |
| `docs/Hash-internals.md` | техническое описание: слои, боксы Hive, парсер, виджет, «Капсула», таблица ограничений Realme UI |
| `docs/Project-overview.md` | этот файл |

Оба документа обновляются вместе с кодом, включая таблицу ограничений прошивок.

---

## 12. Фактическое состояние кодовой базы

- Тесты и анализатор проходят; проверка выполняется локально.
- Release APK версии 1.4.1 собирается из `main`, публикуется как pre-release с SHA-256.
- «Капсула» вынесена в Settings → «Капсула», работает по реальному расписанию через `CapsuleService` и `AlarmManager`; тестовая кнопка всегда показывает 10-минутное демо, а границы уроков будятся `setAlarmClock`.
- Самые крупные файлы: `schedule_edit_screen.dart` (1021 строка), `settings_common.dart` (609), `app_state.dart` (592), `schedule_transfer_service.dart` (536), `task_card.dart` (478), `app_strings.dart` (441), `tasks_screen.dart` (430), `task_detail_screen.dart` (406), `homework_parser.dart` (404), `inbox_screen.dart` (397).
- Логика учебного дня реализована дважды: в Dart (`core/utils/school_day.dart`, `features/schedule/schedule_screen.dart`) и в Kotlin (`ScheduleWidgetData.kt`).
- Генераторов кода и CI-конфигурации в репозитории нет; тесты и сборка запускаются вручную.
