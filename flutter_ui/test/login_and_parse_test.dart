import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/app_widgets.dart';
import 'package:flutter_ui/pages/login_page.dart';

import 'widget_test.dart' show FakeApi, openApp;

class _SiteApi extends FakeApi {
  final sites = <Data>[
    {'name': 'X', 'status': 'expired', 'expiresAt': 1700000000},
    {'name': 'Bilibili', 'status': 'expiring', 'expiresAt': 1800000000},
    {'name': 'YouTube', 'status': 'incomplete'},
    {'name': '抖音', 'status': 'valid'},
    {'name': '小红书', 'status': 'valid'},
    {
      'name': 'demo.example',
      'domain': 'demo.example',
      'status': 'unverified',
      'custom': true,
    },
  ];

  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    await super.call<T>(method, args);
    if (method == 'loginSites') return sites as T;
    if (method == 'clearSiteCookies') {
      final row = sites.singleWhere((s) => s['name'] == args['site']);
      row['status'] = 'missing';
      row.remove('expiresAt');
      return true as T;
    }
    return null;
  }
}

void main() {
  testWidgets('credential warnings, cancel, scoped clear and refresh', (
    tester,
  ) async {
    final api = _SiteApi();
    await openApp(tester, api);
    await tester.tap(find.text('设置').last);
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.text('账号与登录'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('账号与登录'));
    await tester.pumpAndSettle();
    expect(find.text('1 个已过期 · 1 个即将到期'), findsOneWidget);
    expect(find.text('抖音自动获取 Cookie'), findsNothing);
    expect(find.textContaining('解锁高清优先'), findsOneWidget);
    expect(find.textContaining('解锁 1080p 高码率'), findsOneWidget);
    expect(find.text('凭证已过期'), findsOneWidget);
    expect(find.text('7 天内到期'), findsOneWidget);
    expect(find.text('凭证不完整'), findsOneWidget);
    expect(find.textContaining('到期时间'), findsNWidgets(2));
    await tester.tap(find.byTooltip('清除 X 的凭证'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('取消'));
    await tester.pumpAndSettle();
    expect(api.calls.where((c) => c.$1.startsWith('clear')), isEmpty);
    await tester.tap(find.byTooltip('清除 X 的凭证'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('清除').last);
    await tester.pumpAndSettle();
    expect(api.calls.where((c) => c.$1 == 'clearSiteCookies').single.$2, {
      'site': 'X',
    });
    expect(api.calls.where((c) => c.$1 == 'clearCookies'), isEmpty);
    expect(find.text('凭证已过期'), findsNothing);
    expect(find.text('7 天内到期'), findsOneWidget);
    await tester.drag(find.text('Bilibili'), const Offset(0, -420));
    await tester.pumpAndSettle();
    expect(find.text('demo.example'), findsOneWidget);
    expect(find.text('本地检查通过'), findsNWidgets(2));
    expect(find.text('已保存，未验证'), findsOneWidget);
    await tester.tap(find.byTooltip('重新检查凭证'));
    await tester.pumpAndSettle();
    expect(api.calls.last.$1, 'loginSites');
    await tester.ensureVisible(find.text('1 个即将到期'));
    await tester.pumpAndSettle();
    expect(find.text('1 个即将到期'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('global credential removal requires confirmation and reloads sites', (tester) async {
    final api = _SiteApi();
    await openApp(tester, api);
    await tester.tap(find.text('设置').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('账号与登录'));
    await tester.pumpAndSettle();
    final clear = find.text('清除所有登录凭证');
    await tester.ensureVisible(clear);
    await tester.pumpAndSettle();
    await tester.tap(clear);
    await tester.pumpAndSettle();
    await tester.tap(find.text('取消'));
    await tester.pumpAndSettle();
    expect(api.calls.where((c) => c.$1 == 'clearCookies'), isEmpty);
    await tester.tap(clear);
    await tester.pumpAndSettle();
    await tester.tap(find.text('清除').last);
    await tester.pumpAndSettle();
    expect(api.calls.where((c) => c.$1 == 'clearCookies').single.$2, isEmpty);
    expect(api.calls.last.$1, 'loginSites');
  });

  Future<FakeApi> showError(
    WidgetTester tester,
    String kind, {
    String? site,
  }) async {
    final api = FakeApi();
    api.parsing.value = {
      'url': 'https://b23.tv/sample',
      'generation': 2,
      'error': 'technical details',
      'diagnosis': {'kind': kind, 'site': site, 'canOpen': true},
    };
    await openApp(tester, api);
    await tester.tap(find.text('解析失败，点击查看'));
    await tester.pumpAndSettle();
    return api;
  }

  testWidgets('login keeps gestures in WebView and closes only after saving', (
    tester,
  ) async {
    final messenger = tester.binding.defaultBinaryMessenger;
    late MethodChannel login;
    var maxPointers = 0;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (
      call,
    ) async {
      if (call.method == 'create') {
        final args = call.arguments as Map;
        login = MethodChannel('com.su.downloader/login/${args['id']}');
        messenger.setMockMethodCallHandler(login, (_) async => null);
        addTearDown(() => messenger.setMockMethodCallHandler(login, null));
        return 1;
      }
      if (call.method == 'touch') {
        final count = (call.arguments as List)[4] as int;
        if (count > maxPointers) maxPointers = count;
      }
      if (call.method == 'resize') return call.arguments;
      return null;
    });
    addTearDown(
      () => messenger.setMockMethodCallHandler(
        SystemChannels.platform_views,
        null,
      ),
    );
    await showError(tester, 'expired', site: 'Bilibili');
    await tester.tap(find.text('重新登录 Bilibili'));
    await tester.pumpAndSettle();
    final web = find.byType(AndroidView);
    expect(tester.widget<AndroidView>(web).creationParams, {
      'site': 'Bilibili',
      'url': '',
    });
    await tester.drag(web, const Offset(240, 0));
    await tester.pumpAndSettle();
    expect(web, findsOneWidget);
    final center = tester.getCenter(web);
    final left = await tester.startGesture(center - const Offset(20, 0));
    final right = await tester.startGesture(center + const Offset(20, 0));
    await left.moveBy(const Offset(-60, 0));
    await right.moveBy(const Offset(60, 0));
    await left.up();
    await right.up();
    await tester.pumpAndSettle();
    expect(maxPointers, 2);

    Future<void> publish(bool saved) async {
      final response = messenger.handlePlatformMessage(
        login.name,
        login.codec.encodeMethodCall(MethodCall('state', {'saved': saved})),
        null,
      );
      await tester.pump(const Duration(seconds: 1));
      await response;
      await tester.pumpAndSettle();
    }

    await publish(false);
    expect(web, findsOneWidget);
    await publish(true);
    expect(web, findsNothing);
    expect(find.text('重新登录 Bilibili'), findsOneWidget);
  });

  testWidgets(
    'expired login offers the site, preserves details and retries without enqueue',
    (tester) async {
      final api = await showError(tester, 'expired', site: 'Bilibili');
      expect(find.text('重新登录 Bilibili'), findsOneWidget);
      expect(find.text('technical details'), findsNothing);
      await tester.tap(find.text('技术详情'));
      await tester.pumpAndSettle();
      expect(find.text('technical details'), findsOneWidget);
      await tester.tap(find.text('重试解析'));
      await tester.pumpAndSettle();
      expect(api.calls.where((c) => c.$1 == 'parse').single.$2, {
        'url': 'https://b23.tv/sample',
        'autoDownload': false,
      });
    },
  );

  testWidgets('network settings are reachable without losing the failed link', (
    tester,
  ) async {
    await showError(tester, 'proxy');
    await tester.tap(find.text('检查代理'));
    await tester.pumpAndSettle();
    expect(find.text('使用代理'), findsOneWidget);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(find.text('https://b23.tv/sample'), findsOneWidget);
  });

  testWidgets(
    'unrecognized login site uses picker, engine update requires confirmation',
    (tester) async {
      final api = await showError(tester, 'login');
      await tester.tap(find.text('选择登录站点'));
      await tester.pumpAndSettle();
      expect(find.byType(LoginPickerPage), findsOneWidget);
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();
      api.parsing.value = {
        ...api.parsing.value,
        'diagnosis': {'kind': 'engine'},
      };
      await tester.pumpAndSettle();
      await tester.tap(find.text('检查引擎更新'));
      await tester.pumpAndSettle();
      expect(api.calls.any((c) => c.$1 == 'updateEngine'), isFalse);
      await tester.tap(find.text('检查更新'));
      await tester.pumpAndSettle();
      expect(api.calls.any((c) => c.$1 == 'updateEngine'), isTrue);
    },
  );

  testWidgets(
    'douyin parse mode defaults to fast and saves HD mode in download preferences',
    (tester) async {
      final api = FakeApi();
      await openApp(tester, api);
      await tester.tap(find.text('设置').last);
      await tester.pumpAndSettle();
      await tester.tap(find.text('下载偏好'));
      await tester.pumpAndSettle();
      expect(find.text('抖音视频解析'), findsOneWidget);
      expect(find.textContaining('登录抖音'), findsOneWidget);
      await tester.tap(find.text('极速优先（720p）'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('高清优先').last);
      await tester.pumpAndSettle();
      expect(api.calls.where((c) => c.$1 == 'updateSettings').single.$2, {
        'key': 'douyinParseMode',
        'value': 'hd',
      });
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.text('下载引擎'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('下载引擎'));
      await tester.pumpAndSettle();
      expect(find.text('抖音视频解析'), findsNothing);
      expect(find.text('yt-dlp 版本与更新'), findsOneWidget);
    },
  );

  testWidgets(
    'new task sheet shows HD reparse only for fast douyin video results',
    (tester) async {
      final api = FakeApi();
      api.parsing.value = {
        'url': 'https://v.douyin.com/QAXvJd9HObI/',
        'generation': 5,
        'parsing': false,
        'parsed': {
          'id': '7667649097540619556',
          'title': '测试抖音视频',
          'uploader': '作者',
          'site': 'Douyin',
          'duration': 22,
          'bestVideoEdge': 720,
          'mediaKind': 'VIDEO',
          'downloadBackend': 'DOUYIN_WEB',
          'douyinFastResult': true,
        },
      };
      await openApp(tester, api);
      await tester.tap(find.text('新建下载').last);
      await tester.pumpAndSettle();
      expect(find.text('当前为极速解析，通常最高 720p'), findsOneWidget);
      expect(find.text('用高清重解析'), findsOneWidget);
      await tester.tap(find.text('用高清重解析'));
      await tester.pumpAndSettle();
      expect(api.calls.where((c) => c.$1 == 'parse').single.$2, {
        'url': 'https://v.douyin.com/QAXvJd9HObI/',
        'autoDownload': false,
        'forceDouyinHd': true,
      });

      api.parsing.value = {
        ...api.parsing.value,
        'parsed': {
          ...dataOf(api.parsing.value['parsed']),
          'url': 'https://www.douyin.com/video/7667649097540619556',
        },
      };
      await tester.pumpAndSettle();
      await tester.tap(find.text('用高清重解析'));
      await tester.pumpAndSettle();
      expect(api.calls.where((c) => c.$1 == 'parse').last.$2, {
        'url': 'https://www.douyin.com/video/7667649097540619556',
        'autoDownload': false,
        'forceDouyinHd': true,
      });

      api.parsing.value = {
        ...api.parsing.value,
        'parsed': {
          ...dataOf(api.parsing.value['parsed']),
          'douyinFastResult': false,
        },
      };
      await tester.pumpAndSettle();
      expect(find.text('用高清重解析'), findsNothing);

      api.parsing.value = {
        ...api.parsing.value,
        'parsed': {
          ...dataOf(api.parsing.value['parsed']),
          'mediaKind': 'GALLERY',
          'downloadBackend': 'DOUYIN_GALLERY',
          'imageCount': 3,
          'douyinFastResult': true,
        },
      };
      await tester.pumpAndSettle();
      expect(find.text('用高清重解析'), findsNothing);
    },
  );
}
