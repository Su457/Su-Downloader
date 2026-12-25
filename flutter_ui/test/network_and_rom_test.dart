import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/app_widgets.dart';

import 'widget_test.dart' show FakeApi, openApp;

class _NetworkApi extends FakeApi {
  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    await super.call<T>(method, args);
    if (method == 'romKeepAliveGuide') {
      return {
        'vendorKey': 'vivo',
        'vendorTitle': 'vivo / iQOO（OriginOS）',
        'ignoringBatteryOptimizations': false,
        'steps': ['允许后台高耗电', '开启自启动', '多任务视图下拉锁定'],
        'note': '可在 i 管家中管理自启动。',
      } as T;
    }
    if (method == 'updateSettings') {
      settings.value = {...settings.value, args.text('key'): args['value']};
    }
    if (method == 'enqueue') return 'task-id' as T;
    return null;
  }
}

Future<void> _tap(WidgetTester tester, String text) async {
  final target = find.text(text);
  if (target.hitTestable().evaluate().isEmpty) {
    await tester.ensureVisible(target.first);
    await tester.pumpAndSettle();
  }
  await tester.tap(target.hitTestable().first);
  await tester.pumpAndSettle();
}

void main() {
  testWidgets('metered download at threshold needs explicit confirmation', (tester) async {
    final api = _NetworkApi();
    api.acceptSnapshot({
      'revision': 1,
      'settings': {...api.settings.value, 'mobileDataWarnMb': 50},
      'network': {'connected': true, 'wifi': false, 'metered': true},
      'parse': {
        'generation': 7,
        'url': 'https://example.org/video',
        'parsed': {
          'title': '测试视频',
          'site': 'Other',
          'mediaKind': 'VIDEO',
          'estimatedSize': 50 * 1024 * 1024,
        },
      },
    });
    await openApp(tester, api);
    await _tap(tester, '解析完成，继续选择下载内容');
    await _tap(tester, '开始下载');
    expect(find.text('使用移动网络下载？'), findsOneWidget);
    expect(find.text('当前处于移动网络，本次预计消耗 50.0 MB，是否继续下载？'), findsOneWidget);
    await _tap(tester, '取消');
    final enqueues = api.calls.where((call) => call.$1 == 'enqueue');
    expect(enqueues, isEmpty);
    await _tap(tester, '开始下载');
    await _tap(tester, '继续下载');
    expect(enqueues.single.$2['generation'], 7);
  });

  testWidgets('background guide shows native steps and opens both settings pages', (tester) async {
    final api = _NetworkApi();
    await openApp(tester, api);
    await _tap(tester, '设置');
    await _tap(tester, '通知与后台');
    await _tap(tester, '后台运行与防杀引导');
    for (final text in [
      'vivo / iQOO（OriginOS）', '可能受系统省电限制',
      '允许后台高耗电', '开启自启动', '多任务视图下拉锁定',
    ]) {
      expect(find.text(text), findsOneWidget);
    }
    await _tap(tester, '打开电池设置');
    await _tap(tester, '打开应用详情');
    expect(
      api.calls.where((c) => c.$1 == 'openAppSettings').map((c) => c.$2['target']),
      ['battery', 'details'],
    );
  });

  testWidgets('network controls persist boolean and integer values', (tester) async {
    final api = _NetworkApi();
    await openApp(tester, api);
    await _tap(tester, '设置');
    await _tap(tester, '网络与登录');
    await _tap(tester, '仅 Wi-Fi 下载');
    expect(find.text('超过 100 MB'), findsOneWidget);
    await _tap(tester, '移动网络大文件提醒');
    await _tap(tester, '超过 200 MB');
    await _tap(tester, '网络恢复后自动继续下载');
    expect(api.calls.where((c) => c.$1 == 'updateSettings').map((c) => c.$2), [
      {'key': 'wifiOnly', 'value': true},
      {'key': 'mobileDataWarnMb', 'value': 200},
      {'key': 'autoResumeOnNetwork', 'value': false},
    ]);
    expect(find.text('超过 200 MB'), findsOneWidget);
  });
}
