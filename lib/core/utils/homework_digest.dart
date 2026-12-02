import '../../data/models/task.dart';
import 'date_text.dart';

/// Сводка домашних заданий, добавленных в выбранный день.
///
/// Задачи группируются по предметам в порядке первого появления, поэтому
/// порядок совпадает с тем, как пользователь вводил домашку. Дата берётся
/// из `createdAt`, а `now` приходит из `AppState.nowForDisplay`, чтобы
/// симуляция дня и времени работала и здесь.
class HomeworkDigest {
  const HomeworkDigest._();

  static String? build({
    required Iterable<Task> tasks,
    required DateTime now,
    bool english = false,
    String noDescription = 'Без описания',
  }) {
    final today = tasks
        .where((task) => isSameDay(task.createdAt, now))
        .toList(growable: false);
    if (today.isEmpty) return null;

    final groups = <String, List<String>>{};
    for (final task in today) {
      final subject = task.subject.trim();
      final name = subject.isEmpty ? (english ? 'Other' : 'Разное') : subject;
      final description = task.description.trim();
      groups
          .putIfAbsent(name, () => <String>[])
          .add(description.isEmpty ? noDescription : description);
    }

    final header = formatHeaderDate(now, english: english);
    final buffer = StringBuffer(
      english ? 'Homework · $header' : 'ДЗ за сегодня · $header',
    )..writeln();
    for (final entry in groups.entries) {
      buffer
        ..writeln()
        ..writeln(entry.key);
      for (final text in entry.value) {
        buffer.writeln('• $text');
      }
    }
    return buffer.toString().trimRight();
  }
}
