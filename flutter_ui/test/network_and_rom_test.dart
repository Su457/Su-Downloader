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
  testWidgets('metered download at threshold needs explicit confirmation', (
    tester,
  ) async {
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
    expect(find.text('使用计费网络下载？'), findsOneWidget);
    expect(find.text('当前网络按流量计费，本次预计消耗 50.0 MB，是否继续下载？'), findsOneWidget);
    await _tap(tester, '取消');
    final enqueues = api.calls.where((call) => call.$1 == 'enqueue');
    expect(enqueues, isEmpty);
    await _tap(tester, '开始下载');
    await _tap(tester, '继续下载');
    expect(enqueues.single.$2['generation'], 7);
  });

  testWidgets(
    'background guide shows native steps and opens both settings pages',
    (tester) async {
      final api = _NetworkApi();
      await openApp(tester, api);
      await _tap(tester, '设置');
      await _tap(tester, '通知与后台');
      expect(find.text('可能受系统省电限制'), findsOneWidget);
      await _tap(tester, '后台运行设置');
      for (final text in [
        'vivo / iQOO（OriginOS）',
        '可能受系统省电限制',
        '允许后台高耗电',
        '开启自启动',
        '多任务视图下拉锁定',
      ]) {
        expect(find.widgetWithText(SurfaceCard, text), findsOneWidget);
      }
      await _tap(tester, '打开电池设置');
      await _tap(tester, '打开应用详情');
      expect(
        api.calls
            .where((c) => c.$1 == 'openAppSettings')
            .map((c) => c.$2['target']),
        ['battery', 'details'],
      );
    },
  );

  testWidgets('network controls persist boolean and integer values', (
    tester,
  ) async {
    final api = _NetworkApi();
    await openApp(tester, api);
    await _tap(tester, '设置');
    await _tap(tester, '下载偏好');
    await _tap(tester, '仅 Wi-Fi 下载');
    expect(find.text('达到 100 MB'), findsOneWidget);
    await _tap(tester, '计费网络大文件提醒');
    expect(find.text('达到 200 MB'), findsNothing);
    await _tap(tester, '仅 Wi-Fi 下载');
    await _tap(tester, '计费网络大文件提醒');
    await _tap(tester, '达到 200 MB');
    await _tap(tester, '网络恢复后自动继续下载');
    expect(api.calls.where((c) => c.$1 == 'updateSettings').map((c) => c.$2), [
      {'key': 'wifiOnly', 'value': true},
      {'key': 'wifiOnly', 'value': false},
      {'key': 'mobileDataWarnMb', 'value': 200},
      {'key': 'autoResumeOnNetwork', 'value': false},
    ]);
    expect(find.text('达到 200 MB'), findsOneWidget);
  });

  testWidgets('legacy MP3 defaults follow audio and video formats', (
    tester,
  ) async {
    final api = _NetworkApi();
    api.settings.value = {
      ...api.settings.value,
      'defaultContentType': 'MP3',
      'defaultFormat': 'mp4',
    };
    await openApp(tester, api);
    await _tap(tester, '设置');
    await _tap(tester, '下载偏好');
    expect(find.text('仅音频'), findsOneWidget);
    expect(find.text('MP3'), findsOneWidget);
    await _tap(tester, '默认格式');
    expect(find.text('MKV'), findsNothing);
    await _tap(tester, 'FLAC');
    await _tap(tester, '默认下载内容');
    await _tap(tester, '视频＋字幕');
    expect(find.text('MP4'), findsOneWidget);
    await _tap(tester, '默认格式');
    expect(find.text('FLAC'), findsNothing);
    await _tap(tester, 'MKV');
    expect(api.settings.value['defaultFormat'], 'mkv');
  });

  testWidgets('subtitle retention depends on embedding and links to content', (
    tester,
  ) async {
    final api = _NetworkApi();
    await openApp(tester, api);
    await _tap(tester, '设置');
    await _tap(tester, '字幕');
    await _tap(tester, '将字幕嵌入视频');
    await _tap(tester, '同时保留独立字幕文件');
    expect(api.settings.value.containsKey('subtitleDownload'), isFalse);
    await _tap(tester, '将字幕嵌入视频');
    await _tap(tester, '同时保留独立字幕文件');
    expect(api.settings.value['subtitleDownload'], true);
    await _tap(tester, '默认下载内容');
    expect(find.text('默认下载选项'), findsOneWidget);
  });

  for (final (query, label) in [
    ('wifi', '仅 Wi-Fi 下载'),
    ('直下', '接收分享时的操作'),
    ('日志', '复制脱敏诊断信息'),
    ('清理', '清理临时文件与缓存'),
  ]) {
    testWidgets('settings search reveals $label without activating it', (
      tester,
    ) async {
      final api = _NetworkApi();
      await openApp(tester, api);
      await _tap(tester, '设置');
      await tester.tap(find.byTooltip('搜索').hitTestable().first);
      await tester.pumpAndSettle();
      await tester.enterText(find.byType(TextField).hitTestable().first, query);
      await tester.pumpAndSettle();
      await _tap(tester, label);
      expect(find.text(label).hitTestable(), findsOneWidget);
      expect(
        api.calls.where(
          (c) => [
            'exportDiagnostics',
            'cleanTempFiles',
            'updateSettings',
          ].contains(c.$1),
        ),
        isEmpty,
      );
    });
  }

  testWidgets('new task shows subtitle choices only for video with subtitles', (
    tester,
  ) async {
    final api = _NetworkApi();
    api.parsing.value = {
      'generation': 8,
      'url': 'https://example.org/clip',
      'parsed': {'mediaKind': 'VIDEO', 'title': '测试视频', 'site': 'Other'},
    };
    await openApp(tester, api);
    await _tap(tester, '解析完成，继续选择下载内容');
    await tester.drag(find.text('下载内容'), const Offset(0, -320));
    await tester.pumpAndSettle();
    await _tap(tester, '更多选项');
    expect(find.text('将字幕嵌入视频'), findsNothing);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    await _tap(tester, '下载内容');
    await _tap(tester, '视频＋字幕');
    await tester.drag(find.text('下载内容'), const Offset(0, -320));
    await tester.pumpAndSettle();
    await _tap(tester, '更多选项');
    expect(find.text('将字幕嵌入视频'), findsOneWidget);
    expect(find.text('同时保留独立字幕文件'), findsOneWidget);
    await tester.tap(find.byType(CommonSwitch).last);
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('完成').hitTestable().first);
    await tester.pumpAndSettle();
    await _tap(tester, '开始下载');
    final sent = api.calls.singleWhere((c) => c.$1 == 'enqueue').$2;
    expect(dataOf(sent['options'])['contentType'], 'VIDEO_SUBS');
    expect(dataOf(sent['options'])['subtitleDownload'], true);
  });
}
