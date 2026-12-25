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
  testWidgets('gallery grid enqueues just the checked original positions', (
    tester,
  ) async {
    final api = FakeApi();
    api.parsing.value = {
      'generation': 8,
      'url': 'https://x.com/example/status/123',
      'parsed': {
        'title': '混合媒体',
        'downloadBackend': 'TWITTER_MEDIA',
        'mediaKind': 'MIXED_MEDIA',
        'imageCount': 2,
        'videoCount': 1,
        'gifCount': 1,
        'items': [
          {'index': 0, 'kind': 'image'},
          {'index': 1, 'kind': 'gif'},
          {'index': 2, 'kind': 'image'},
          {'index': 3, 'kind': 'video'},
        ],
      },
    };
    await openApp(tester, api);
    await tester.tap(find.text('新建下载').hitTestable().first);
    await tester.pumpAndSettle();
    final grid = tester.widget<GridView>(find.byType(GridView));
    final delegate = grid.gridDelegate as SliverGridDelegateWithFixedCrossAxisCount;
    expect(delegate.crossAxisCount, 3);
    expect(find.text('已选择 4 / 4 项'), findsOneWidget);
    Future<void> tapVisible(Finder finder) async {
      if (finder.hitTestable().evaluate().isEmpty) {
        await tester.ensureVisible(finder);
        await tester.pumpAndSettle();
      }
      await tester.tap(finder);
      await tester.pumpAndSettle();
    }

    await tapVisible(find.text('全不选'));
    expect(find.text('已选择 0 / 4 项'), findsOneWidget);
    final submit = find.widgetWithText(FilledButton, '下载所选 0 项');
    expect(tester.widget<FilledButton>(submit).onPressed, isNull);
    await tapVisible(find.text('全选'));
    await tapVisible(find.byKey(const ValueKey('gallery-item-0')));
    expect(find.text('已选择 3 / 4 项'), findsOneWidget);
    await tapVisible(find.byKey(const ValueKey('gallery-item-2')));
    expect(find.text('已选择 2 / 4 项'), findsOneWidget);
    await tester.tap(find.text('下载所选 2 项'));
    await tester.pumpAndSettle();
    final args = api.calls.singleWhere((call) => call.$1 == 'enqueue').$2;
    expect(dataOf(args['options'])['selectedIndices'], [1, 3]);
  });

  testWidgets('completed and failed cards retry only failed items', (tester) async {
    final api = FakeApi();
    await openApp(tester, api);
    for (final status in ['completed', 'failed']) {
      api.tasks.value = [
        {
          'taskId': status,
          'title': '图集',
          'status': status,
          'isCollection': true,
          'actions': ['retry', 'retryFailedItems'],
        },
      ];
      await tester.pumpAndSettle();
      await tester.tap(find.text('仅重试失败项').hitTestable());
      await tester.pumpAndSettle();
      expect(api.calls.last.$1, 'taskAction');
      expect(api.calls.last.$2, {'taskId': status, 'action': 'retryFailedItems'});
    }
  });

  testWidgets('completed cards expose media actions and keep retry in More', (
    tester,
  ) async {
    final api = FakeApi();
    final task = <String, dynamic>{
      'taskId': 'done',
      'title': '完成的下载',
      'status': 'completed',
      'mediaKind': 'VIDEO',
      'actions': ['retry', 'remove', 'open', 'share', 'folder'],
    };
    api.tasks.value = [task];
    await openApp(tester, api);
    for (final (label, action) in [
      ('播放', 'open'),
      ('分享', 'share'),
      ('打开目录', 'folder'),
    ]) {
      await tester.tap(find.text(label).hitTestable());
      await tester.pumpAndSettle();
      expect(api.calls.last.$1, 'taskAction');
      expect(api.calls.last.$2, {'taskId': 'done', 'action': action});
    }
    expect(find.byTooltip('重试'), findsNothing);
    expect(find.text('重新下载'), findsNothing);
    api.tasks.value = [
      {...task, 'mediaKind': 'LIVE_PHOTO'},
    ];
    await tester.pumpAndSettle();
    expect(find.text('查看'), findsOneWidget);
    expect(find.text('播放'), findsNothing);
    await tester.tap(find.byTooltip('更多操作').hitTestable().last);
    await tester.pumpAndSettle();
    expect(find.text('重新下载'), findsOneWidget);
    expect(find.text('从队列移除'), findsOneWidget);
  });

  testWidgets('failed cards expose recovery for the current diagnosis', (
    tester,
  ) async {
    final api = FakeApi();
    await openApp(tester, api);
    for (final (kind, label) in [
      ('expired', '重新登录 Bilibili'),
      ('engine', '检查引擎更新'),
      ('network', '检查代理'),
      ('space', '存储设置'),
      ('forbidden', '重新解析'),
    ]) {
      api.tasks.value = [
        {
          'taskId': 'failed',
          'title': '失败的下载',
          'status': 'failed',
          'detail': '下载失败',
          'diagnosis': {'kind': kind, 'site': 'Bilibili'},
          'actions': ['retry', 'reparse', 'remove'],
        },
      ];
      await tester.pumpAndSettle();
      expect(find.text(label).hitTestable(), findsOneWidget);
      expect(find.text('重试').hitTestable(), findsOneWidget);
    }
    api.parsing.value = {'url': 'https://b23.tv/example'};
    await tester.pumpAndSettle();
    await tester.tap(find.text('重新解析'));
    await tester.pumpAndSettle();
    expect(api.calls.where((c) => c.$1 == 'taskAction').single.$2,
        {'taskId': 'failed', 'action': 'reparse'});
    expect(find.text('解析并选择'), findsOneWidget);
    expect(find.text('https://b23.tv/example'), findsOneWidget);
  });

  testWidgets('storage modes, picker cancellation and maintenance controls', (
    tester,
  ) async {
    final api = FakeApi();
    await openApp(tester, api);
    await tester.tap(find.text('设置').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('存储与文件'));
    await tester.pumpAndSettle();
    expect(find.text('公共媒体目录（推荐，相册可见）').hitTestable(), findsOneWidget);
    expect(api.calls.where((c) => c.$1 == 'storageStats'), hasLength(1));
    await tester.tap(find.text('自定义目录'));
    await tester.pumpAndSettle();
    expect(api.calls.last.$1, 'pickCustomDirectory');
    expect(api.calls.where((c) => c.$1 == 'updateSettings'), isEmpty);
    await tester.tap(find.text('应用专属目录'));
    await tester.pumpAndSettle();
    expect(api.calls.last.$2, {'key': 'storageMode', 'value': 'private'});
    expect(find.text('导出应用目录中的旧文件到公共相册'), findsOneWidget);
    expect(find.text('清理临时文件与缓存'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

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
  testWidgets('settings shows all eight categories and opens short subpage', (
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
      '隐私与安全',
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
      await tester.tap(find.byTooltip('更多操作').hitTestable().first);
      await tester.pumpAndSettle();
      expect(find.byType(CommonPopupMenu), findsOneWidget);
      await tester.tap(find.text('分享'));
      await tester.pumpAndSettle();
      expect(api.calls.last.$2, {'id': 1, 'action': 'share'});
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
      expect(find.text('分享'), findsOneWidget);
      expect(find.text('删除'), findsOneWidget);
      expect(api.calls, isEmpty);
      await tester.tapAt(const Offset(10, 500));
      await tester.pumpAndSettle();
      expect(find.text('打开所在文件夹'), findsNothing);
      expect(api.calls, isEmpty);
    },
  );
  testWidgets(
    'history indicator stretches, rebounds and tracks a reversed drag',
    (tester) async {
      await openApp(tester, FakeApi());
      await tester.tap(find.text('历史').last);
      await tester.pumpAndSettle();
      final pill = find.byKey(const ValueKey('history-indicator'));
      final rest = tester.getRect(pill);
      await tester.tap(find.text('视频').hitTestable());
      await tester.pump();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 60));
      final moving = tester.getRect(pill);
      expect(moving.width, greaterThan(rest.width * 1.15));
      expect(moving.height, lessThan(rest.height));
      await tester.pump(const Duration(milliseconds: 140));
      expect(tester.getSize(pill).width, lessThan(rest.width));
      await tester.pumpAndSettle();
      final video = tester.getRect(pill);
      expect(video.width, closeTo(rest.width, .1));
      expect(video.center.dx, closeTo(tester.getCenter(find.text('视频')).dx, 1));

      final gesture = await tester.startGesture(const Offset(240, 420));
      await gesture.moveBy(const Offset(-30, 0));
      await gesture.moveBy(const Offset(-100, 0));
      await tester.pump();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 70));
      expect(tester.getCenter(pill).dx, greaterThan(video.center.dx));
      await gesture.moveBy(const Offset(110, 0));
      await tester.pump(const Duration(milliseconds: 100));
      await gesture.up();
      await tester.pumpAndSettle();
      expect(tester.getRect(pill).center.dx, closeTo(video.center.dx, 1));
      expect(tester.getSize(pill).width, closeTo(rest.width, .1));
    },
  );

  testWidgets('history swipes and filter taps share the same selection', (
    tester,
  ) async {
    final api = FakeApi();
    api.rows.addAll([
      {...api.rows.first, 'id': 2, 'title': '相册样本', 'mediaKind': 'GALLERY'},
      {...api.rows.first, 'id': 3, 'title': '音乐样本', 'isAudio': true},
    ]);
    await openApp(tester, api);
    await tester.tap(find.text('历史').last);
    await tester.pumpAndSettle();

    String selected() => tester
        .widget<ScrollingSegments<String>>(
          find.byType(ScrollingSegments<String>),
        )
        .value;
    Future<void> swipe(double dx) async {
      await tester.dragFrom(const Offset(195, 470), Offset(dx, 0));
      await tester.pumpAndSettle();
    }

    expect(selected(), 'all');
    expect(find.text('相册样本'), findsOneWidget);
    await swipe(260);
    expect(selected(), 'all');
    await tester.drag(find.text('测试视频'), const Offset(-260, 0));
    await tester.pumpAndSettle();
    expect(selected(), 'video');
    expect(find.text('测试视频'), findsOneWidget);
    expect(find.text('相册样本'), findsNothing);
    expect(find.text('音乐样本'), findsNothing);
    await swipe(-260);
    expect(selected(), 'gallery');
    expect(find.text('相册样本'), findsOneWidget);
    expect(find.text('测试视频'), findsNothing);
    await swipe(260);
    expect(selected(), 'video');
    await tester.tap(find.text('图集').hitTestable());
    await tester.pumpAndSettle();
    expect(selected(), 'gallery');
    await swipe(-260);
    expect(selected(), 'audio');
    expect(find.text('音乐样本'), findsOneWidget);
    await swipe(-260);
    expect(selected(), 'completed');
    await swipe(-260);
    expect(selected(), 'failed');
    expect(find.text('失败').hitTestable(), findsOneWidget);
    expect(find.text('暂无失败记录'), findsOneWidget);
    await swipe(-260);
    expect(selected(), 'failed');
    api.rows.first['status'] = 'failed';
    api.historyRevision.value++;
    await tester.pumpAndSettle();
    expect(selected(), 'failed');
    expect(find.text('测试视频'), findsOneWidget);
    await swipe(260);
    expect(selected(), 'completed');
    expect(find.text('相册样本'), findsOneWidget);
    expect(api.calls.where((c) => c.$1 == 'historyAction'), isEmpty);
  });

  testWidgets('history keeps the search query when swiping empty results', (
    tester,
  ) async {
    final api = FakeApi();
    api.rows.add({
      ...api.rows.first,
      'id': 2,
      'title': '相册样本',
      'mediaKind': 'GALLERY',
    });
    await openApp(tester, api);
    await tester.tap(find.text('历史').last);
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('搜索').hitTestable().first);
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField).hitTestable().first, '相册');
    await tester.pump(const Duration(milliseconds: 250));
    await tester.pumpAndSettle();
    await tester.dragFrom(const Offset(195, 340), const Offset(-260, 0));
    await tester.pumpAndSettle();
    expect(find.text('没有匹配的记录'), findsOneWidget);
    await tester.dragFrom(const Offset(195, 340), const Offset(-260, 0));
    await tester.pumpAndSettle();
    expect(find.text('相册样本'), findsOneWidget);
    expect(find.text('相册'), findsOneWidget);
    expect(find.text('测试视频'), findsNothing);
  });

  testWidgets('vertical history scroll stays with its category', (
    tester,
  ) async {
    final api = FakeApi();
    api.rows.addAll(
      List.generate(
        30,
        (i) => {...api.rows.first, 'id': i + 2, 'title': '记录 $i'},
      ),
    );
    await openApp(tester, api);
    await tester.tap(find.text('历史').last);
    await tester.pumpAndSettle();
    await tester.dragFrom(const Offset(195, 600), const Offset(-16, -380));
    await tester.pumpAndSettle();
    expect(find.text('测试视频').hitTestable(), findsNothing);
    expect(find.text('全部').hitTestable(), findsOneWidget);
    await tester.dragFrom(const Offset(195, 400), const Offset(-260, 0));
    await tester.pumpAndSettle();
    expect(find.text('测试视频').hitTestable(), findsOneWidget);
    await tester.dragFrom(const Offset(195, 400), const Offset(260, 0));
    await tester.pumpAndSettle();
    expect(find.text('测试视频').hitTestable(), findsNothing);
  });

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

  testWidgets('about page shows disclaimer and open source notices', (
    tester,
  ) async {
    await openApp(tester, FakeApi());
    await tester.tap(find.text('设置').last);
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.text('关于与开源'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('关于与开源'));
    await tester.pumpAndSettle();
    expect(find.text('关于与开源'), findsWidgets);
    expect(find.text('免责声明'), findsOneWidget);
    expect(find.textContaining('仅用于技术学习与个人合法内容管理'), findsOneWidget);
    expect(find.text('FlClash'), findsOneWidget);
    expect(find.text('查看开源许可证'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('failed collection keeps retryFailedItems and retry on one row', (
    tester,
  ) async {
    final api = FakeApi();
    api.tasks.value = [
      {
        'taskId': 'x-fail',
        'title': 'X 长文图集',
        'status': 'failed',
        'site': 'Twitter',
        'detail': 'X 全部资源下载失败',
        'isCollection': true,
        'actions': ['retry', 'retryFailedItems', 'remove'],
      },
    ];
    await openApp(tester, api);
    final retryFailedRect = tester.getRect(find.text('仅重试失败项').hitTestable());
    final retryRect = tester.getRect(find.text('重试').hitTestable());
    expect(retryFailedRect.center.dy, closeTo(retryRect.center.dy, 2));
    expect(retryRect.left, greaterThan(retryFailedRect.right));
  });

  testWidgets('storage modes occupy proper start/middle/end card positions and floating notice', (
    tester,
  ) async {
    final api = _EmptyStorageApi();
    await openApp(tester, api);
    await tester.tap(find.text('设置').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('存储与文件'));
    await tester.pumpAndSettle();
    ItemPosition? posOf(String label) => ItemPositionProvider.of(
      tester.element(find.text(label)),
    )?.position;
    expect(posOf('公共媒体目录（推荐，相册可见）'), ItemPosition.start);
    expect(posOf('应用专属目录'), ItemPosition.middle);
    expect(posOf('自定义目录'), ItemPosition.end);

    await tester.ensureVisible(find.text('导出应用目录中的旧文件到公共相册'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('导出应用目录中的旧文件到公共相册'));
    await tester.pumpAndSettle();
    expect(api.calls.where((c) => c.$1 == 'exportPrivateDownloads'), isEmpty);
    expect(find.text('应用目录中没有需要导出的文件'), findsOneWidget);
    final snackBar = tester.widget<SnackBar>(find.byType(SnackBar));
    expect(snackBar.behavior, SnackBarBehavior.floating);
  });

  testWidgets(
    'history cards unify surface style, show concise metadata and expose retry for failures',
    (tester) async {
      final year = DateTime.now().year;
      final api = FakeApi();
      api.rows
        ..clear()
        ..addAll([
          {
            'id': 10,
            'taskId': 'ok',
            'title': '高清测试视频',
            'status': 'completed',
            'mediaKind': 'VIDEO',
            'site': 'Douyin',
            'quality': '1080',
            'fileFormat': 'mp4',
            'fileSize': 1500000,
            'downloadTime': '$year-12-25 12:53:45',
            'fileExists': true,
            'associatedFiles': ['/downloads/ok.mp4'],
          },
          {
            'id': 11,
            'taskId': 'missing',
            'title': '已删视频',
            'status': 'completed',
            'mediaKind': 'VIDEO',
            'site': 'Bilibili',
            'quality': 'best',
            'fileFormat': 'mp4',
            'fileSize': 500000,
            'downloadTime': '$year-12-24 08:15:30',
            'fileExists': false,
            'associatedFiles': <String>[],
          },
          {
            'id': 12,
            'taskId': 'fail',
            'title': '失败视频',
            'status': 'failed',
            'mediaKind': 'VIDEO',
            'site': 'Twitter',
            'fileSize': 0,
            'downloadTime': '$year-12-25 12:54:10',
            'fileExists': false,
            'error': '网络连接超时',
            'associatedFiles': <String>[],
          },
        ]);
      await openApp(tester, api);
      await tester.tap(find.text('历史').last);
      await tester.pumpAndSettle();

      final completedCard = find.ancestor(
        of: find.text('高清测试视频'),
        matching: find.byType(SurfaceCard),
      );
      expect(tester.widget<SurfaceCard>(completedCard).glass, isFalse);
      expect(find.text('Douyin · 1080p MP4'), findsOneWidget);
      expect(find.textContaining('12-25 12:53'), findsOneWidget);
      expect(find.textContaining('12:53:45'), findsNothing);
      expect(find.textContaining('文件已移除'), findsOneWidget);
      expect(find.text('网络连接超时'), findsOneWidget);

      await tester.tap(find.text('重试').hitTestable());
      await tester.pumpAndSettle();
      expect(api.calls.last.$1, 'historyAction');
      expect(api.calls.last.$2, {'id': 12, 'action': 'retry'});
    },
  );
}

class _EmptyStorageApi extends FakeApi {
  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    await super.call<T>(method, args);
    if (method == 'storageStats') {
      return {
        'freeBytes': 25 * 1024 * 1024 * 1024,
        'totalBytes': 128 * 1024 * 1024 * 1024,
        'privateCount': 0,
        'privateBytes': 0,
        'tempBytes': 1024 * 1024,
      } as T;
    }
    return null;
  }
}
