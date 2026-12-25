import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/app_widgets.dart';

import 'widget_test.dart' show FakeApi, openApp;

class EnqueueApi extends FakeApi {
  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    calls.add((method, Map.of(args)));
    if (method == 'enqueue') return 'new-task' as T;
    return null;
  }
}

class ClipboardApi extends FakeApi {
  static const url = 'https://b23.tv/test';
  static const shareText = '分享文案 $url 复制打开';

  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    if (method != 'clipboard') return super.call<T>(method, args);
    calls.add((method, args));
    return (args.flag('linkOnly') ? url : shareText) as T;
  }
}

Future<void> openNewTask(WidgetTester tester, FakeApi api) async {
  await openApp(tester, api);
  await tester.tap(find.text('新建下载').hitTestable().first);
  await tester.pumpAndSettle();
  if (api.parsing.value['parsed'] != null) {
    // Result height remains user-controlled; expand manually for option tests.
    await tester.drag(find.text('选择下载内容'), const Offset(0, -320));
    await tester.pumpAndSettle();
  }
}

void main() {
  testWidgets('disabled clipboard detection still permits manual paste', (
    tester,
  ) async {
    final api = ClipboardApi();
    api.settings.value = {...api.settings.value, 'clipboardAutoDetect': false};
    await openNewTask(tester, api);
    await tester.pump(const Duration(seconds: 1));
    final reads = api.calls.where((call) => call.$1 == 'clipboard');
    expect(reads, isEmpty);
    expect(find.text('检测到剪贴板链接'), findsNothing);

    await tester.tap(find.text('粘贴'));
    await tester.pumpAndSettle();
    expect(reads.single.$2, isEmpty);
    final field = find.byType(TextField).hitTestable().first;
    expect(tester.widget<TextField>(field).controller!.text, ClipboardApi.shareText);
  });

  testWidgets('clipboard suggestion fills only the extracted link', (
    tester,
  ) async {
    final api = ClipboardApi();
    await openNewTask(tester, api);
    await tester.pump(const Duration(milliseconds: 500));
    await tester.pumpAndSettle();

    final field = find.byType(TextField).hitTestable().first;
    expect(tester.widget<TextField>(field).controller!.text, isEmpty);
    expect(find.text('检测到剪贴板链接'), findsOneWidget);
    expect(find.text('b23.tv'), findsOneWidget);
    expect(api.calls.where((call) => call.$1 == 'clipboard'), hasLength(1));

    await tester.tap(find.text('填入'));
    await tester.pumpAndSettle();
    expect(tester.widget<TextField>(field).controller!.text, ClipboardApi.url);
    expect(api.calls.last.$1, 'replaceUrl');
    expect(api.calls.last.$2, {'url': ClipboardApi.url});
    expect(find.text('检测到剪贴板链接'), findsNothing);
  });

  testWidgets('existing link skips detection and paste still reads full text', (
    tester,
  ) async {
    final api = ClipboardApi();
    api.parsing.value = {'url': 'https://example.test/draft'};
    await openNewTask(tester, api);
    await tester.pump(const Duration(milliseconds: 500));
    expect(api.calls.where((call) => call.$1 == 'clipboard'), isEmpty);

    await tester.tap(find.text('粘贴'));
    await tester.pumpAndSettle();
    final field = find.byType(TextField).hitTestable().first;
    expect(
      tester.widget<TextField>(field).controller!.text,
      ClipboardApi.shareText,
    );
    expect(find.text('检测到剪贴板链接'), findsNothing);
  });

  testWidgets('normalized link returns to the field when parsing starts', (
    tester,
  ) async {
    final api = FakeApi();
    await openNewTask(tester, api);
    final field = find.byType(TextField).hitTestable().first;
    await tester.enterText(field, '分享文案 https://b23.tv/test 复制打开');
    await tester.tap(find.text('解析并选择'));
    await tester.pump();
    api.parsing.value = {
      'url': 'https://b23.tv/test',
      'generation': 2,
      'parsing': true,
    };
    await tester.pump(const Duration(milliseconds: 150));
    expect(
      tester.widget<TextField>(field).controller!.text,
      'https://b23.tv/test',
    );
    expect(find.byTooltip('停止解析'), findsOneWidget);
    api.parsing.value = {'url': 'https://b23.tv/test', 'generation': 2};
    await tester.pumpAndSettle();
  });

  testWidgets('live collection default reaches native enqueue as SMART', (
    tester,
  ) async {
    final api = EnqueueApi();
    api.parsing.value = {
      'generation': 3,
      'url': 'https://v.douyin.com/test',
      'parsed': {
        'title': '混合实况',
        'mediaKind': 'MIXED_GALLERY',
        'downloadBackend': 'DOUYIN_GALLERY',
        'imageCount': 2,
        'motionCount': 1,
      },
    };
    await openNewTask(tester, api);
    expect(find.text('2 张图片 · 1 张实况'), findsOneWidget);
    expect(find.text('预估 0 B'), findsNothing);
    await tester.tap(find.text('智能下载 2 项内容'));
    await tester.pumpAndSettle();
    final queued = api.calls.singleWhere((c) => c.$1 == 'enqueue').$2;
    expect(queued['generation'], 3);
    expect(dataOf(queued['options'])['gallerySelection'], 'SMART');
  });

  testWidgets('X mixed-media preview shows counts and no live-photo option', (
    tester,
  ) async {
    final api = EnqueueApi();
    api.parsing.value = {
      'generation': 4,
      'url': 'https://x.com/example/status/1',
      'parsed': {
        'title': '混合媒体',
        'mediaKind': 'MIXED_MEDIA',
        'downloadBackend': 'TWITTER_MEDIA',
        'imageCount': 3,
        'videoCount': 1,
      },
    };
    await openNewTask(tester, api);
    expect(find.text('3 张图片 · 1 个视频'), findsOneWidget);
    expect(find.text('全部图片和视频'), findsOneWidget);
    expect(find.text('实况照片'), findsNothing);
    await tester.tap(find.text('下载全部 4 项内容'));
    await tester.pumpAndSettle();
    expect(
      dataOf(
        api.calls.singleWhere((c) => c.$1 == 'enqueue').$2['options'],
      )['gallerySelection'],
      'ALL',
    );
  });
  testWidgets('X GIF selection hides video quality and queues only GIFs', (
    tester,
  ) async {
    final api = EnqueueApi();
    api.parsing.value = {
      'generation': 5,
      'url': 'https://x.com/example/status/2',
      'parsed': {
        'title': '动图混排',
        'mediaKind': 'MIXED_MEDIA',
        'downloadBackend': 'TWITTER_MEDIA',
        'imageCount': 1,
        'videoCount': 1,
        'gifCount': 2,
      },
    };
    await openNewTask(tester, api);
    expect(find.text('1 张图片 · 1 个视频 · 2 个 GIF'), findsOneWidget);
    expect(find.text('下载全部 4 项内容'), findsOneWidget);
    expect(find.text('清晰度'), findsOneWidget);
    await tester.tap(find.text('下载内容'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('仅 GIF'));
    await tester.pumpAndSettle();
    expect(find.text('清晰度'), findsNothing);
    await tester.tap(find.text('下载 2 个 GIF'));
    await tester.pumpAndSettle();
    final queued = api.calls.singleWhere((call) => call.$1 == 'enqueue').$2;
    expect(dataOf(queued['options'])['gallerySelection'], 'GIF_ONLY');
  });

  testWidgets('history body opens details and leaves playback to the cover', (
    tester,
  ) async {
    final api = FakeApi();
    api.rows.first.addAll({
      'url': 'https://example.test/video',
      'savePath': '/downloads/video.mp4',
      'quality': '1080',
      'fileFormat': 'mp4',
    });
    await openApp(tester, api);
    await tester.tap(find.text('历史').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('测试视频'));
    await tester.pumpAndSettle();
    expect(find.text('历史详情'), findsOneWidget);
    expect(find.text('格式：MP4'), findsOneWidget);
    expect(find.text('https://example.test/video'), findsOneWidget);
    expect(api.calls.where((c) => c.$1 == 'historyAction'), isEmpty);
  });

  testWidgets(
    'history context menu opens below and keeps its card during dismissal',
    (tester) async {
      final api = FakeApi();
      await openApp(tester, api);
      await tester.tap(find.text('历史').last);
      await tester.pumpAndSettle();
      final card = find
          .ancestor(
            of: find.text('测试视频'),
            matching: find.byType(ContextMenuRegion),
          )
          .first;
      final rect = tester.getRect(card);
      await tester.longPress(find.text('测试视频'));
      await tester.pumpAndSettle();
      expect(
        tester.getRect(find.byType(CommonPopupMenu)).top,
        greaterThanOrEqualTo(rect.bottom),
      );
      await tester.tapAt(const Offset(10, 600));
      for (var i = 0; i < 15; i++) {
        await tester.pump(const Duration(milliseconds: 20));
        expect(find.text('测试视频'), findsOneWidget);
        final opacity = find.ancestor(
          of: find.text('测试视频'),
          matching: find.byType(Opacity),
        );
        for (final widget in tester.widgetList<Opacity>(opacity)) {
          expect(widget.opacity, greaterThan(0));
        }
      }
      await tester.pumpAndSettle();
      expect(find.byType(CommonPopupMenu), findsNothing);
      expect(api.calls.where((c) => c.$1 == 'historyAction'), isEmpty);
    },
  );

  testWidgets('download context menu also prefers below its card', (
    tester,
  ) async {
    final api = FakeApi();
    api.tasks.value = [
      {
        'taskId': 'done',
        'title': '下载菜单测试',
        'status': 'completed',
        'site': 'Bilibili',
        'actions': ['retry', 'open', 'folder'],
      },
    ];
    await openApp(tester, api);
    final card = find
        .ancestor(
          of: find.text('下载菜单测试'),
          matching: find.byType(ContextMenuRegion),
        )
        .first;
    final rect = tester.getRect(card);
    await tester.longPress(find.text('下载菜单测试'));
    await tester.pumpAndSettle();
    expect(
      tester.getRect(find.byType(CommonPopupMenu)).top,
      greaterThanOrEqualTo(rect.bottom),
    );
    expect(api.calls.where((c) => c.$1 == 'taskAction'), isEmpty);
  });

  testWidgets('updated history records withdraw their old menu', (
    tester,
  ) async {
    final api = FakeApi();
    await openApp(tester, api);
    await tester.tap(find.text('历史').last);
    await tester.pumpAndSettle();
    await tester.longPress(find.text('测试视频'));
    await tester.pumpAndSettle();
    api.rows.first['status'] = 'failed';
    api.historyRevision.value++;
    await tester.pumpAndSettle();
    expect(find.byType(CommonPopupMenu), findsNothing);
    expect(api.calls.where((c) => c.$1 == 'historyAction'), isEmpty);
  });

  testWidgets('download content quality and format all use popup selection', (
    tester,
  ) async {
    final api = EnqueueApi();
    api.parsing.value = {
      'generation': 5,
      'url': 'https://example.test/video',
      'parsed': {
        'title': '视频选项',
        'mediaKind': 'VIDEO',
        'downloadBackend': 'YTDLP',
      },
    };
    await openNewTask(tester, api);
    await tester.tap(find.text('清晰度'));
    await tester.pumpAndSettle();
    expect(find.byType(CommonPopupMenu), findsOneWidget);
    await tester.tap(find.text('1080p'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('下载内容'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('音频').hitTestable().last);
    await tester.pumpAndSettle();
    expect(find.text('清晰度'), findsNothing);
    await tester.tap(find.text('格式'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('FLAC'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('开始下载'));
    await tester.pumpAndSettle();
    final options = dataOf(
      api.calls.singleWhere((c) => c.$1 == 'enqueue').$2['options'],
    );
    expect(options['contentType'], 'AUDIO');
    expect(options['format'], 'flac');
  });

  testWidgets(
    'settings choice uses a popup and writes the chosen native value',
    (tester) async {
      final api = FakeApi();
      await openApp(tester, api);
      await tester.tap(find.text('设置').last);
      await tester.pumpAndSettle();
      await tester.tap(find.text('下载偏好'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('默认清晰度'));
      await tester.pumpAndSettle();
      expect(find.byType(CommonPopupMenu), findsOneWidget);
      await tester.tap(find.text('1080p'));
      await tester.pumpAndSettle();
      expect(
        api.calls.where(
          (c) =>
              c.$1 == 'updateSettings' &&
              c.$2['key'] == 'defaultQuality' &&
              c.$2['value'] == '1080',
        ),
        hasLength(1),
      );
    },
  );

  testWidgets('short setting editor fits content just above the keyboard', (
    tester,
  ) async {
    final api = FakeApi();
    api.settings.value = {
      ...api.settings.value,
      'proxyEnabled': true,
      'proxyUrl': '127.0.0.1:2080',
    };
    await openApp(tester, api);
    await tester.tap(find.text('设置').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('网络与登录'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('代理地址'));
    await tester.pumpAndSettle();
    tester.view.viewInsets = const FakeViewPadding(bottom: 300);
    addTearDown(tester.view.resetViewInsets);
    await tester.pumpAndSettle();
    final field = find.byType(TextField).hitTestable().first;
    final rect = tester.getRect(field);
    expect(rect.bottom, lessThanOrEqualTo(544));
    expect(544 - rect.bottom, lessThan(140));
    expect(tester.takeException(), isNull);
  });
  testWidgets('appearance search reaches the inline glass section', (
    tester,
  ) async {
    await openApp(tester, FakeApi());
    await tester.tap(find.text('设置').last);
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('搜索').hitTestable().first);
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField).hitTestable().first, '玻璃效果');
    await tester.pumpAndSettle();
    await tester.tap(find.text('玻璃效果').hitTestable().first);
    await tester.pumpAndSettle();
    expect(find.text('玻璃效果').hitTestable(), findsOneWidget);
    expect(find.text('材质与切换'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('small phone and larger text retain access to all settings', (
    tester,
  ) async {
    final api = FakeApi();
    api.settings.value = {...api.settings.value, 'textScale': '1.3'};
    await openApp(tester, api);
    tester.view.physicalSize = const Size(320, 720);
    await tester.pumpAndSettle();
    await tester.tap(find.text('设置').last);
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.text('引擎与高级'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('引擎与高级').hitTestable().first);
    await tester.pumpAndSettle();
    expect(find.text('启动时自动更新 yt-dlp'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
