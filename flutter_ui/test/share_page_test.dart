import 'package:dynamic_color/dynamic_color.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/app_widgets.dart';
import 'package:flutter_ui/main.dart';
import 'package:flutter_ui/pages/new_task_sheet.dart';
import 'package:flutter_ui/pages/share_page.dart';

import 'widget_test.dart' show FakeApi;

class _ShareApi extends FakeApi {
  _ShareApi({
    required List<String> urls,
    String directory = '应用专属目录 / Download/Su Downloader',
    bool notifications = true,
    bool accepted = false,
  }) {
    share.value = {
      'urls': urls,
      'directory': directory,
      'notifications': notifications,
      'accepted': accepted,
    };
  }

  bool shareDownloadResult = true;
  String? enqueueResult = 'task-1';

  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    await super.call<T>(method, args);
    if (method == 'shareDownload') return shareDownloadResult as T;
    if (method == 'shareDownloadAll') return (args['urls'] as List).length as T;
    if (method == 'enqueue') return enqueueResult as T;
    return null;
  }
}

Future<void> _openShareApp(WidgetTester tester, _ShareApi api) async {
  tester.platformDispatcher.defaultRouteNameTestValue = SharePage.route;
  addTearDown(tester.platformDispatcher.clearDefaultRouteNameTestValue);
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
  testWidgets('share preview offers an HD upgrade over the saved version', (
    tester,
  ) async {
    const url = 'https://v.douyin.com/upgrade/';
    final api = _ShareApi(urls: const [url]);
    api.settings.value = {...api.settings.value, 'defaultQuality': '720'};
    api.parsing.value = {
      'url': url,
      'generation': 4,
      'parsed': {'site': 'Douyin', 'title': '视频预览', 'mediaKind': 'VIDEO'},
      'duplicate': {
        'source': 'history',
        'downloadTime': '2026-10-22',
        'recordedEdge': 720,
        'currentBestEdge': 2160,
        'fileExists': false,
        'canUpgradeQuality': true,
      },
    };
    await _openShareApp(tester, api);
    await tester.tap(find.text('先预览，选择下载内容'));
    await tester.pumpAndSettle();
    expect(find.text('已下载过低清版本，本次可升级至 2160p'), findsOneWidget);
    expect(find.text('本地文件已移除'), findsOneWidget);
    await tester.tap(find.text('下载高清版本'));
    await tester.pumpAndSettle();
    final args = api.calls.singleWhere((call) => call.$1 == 'enqueue').$2;
    expect(dataOf(args['options']).text('quality'), 'best');
    expect(api.calls.last.$1, 'closeShare');
  });

  testWidgets('preview mode opens a single shared link exactly once', (tester) async {
    const url = 'https://b23.tv/one';
    final api = _ShareApi(urls: const [url]);
    api.settings.value = {...api.settings.value, 'shareMode': 'preview'};
    await _openShareApp(tester, api);

    expect(api.calls.single.$1, 'parse');
    expect(api.calls.single.$2, {'url': url, 'autoDownload': false});
    expect(tester.widget<NewTaskSheet>(find.byType(NewTaskSheet)).sharedUrl, url);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    api.share.value = {...api.share.value, 'notifications': false};
    await tester.pumpAndSettle();
    expect(api.calls.map((c) => c.$1), ['parse', 'cancelParse']);
    expect(find.byType(NewTaskSheet), findsNothing);
  });

  testWidgets('multiple links submit one batch before closing', (tester) async {
    const urls = ['https://b23.tv/one', 'https://youtu.be/two'];
    final api = _ShareApi(urls: urls);
    api.share.value = {...api.share.value, 'mode': 'preview'};
    await _openShareApp(tester, api);
    expect(api.calls, isEmpty);
    await tester.tap(find.text('全部按默认设置下载（2 条）'));
    await tester.pumpAndSettle();
    expect(api.calls.map((c) => c.$1), ['shareDownloadAll', 'closeShare']);
    expect(api.calls.first.$2, {'urls': urls});
  });

  testWidgets('an accepted preview share closes without parsing again', (tester) async {
    final api = _ShareApi(urls: const ['https://b23.tv/one'], accepted: true);
    api.share.value = {...api.share.value, 'mode': 'preview'};
    await _openShareApp(tester, api);
    expect(api.calls.single.$1, 'closeShare');
  });

  testWidgets('share route renders only SharePage without home UI or theme sync', (
    tester,
  ) async {
    final api = _ShareApi(urls: const ['https://v.douyin.com/AbC/']);
    await _openShareApp(tester, api);
    expect(find.byType(SharePage), findsOneWidget);
    expect(find.byType(NavigationDock), findsNothing);
    expect(find.text('下载'), findsNothing);
    expect(find.text('历史'), findsNothing);
    expect(find.text('设置'), findsNothing);
    expect(api.calls.any((c) => c.$1 == 'syncLaunchTheme'), isFalse);
    expect(find.text('抖音作品链接'), findsOneWidget);
    expect(find.text('应用专属目录 / Download/Su Downloader'), findsOneWidget);
    expect(find.text('自动最佳 · MP4'), findsOneWidget);

    await tester.tap(find.text('下载并返回'));
    await tester.pumpAndSettle();
    expect(
      api.calls.map((c) => c.$1).toList(),
      ['shareDownload', 'closeShare'],
    );
    expect(api.calls.first.$2, {'url': 'https://v.douyin.com/AbC/'});
  });

  testWidgets('preview cancels parse when dismissed and closes after enqueue', (
    tester,
  ) async {
    const url = 'https://v.douyin.com/Preview1/';
    final api = _ShareApi(urls: const [url]);
    await _openShareApp(tester, api);

    await tester.tap(find.text('先预览，选择下载内容'));
    await tester.pumpAndSettle();
    expect(api.calls.single.$1, 'parse');
    expect(api.calls.single.$2, {'url': url, 'autoDownload': false});
    expect(find.byType(TextField), findsNothing);
    expect(find.text('按默认设置直接下载'), findsNothing);

    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(api.calls.last.$1, 'cancelParse');
    expect(api.calls.any((c) => c.$1 == 'closeShare'), isFalse);

    api.calls.clear();
    api.parsing.value = {
      'url': url,
      'generation': 3,
      'parsing': false,
      'parsed': {
        'id': '123',
        'title': '测试分享视频',
        'uploader': '作者',
        'site': 'Douyin',
        'duration': 15,
        'mediaKind': 'VIDEO',
        'downloadBackend': 'DOUYIN_WEB',
      },
    };
    await tester.tap(find.text('先预览，选择下载内容'));
    await tester.pumpAndSettle();
    expect(find.text('测试分享视频'), findsOneWidget);
    await tester.tap(find.text('开始下载'));
    await tester.pumpAndSettle();
    expect(api.calls.map((c) => c.$1).toList(), ['parse', 'enqueue', 'closeShare']);
  });

  testWidgets('multiple links ask user to pick and enter preview', (
    tester,
  ) async {
    final api = _ShareApi(
      urls: const ['https://b23.tv/one', 'https://youtu.be/two'],
    );
    await _openShareApp(tester, api);
    expect(find.text('要下载哪个链接？'), findsOneWidget);
    expect(find.text('b23.tv'), findsOneWidget);
    expect(find.text('youtu.be'), findsOneWidget);

    await tester.tap(find.text('b23.tv'));
    await tester.pumpAndSettle();
    expect(api.calls.single.$1, 'parse');
    expect(api.calls.single.$2, {
      'url': 'https://b23.tv/one',
      'autoDownload': false,
    });
  });

  testWidgets('empty links show guidance message', (tester) async {
    final api = _ShareApi(urls: const []);
    await _openShareApp(tester, api);
    expect(find.text('未找到作品链接'), findsOneWidget);
    expect(find.text('返回'), findsOneWidget);
  });
}
