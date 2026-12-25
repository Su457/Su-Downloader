import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/app_widgets.dart';

import 'widget_test.dart' show FakeApi, openApp;

void main() {
  testWidgets('About keeps notices and drives verified app updates', (
    tester,
  ) async {
    final api = FakeApi();
    api.settings.value = {...api.settings.value, 'appVersion': '1.6.3'};
    await openApp(tester, api);
    await tester.tap(find.text('设置').last);
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.text('关于与开源'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('关于与开源'));
    await tester.pumpAndSettle();

    expect(find.text('Su Downloader 1.6.3'), findsOneWidget);
    expect(find.text('免责声明'), findsOneWidget);
    expect(find.textContaining('仅用于技术学习与个人合法内容管理'), findsOneWidget);
    expect(find.text('FlClash'), findsOneWidget);
    expect(find.text('查看开源许可证'), findsOneWidget);
    expect(find.text('下载引擎（yt-dlp）'), findsOneWidget);

    Future<void> tapAction(String label, String method) async {
      api.calls.clear();
      await tester.tap(find.text(label));
      await tester.pumpAndSettle();
      expect(api.calls.where((call) => call.$1 == method), hasLength(1));
    }

    var revision = 0;
    Future<void> showStatus(String status, [Data fields = const {}]) async {
      api.acceptSnapshot({
        'revision': ++revision,
        'settings': api.settings.value,
        'appUpdate': {'status': status, 'channel': 'stable', ...fields},
      });
      await tester.pumpAndSettle();
    }

    await tapAction('检查应用更新', 'checkAppUpdate');
    await showStatus('available', {
      'latestVersion': '1.7.0',
      'releaseNotes': '改进下载进度显示',
      'assetSize': 2097152,
    });
    expect(find.textContaining('1.7.0'), findsOneWidget);
    expect(find.text('改进下载进度显示'), findsOneWidget);
    expect(find.textContaining('2.0 MB'), findsOneWidget);
    await tapAction('下载更新', 'downloadAppUpdate');

    await showStatus('downloading', {
      'assetSize': 2097152,
      'downloadedBytes': 1048576,
      'progress': 50,
    });
    expect(find.text('1.0 MB / 2.0 MB'), findsOneWidget);
    expect(find.byType(LinearProgressIndicator), findsOneWidget);
    await tapAction('取消', 'cancelAppUpdate');
    await showStatus('available', {'latestVersion': '1.7.0'});
    await tapAction('下载更新', 'downloadAppUpdate');
    await showStatus('ready');
    expect(find.text('安装包已校验通过'), findsOneWidget);
    await tapAction('安装更新', 'installAppUpdate');

    await showStatus('error', {'error': '安装包校验失败'});
    expect(find.text('安装包校验失败'), findsOneWidget);
    await tapAction('重试', 'checkAppUpdate');
    await showStatus('upToDate');
    expect(find.text('当前已是最新版本'), findsOneWidget);
    await tapAction('测试版', 'updateSettings');
    expect(api.calls.firstWhere((call) => call.$1 == 'updateSettings').$2, {
      'key': 'updateChannel',
      'value': 'prerelease',
    });
    expect(tester.takeException(), isNull);
  });
}
