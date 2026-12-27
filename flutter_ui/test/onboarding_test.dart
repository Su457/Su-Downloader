import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/app_widgets.dart';
import 'package:flutter_ui/pages/download_page.dart';
import 'package:flutter_ui/pages/onboarding_page.dart';
import 'package:flutter_ui/pages/share_page.dart';

import 'widget_test.dart' show FakeApi, openApp;

class _OnboardingApi extends FakeApi {
  _OnboardingApi() {
    settings.value = {
      ...settings.value,
      'onboardingCompleted': false,
      'storageMode': 'public',
    };
  }

  bool notifications = false;

  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    await super.call<T>(method, args);
    if (method == 'updateSettings') {
      settings.value = {...settings.value, args.text('key'): args['value']};
    }
    if (method == 'requestNotifications') notifications = true;
    if (method == 'notificationStatus' || method == 'requestNotifications') {
      return notifications as T;
    }
    return null;
  }

  Iterable<Data> argumentsFor(String method) =>
      calls.where((call) => call.$1 == method).map((call) => call.$2);
}

Future<void> _tap(WidgetTester tester, String label) async {
  await tester.tap(find.text(label));
  await tester.pumpAndSettle();
}

void main() {
  testWidgets('first launch saves storage and asks for notifications on demand', (
    tester,
  ) async {
    final api = _OnboardingApi();
    await openApp(tester, api);
    expect(find.byType(OnboardingPage), findsOneWidget);
    expect(find.byType(DownloadPage), findsNothing);
    expect(find.text('欢迎使用 Su Downloader'), findsOneWidget);

    await _tap(tester, '下一步');
    expect(find.text('设置默认保存位置'), findsOneWidget);
    await _tap(tester, '应用专属目录');
    expect(api.argumentsFor('updateSettings').single, {
      'key': 'storageMode',
      'value': 'private',
    });
    expect(find.text('跳过'), findsOneWidget);

    await _tap(tester, '下一步');
    expect(find.text('通知与后台下载'), findsOneWidget);
    expect(find.text('尚未开启通知'), findsOneWidget);
    expect(api.argumentsFor('notificationStatus'), hasLength(1));
    expect(api.argumentsFor('requestNotifications'), isEmpty);
    await _tap(tester, '开启进度通知');
    expect(api.argumentsFor('requestNotifications').single, {
      'openSettingsIfDenied': true,
    });
    expect(api.argumentsFor('notificationStatus'), hasLength(2));
    expect(find.text('已开启通知'), findsOneWidget);

    await _tap(tester, '开始使用');
    expect(api.argumentsFor('updateSettings').last, {
      'key': 'onboardingCompleted',
      'value': true,
    });
    expect(find.byType(OnboardingPage), findsNothing);
    expect(find.byType(DownloadPage), findsOneWidget);
  });

  testWidgets('skip goes straight to downloads without a permission request', (
    tester,
  ) async {
    final api = _OnboardingApi();
    await openApp(tester, api);
    await _tap(tester, '跳过');
    expect(api.argumentsFor('updateSettings').single, {
      'key': 'onboardingCompleted',
      'value': true,
    });
    expect(api.argumentsFor('requestNotifications'), isEmpty);
    expect(find.byType(OnboardingPage), findsNothing);
    expect(find.byType(DownloadPage), findsOneWidget);
  });

  testWidgets('canceling the directory picker preserves the default', (
    tester,
  ) async {
    final api = _OnboardingApi();
    await openApp(tester, api);
    await _tap(tester, '下一步');
    await _tap(tester, '自定义目录');
    expect(api.argumentsFor('pickCustomDirectory'), hasLength(1));
    expect(api.argumentsFor('updateSettings'), isEmpty);
    await _tap(tester, '下一步');
    await _tap(tester, '上一步');
    expect(find.text('设置默认保存位置'), findsOneWidget);
    await _tap(tester, '下一步');
    await _tap(tester, '跳过');
    expect(api.argumentsFor('requestNotifications'), isEmpty);
    expect(find.byType(DownloadPage), findsOneWidget);
  });

  testWidgets('system pause links to background guide, manual pause does not', (
    tester,
  ) async {
    final api = _OnboardingApi();
    api.settings.value = {...api.settings.value, 'onboardingCompleted': true};
    final task = {
      'taskId': 'first',
      'status': 'paused',
      'title': '作品',
      'actions': ['resume'],
    };
    api.tasks.value = [task];
    await openApp(tester, api);
    expect(find.text('后台运行设置'), findsNothing);
    api.tasks.value = [
      {...task, 'pausedBySystem': true},
    ];
    await tester.pumpAndSettle();
    await _tap(tester, '后台运行设置');
    expect(api.argumentsFor('romKeepAliveGuide'), hasLength(1));
  });

  testWidgets('first launch via /share bypasses onboarding', (tester) async {
    tester.platformDispatcher.defaultRouteNameTestValue = SharePage.route;
    addTearDown(tester.platformDispatcher.clearDefaultRouteNameTestValue);
    final api = _OnboardingApi();
    api.share.value = {
      'urls': ['https://b23.tv/one'],
      'directory': '公共媒体目录',
      'notifications': false,
    };
    await openApp(tester, api);
    expect(find.byType(SharePage), findsOneWidget);
    expect(find.byType(OnboardingPage), findsNothing);
    expect(find.byType(DownloadPage), findsNothing);
    expect(api.argumentsFor('updateSettings'), isEmpty);
    expect(api.argumentsFor('requestNotifications'), isEmpty);
  });
}
