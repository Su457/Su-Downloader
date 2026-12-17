import 'package:dynamic_color/dynamic_color.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/main.dart';
import 'package:flutter_ui/app_widgets.dart';

class FakeApi extends NativeApi {
  FakeApi() : super(connect: false) {
    settings.value = {
      'themeMode': 'dark',
      'glassMode': 'none',
      'defaultDirectory': 'Download/Su Downloader',
    };
  }
  final calls = <(String, Data)>[];
  final rows = <Data>[
    {
      'id': 1,
      'taskId': 'old',
      'title': '测试视频',
      'status': 'completed',
      'mediaKind': 'VIDEO',
      'site': 'Bilibili',
      'fileSize': 1234,
      'downloadTime': '2026-10-26',
      'fileExists': true,
      'associatedFiles': ['/downloads/测试视频.mp4', '/downloads/测试视频.zh-Hans.srt'],
    },
  ];
  @override
  Future<List<Data>> history(String query) async =>
      rows.where((r) => r.text('title').contains(query)).toList();
  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    calls.add((method, args));
    return null;
  }
}

Future<void> openApp(WidgetTester tester, FakeApi api) async {
  // Startup now awaits the platform palette; widget tests have no Android host.
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  messenger.setMockMethodCallHandler(
    DynamicColorPlugin.channel,
    (_) async => null,
  );
  addTearDown(
    () => messenger.setMockMethodCallHandler(DynamicColorPlugin.channel, null),
  );
  tester.view.physicalSize = const Size(390, 844);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);
  await tester.pumpWidget(SuDownloaderApp(api: api));
  await tester.pumpAndSettle();
}

void main() {
  test('older snapshots cannot replace newer data', () {
    final api = FakeApi();
    api.acceptSnapshot({
      'revision': 4,
      'tasks': [
        {'taskId': 'new'},
      ],
    });
    api.acceptSnapshot({
      'revision': 3,
      'tasks': [
        {'taskId': 'old'},
      ],
    });
    expect(api.tasks.value.single.text('taskId'), 'new');
  });
  testWidgets('settings shows all seven categories and opens short subpage', (
    tester,
  ) async {
    await openApp(tester, FakeApi());
    await tester.tap(find.text('设置').last);
    await tester.pumpAndSettle();
    for (final group in [
      '外观与交互',
      '下载偏好',
      '存储与文件',
      '字幕',
      '网络与登录',
      '通知与后台',
      '引擎与高级',
    ]) {
      expect(find.text(group), findsOneWidget);
    }
    await tester.tap(find.text('下载偏好'));
    await tester.pumpAndSettle();
    expect(find.text('同时下载数量'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
  testWidgets(
    'history cover plays; long press uses the shared menu without playback',
    (tester) async {
      final api = FakeApi();
      await openApp(tester, api);
      await tester.tap(find.text('历史').last);
      await tester.pumpAndSettle();
      await tester.tap(find.bySemanticsLabel('播放或打开 测试视频'));
      await tester.pumpAndSettle();
      expect(
        api.calls.where(
          (c) => c.$1 == 'historyAction' && c.$2['action'] == 'open',
        ),
        hasLength(1),
      );
      api.calls.clear();
      await tester.longPress(find.text('测试视频'));
      await tester.pumpAndSettle();
      expect(find.text('打开所在文件夹'), findsOneWidget);
      expect(find.text('删除'), findsOneWidget);
      expect(api.calls, isEmpty);
      await tester.tapAt(const Offset(10, 500));
      await tester.pumpAndSettle();
      expect(find.text('打开所在文件夹'), findsNothing);
      expect(api.calls, isEmpty);
    },
  );
  testWidgets('search clear keeps field, cancel closes, submit keeps results', (
    tester,
  ) async {
    final api = FakeApi();
    await openApp(tester, api);
    await tester.tap(find.text('历史').last);
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('搜索').hitTestable().first);
    await tester.pumpAndSettle();
    final field = find.byType(TextField).hitTestable().first;
    await tester.enterText(field, '不匹配');
    await tester.pump(const Duration(milliseconds: 250));
    await tester.pumpAndSettle();
    expect(find.text('测试视频'), findsNothing);
    await tester.testTextInput.receiveAction(TextInputAction.search);
    await tester.pumpAndSettle();
    expect(find.byType(TextField).hitTestable(), findsOneWidget);
    expect(find.text('测试视频'), findsNothing);
    await tester.tap(find.byTooltip('清空搜索').hitTestable().first);
    await tester.pumpAndSettle();
    expect(find.text('测试视频'), findsOneWidget);
    expect(find.byType(TextField).hitTestable(), findsOneWidget);
    await tester.tap(find.byTooltip('取消').hitTestable().first);
    await tester.pumpAndSettle();
    expect(find.byType(TextField).hitTestable(), findsNothing);
    expect(find.text('测试视频'), findsOneWidget);
  });
  testWidgets(
    'delete confirmation lists sidecars and cancellation never deletes',
    (tester) async {
      final api = FakeApi();
      await openApp(tester, api);
      await tester.tap(find.text('历史').last);
      await tester.pumpAndSettle();
      await tester.longPress(find.text('测试视频'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('删除'));
      await tester.pumpAndSettle();
      expect(
        find.textContaining('/downloads/测试视频.zh-Hans.srt'),
        findsOneWidget,
      );
      await tester.tap(find.text('取消').hitTestable().first);
      await tester.pumpAndSettle();
      expect(api.calls.where((c) => c.$1 == 'historyAction'), isEmpty);
    },
  );
  testWidgets('changing tab closes search without resetting history filter', (
    tester,
  ) async {
    await openApp(tester, FakeApi());
    await tester.tap(find.text('历史').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('视频').hitTestable().first);
    await tester.tap(find.byTooltip('搜索').hitTestable().first);
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField).hitTestable().first, '不匹配');
    await tester.pumpAndSettle();
    await tester.tap(find.text('下载').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('历史').last);
    await tester.pumpAndSettle();
    expect(find.byType(TextField).hitTestable(), findsNothing);
    expect(find.text('测试视频'), findsOneWidget);
    expect(
      tester
          .widget<ScrollingSegments<String>>(
            find.byType(ScrollingSegments<String>),
          )
          .value,
      'video',
    );
  });
  testWidgets('appearance uses upstream previews and palette', (tester) async {
    final api = FakeApi();
    await openApp(tester, api);
    await tester.tap(find.text('设置').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('外观与交互'));
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.byTooltip('添加颜色'));
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('添加颜色').hitTestable().first);
    await tester.pumpAndSettle();
    expect(find.text('网格'), findsOneWidget);
    expect(find.text('光谱'), findsOneWidget);
    expect(find.text('滑块'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('paste button stays inside the right side of the link field', (
    tester,
  ) async {
    await openApp(tester, FakeApi());
    await tester.tap(find.text('新建下载').hitTestable().first);
    await tester.pumpAndSettle();
    final paste = find.text('粘贴').hitTestable().first;
    final field = find.byType(TextField).hitTestable().first;
    final rect = tester.getRect(field);
    final center = tester.getCenter(paste);
    expect(rect.contains(center), isTrue);
    expect(center.dx, greaterThan(rect.center.dx));
    expect(tester.widget<TextField>(field).maxLines, 1);
  });
}
