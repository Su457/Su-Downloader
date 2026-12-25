import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/app_widgets.dart';
import 'package:flutter_ui/pages/package_migration.dart';

import 'widget_test.dart' show FakeApi, openApp;

const _guidance = '请先在预览版「设置 → 隐私与安全」导出备份，再在本版恢复。';

class _MigrationApi extends FakeApi {
  _MigrationApi({required this.installed, required bool onboarding}) {
    settings.value = {...settings.value, 'onboardingCompleted': !onboarding};
  }

  final bool installed;

  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    await super.call<T>(method, args);
    if (method == 'siblingInstall' && installed) {
      return {
        'siblingPackage': 'com.su.downloader.preview',
        'siblingLabel': 'Su Downloader 预览版',
        'versionName': '1.6.3',
        'isPreviewToRelease': true,
        'guidance': _guidance,
      } as T;
    }
    if (method == 'importBackup') {
      return {
        'settingsApplied': 5,
        'historyImported': 8,
        'historySkipped': 2,
      } as T;
    }
    return null;
  }
}

Future<void> _tap(WidgetTester tester, String label) async {
  final target = find.text(label);
  if (target.hitTestable().evaluate().isEmpty) {
    await tester.ensureVisible(target);
    await tester.pumpAndSettle();
  }
  await tester.tap(target.hitTestable().first);
  await tester.pumpAndSettle();
}

void main() {
  for (final onboarding in [true, false]) {
    final page = onboarding ? 'Onboarding storage' : 'Privacy settings';
    final action = onboarding ? '从备份恢复' : '从备份恢复设置与历史';

    Future<void> openPage(WidgetTester tester, _MigrationApi api) async {
      await openApp(tester, api);
      if (onboarding) {
        expect(find.text(_guidance), findsNothing);
        await _tap(tester, '下一步');
        expect(find.text('设置默认保存位置'), findsOneWidget);
      } else {
        await tester.tap(find.text('设置').last);
        await tester.pumpAndSettle();
        await _tap(tester, '隐私与安全');
      }
      expect(api.calls.where((c) => c.$1 == 'siblingInstall'), hasLength(1));
    }

    testWidgets('$page offers confirmed restore from the sibling', (tester) async {
      final api = _MigrationApi(installed: true, onboarding: onboarding);
      await openPage(tester, api);
      final card = find.byType(PackageMigrationCard);
      expect(find.widgetWithText(SurfaceCard, _guidance), findsOneWidget);
      expect(find.text('Su Downloader 预览版 · 1.6.3'), findsOneWidget);
      final button = find.descendant(of: card, matching: find.text(action));
      expect(button, findsOneWidget);
      if (button.hitTestable().evaluate().isEmpty) {
        await tester.ensureVisible(button);
        await tester.pumpAndSettle();
      }
      await tester.tap(button.hitTestable().first);
      await tester.pumpAndSettle();
      expect(find.text('从备份恢复？'), findsOneWidget);
      expect(api.calls.where((c) => c.$1 == 'importBackup'), isEmpty);
      await _tap(tester, '恢复');
      expect(api.calls.where((c) => c.$1 == 'importBackup'), hasLength(1));
      expect(find.text('已恢复 5 项设置，导入 8 条历史，跳过 2 条重复记录'), findsOneWidget);
    });

    testWidgets('$page hides migration without a sibling', (tester) async {
      final api = _MigrationApi(installed: false, onboarding: onboarding);
      await openPage(tester, api);
      expect(find.byType(PackageMigrationCard), findsNothing);
      expect(find.text(action), onboarding ? findsNothing : findsOneWidget);
      expect(api.calls.where((c) => c.$1 == 'importBackup'), isEmpty);
    });
  }
}
