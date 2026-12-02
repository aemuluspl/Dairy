import 'package:flutter_test/flutter_test.dart';
import 'package:school_diary/core/utils/homework_digest.dart';
import 'package:school_diary/data/models/task.dart';

void main() {
  Task task({
    required String subject,
    required String description,
    required DateTime createdAt,
  }) {
    return Task.create(
      subject: subject,
      description: description,
      deadline: DateTime(2026, 12, 10),
      createdAt: createdAt,
    );
  }

  test('сводка группирует сегодняшние ДЗ по предметам', () {
    final now = DateTime(2026, 12, 3, 15, 30);
    final digest = HomeworkDigest.build(
      now: now,
      tasks: <Task>[
        task(
          subject: 'Алгебра',
          description: 'упр 15',
          createdAt: DateTime(2026, 12, 3, 8, 10),
        ),
        task(
          subject: 'Физика',
          description: 'параграф 5',
          createdAt: DateTime(2026, 12, 3, 9, 0),
        ),
        task(
          subject: 'Алгебра',
          description: '№3-5',
          createdAt: DateTime(2026, 12, 3, 14, 55),
        ),
        // Вчерашняя задача в сводку не попадает.
        task(
          subject: 'История',
          description: 'конспект',
          createdAt: DateTime(2026, 12, 2, 20, 0),
        ),
      ],
    );

    expect(
      digest,
      'ДЗ за сегодня · Четверг, 3 декабря\n'
      '\n'
      'Алгебра\n'
      '• упр 15\n'
      '• №3-5\n'
      '\n'
      'Физика\n'
      '• параграф 5',
    );
  });

  test('сводка пустая, если сегодня задач не добавляли', () {
    final digest = HomeworkDigest.build(
      now: DateTime(2026, 12, 3, 12, 0),
      tasks: <Task>[
        task(
          subject: 'Алгебра',
          description: 'упр 15',
          createdAt: DateTime(2026, 12, 2, 23, 59),
        ),
      ],
    );

    expect(digest, isNull);
  });

  test('английская сводка использует английский заголовок и fallback', () {
    final now = DateTime(2026, 12, 3, 12, 0);
    final digest = HomeworkDigest.build(
      now: now,
      english: true,
      noDescription: 'No description',
      tasks: <Task>[
        task(
          subject: 'Physics',
          description: '   ',
          createdAt: DateTime(2026, 12, 3, 10, 0),
        ),
      ],
    );

    expect(
      digest,
      'Homework · Thursday, Dec 3\n'
      '\n'
      'Physics\n'
      '• No description',
    );
  });
}
