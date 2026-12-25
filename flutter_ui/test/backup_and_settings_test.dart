import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/app_widgets.dart';

import 'widget_test.dart' show FakeApi, openApp;

class _BackupApi extends FakeApi {
  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    await super.call<T>(method, args);
    if (method == 'exportBackup') {
      return {'exported': true, 'historyCount': 501} as T;
    }
    if (method == 'importBackup') {
      return {
        'settingsApplied': 24,
        'historyImported': 12,
        'historySkipped': 3,
        'sourcePackage': 'com.su.downloader.preview',
      } as T;
    }
    return null;
  }
}

Future<void> _settings(WidgetTester tester, FakeApi api) async {
  await openApp(tester, api);
  await tester.tap(find.text('设置').last);
  await tester.pumpAndSettle();
}

Future<void> _tap(WidgetTester tester, String title) async {
  final target = find.text(title);
  if (target.hitTestable().evaluate().isEmpty) {
    await tester.ensureVisible(target);
    await tester.pumpAndSettle();
  }
  await tester.tap(target.hitTestable().first);
  await tester.pumpAndSettle();
}

void main() {
  testWidgets('five sections keep all eight destinations and About', (tester) async {
    await _settings(tester, FakeApi());
    for (final label in ['下载', '通用', '网络与账号', '安全与维护', '关于']) {
      expect(find.widgetWithText(ListHeader, label), findsOneWidget);
    }
    for (final title in [
      '下载偏好', '存储与文件', '字幕', '外观与交互', '通知与后台',
      '网络与登录', '隐私与安全', '引擎与高级', '关于与开源',
    ]) {
      expect(find.text(title), findsOneWidget);
    }
  });

  testWidgets('privacy exports and confirms restore before merging history', (tester) async {
    final api = _BackupApi();
    await _settings(tester, api);
    await _tap(tester, '隐私与安全');
    expect(find.text('备份仅包含设置与历史记录，不包含登录 Cookie、代理密码或媒体文件'), findsOneWidget);
    await _tap(tester, '导出设置与历史备份');
    expect(api.calls.where((c) => c.$1 == 'exportBackup'), hasLength(1));
    expect(find.text('已导出设置与 501 条历史记录'), findsOneWidget);
    await tester.pump(const Duration(seconds: 5));
    await tester.pumpAndSettle();
    await _tap(tester, '从备份恢复设置与历史');
    await _tap(tester, '取消');
    expect(api.calls.where((c) => c.$1 == 'importBackup'), isEmpty);
    await _tap(tester, '从备份恢复设置与历史');
    await _tap(tester, '恢复');
    expect(api.calls.where((c) => c.$1 == 'importBackup'), hasLength(1));
    expect(find.text('已恢复 24 项设置，导入 12 条历史，跳过 3 条重复记录'), findsOneWidget);
  });

  testWidgets('advanced arguments are initially hidden and toggle independently', (tester) async {
    await _settings(tester, FakeApi());
    await _tap(tester, '引擎与高级');
    for (final title in ['抖音视频解析', '启动时自动更新 yt-dlp', 'yt-dlp 版本与更新']) {
      expect(find.text(title), findsOneWidget);
    }
    expect(find.text('yt-dlp 高级参数'), findsNothing);
    await _tap(tester, '高级参数');
    expect(find.text('yt-dlp 高级参数'), findsOneWidget);
    await _tap(tester, '高级参数');
    expect(find.text('yt-dlp 高级参数'), findsNothing);
  });

  testWidgets('search focuses the advanced arguments with disclosure expanded', (tester) async {
    await _settings(tester, FakeApi());
    await tester.tap(find.byTooltip('搜索').hitTestable().first);
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField).hitTestable().first, '高级参数');
    await tester.pumpAndSettle();
    await _tap(tester, 'yt-dlp 高级参数');
    expect(find.text('高级参数').hitTestable(), findsOneWidget);
    expect(find.text('yt-dlp 高级参数').hitTestable(), findsOneWidget);
  });
}
