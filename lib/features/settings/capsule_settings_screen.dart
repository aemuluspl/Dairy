import 'package:flutter/material.dart';
import 'package:provider/provider.dart';

import '../../core/i18n/app_strings.dart';
import '../../core/theme/app_palette.dart';
import '../../services/capsule_service.dart';
import '../../state/app_state.dart';
import 'settings_common.dart';

/// «Капсула» (Live Alerts): постоянное уведомление с текущим уроком или
/// переменой. Сервис работает по тому же расписанию и симуляции времени,
/// что и нативный виджет.
class CapsuleSettingsScreen extends StatefulWidget {
  const CapsuleSettingsScreen({super.key});

  @override
  State<CapsuleSettingsScreen> createState() => _CapsuleSettingsScreenState();
}

class _CapsuleSettingsScreenState extends State<CapsuleSettingsScreen> {
  bool _busy = false;

  Future<void> _start() async {
    final strings = _strings;
    await _run(
      CapsuleBridge.start,
      (status) => switch (status) {
        'promoted' => strings.capsuleStartedPromoted,
        'permission' => strings.capsulePermission,
        'outsideSchool' => strings.capsuleOutsideSchool,
        'unavailable' => strings.capsuleUnavailable,
        _ => strings.capsuleStartedLegacy,
      },
    );
  }

  Future<void> _stop() async {
    final strings = _strings;
    await _run(
      () async {
        await CapsuleBridge.stop();
        return 'stopped';
      },
      (_) => strings.capsuleStopped,
    );
  }

  Future<void> _run(
    Future<String?> Function() action,
    String Function(String? status) messageFor,
  ) async {
    if (_busy) return;
    setState(() => _busy = true);
    final message = messageFor(await action());
    if (!mounted) return;
    setState(() => _busy = false);
    ScaffoldMessenger.of(context)
      ..hideCurrentSnackBar()
      ..showSnackBar(SnackBar(content: Text(message)));
  }

  AppState get _state => context.read<AppState>();
  Strings get _strings => _state.strings;

  @override
  Widget build(BuildContext context) {
    final palette = context.palette;
    final state = context.watch<AppState>();
    final strings = state.strings;

    return SettingsSubScaffold(
      title: strings.settingsCapsule,
      child: ListView(
        physics: const BouncingScrollPhysics(),
        padding: const EdgeInsets.only(top: 2, bottom: 24),
        children: <Widget>[
          SettingsCard(
            padding: const EdgeInsets.fromLTRB(14, 8, 14, 10),
            child: Column(
              children: <Widget>[
                SettingsSwitchRow(
                  icon: Icons.bubble_chart_rounded,
                  title: strings.capsuleEnabledTitle,
                  subtitle: strings.capsuleEnabledHint,
                  value: state.capsuleEnabled,
                  onChanged: state.setCapsuleEnabled,
                ),
                Divider(height: 16, color: palette.border),
                SettingsSwitchRow(
                  icon: Icons.autorenew_rounded,
                  title: strings.capsuleAutoStartTitle,
                  subtitle: strings.capsuleAutoStartHint,
                  value: state.capsuleAutoStart,
                  onChanged: state.setCapsuleAutoStart,
                ),
              ],
            ),
          ),
          const SizedBox(height: 10),
          SettingsCard(
            padding: const EdgeInsets.fromLTRB(14, 14, 14, 12),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: <Widget>[
                Row(
                  children: <Widget>[
                    Icon(
                      Icons.timer_rounded,
                      size: 20,
                      color: palette.accent,
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: <Widget>[
                          Text(
                            strings.capsuleManualTitle,
                            style: TextStyle(
                              fontSize: 14,
                              fontWeight: FontWeight.w800,
                              color: palette.textPrimary,
                            ),
                          ),
                          const SizedBox(height: 2),
                          Text(
                            strings.capsuleManualHint,
                            style: TextStyle(
                              fontSize: 11.5,
                              height: 1.3,
                              fontWeight: FontWeight.w600,
                              color: palette.textMuted,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 12),
                Row(
                  children: <Widget>[
                    Expanded(
                      child: FilledButton(
                        onPressed:
                            _busy || !state.capsuleEnabled ? null : _start,
                        style: FilledButton.styleFrom(
                          backgroundColor: palette.accent,
                          foregroundColor: palette.onAccent,
                          minimumSize: const Size.fromHeight(40),
                          shape: RoundedRectangleBorder(
                            borderRadius: BorderRadius.circular(12),
                          ),
                        ),
                        child: Text(
                          strings.capsuleStart,
                          style: const TextStyle(
                            fontSize: 13,
                            fontWeight: FontWeight.w800,
                          ),
                        ),
                      ),
                    ),
                    const SizedBox(width: 8),
                    TextButton(
                      onPressed: _busy ? null : _stop,
                      style: TextButton.styleFrom(
                        foregroundColor: palette.textMuted,
                        minimumSize: const Size(0, 40),
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(12),
                        ),
                      ),
                      child: Text(
                        strings.capsuleStop,
                        style: const TextStyle(
                          fontSize: 12.5,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
