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
  bool grant = true;

  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    await super.call<T>(method, args);
    if (method == 'updateSettings') {
      settings.value = {...settings.value, args.text('key'): args['value']};
    }
    if (method == 'requestNotifications') notifications = grant;
    if (method == 'notificationStatus' || method == 'requestNotifications') {
      return notifications as T;
    }
    return null;
  }

  Iterable<Data> argumentsFor(String method) =>
      calls.where((call) => call.$1 == method).map((call) => call.$2);
}

Future<void> _tap(WidgetTester tester, String label) async {
  final target = find.text(label);
  if (target.hitTestable().evaluate().isEmpty) {
    await tester.ensureVisible(target.first);
    await tester.pumpAndSettle();
  }
  await tester.tap(target.hitTestable().first);
  await tester.pumpAndSettle();
}

void main() {
  testWidgets('fresh installs can start a download without a setup route', (
    tester,
  ) async {
    final api = _OnboardingApi();
    await openApp(tester, api);
    expect(find.byType(DownloadPage), findsOneWidget);
    expect(find.byType(WelcomeCard), findsOneWidget);
    expect(find.text('新建下载'), findsOneWidget);
    expect(find.textContaining('卸载后保留'), findsOneWidget);
    expect(find.text('历史').hitTestable(), findsOneWidget);
    await _tap(tester, '新建下载');
    expect(find.textContaining('最多 20 条链接'), findsOneWidget);
    expect(find.textContaining('可在「隐私与备份」关闭'), findsOneWidget);
    expect(api.argumentsFor('requestNotifications'), isEmpty);
    expect(api.argumentsFor('updateSettings'), isEmpty);
  });

  testWidgets('share instructions open the matching download preference', (
    tester,
  ) async {
    final api = _OnboardingApi();
    await openApp(tester, api);
    await _tap(tester, '如何从其他应用分享？');
    expect(find.textContaining('下载并返回'), findsOneWidget);
    await _tap(tester, '下载偏好');
    expect(find.text('接收分享时的操作'), findsOneWidget);
    expect(api.argumentsFor('requestNotifications'), isEmpty);
  });

  testWidgets(
    'skip persists, does not prompt for permissions or reappear on an empty queue',
    (tester) async {
      final api = _OnboardingApi();
      await openApp(tester, api);
      await tester.tap(find.byTooltip('跳过引导'));
      await tester.pumpAndSettle();
      expect(api.argumentsFor('updateSettings').single, {
        'key': 'onboardingCompleted',
        'value': true,
      });
      expect(api.argumentsFor('requestNotifications'), isEmpty);
      expect(find.text('暂无下载任务'), findsOneWidget);
      expect(find.byType(WelcomeCard), findsNothing);
    },
  );

  testWidgets(
    'canceling folder picker keeps original location, private mode explains uninstall',
    (tester) async {
      final api = _OnboardingApi();
      await openApp(tester, api);
      await _tap(tester, '保存位置');
      await _tap(tester, '自定义目录');
      expect(api.argumentsFor('pickCustomDirectory'), hasLength(1));
      expect(api.argumentsFor('updateSettings'), isEmpty);
      await _tap(tester, '应用专属目录');
      expect(api.settings.value.text('storageMode'), 'private');
      await tester.binding.handlePopRoute();
      await tester.pumpAndSettle();
      expect(find.textContaining('卸载应用会删除文件'), findsOneWidget);
    },
  );

  void admit(_OnboardingApi api) {
    api.settings.value = {
      ...api.settings.value,
      'onboardingCompleted': true,
      'notificationTipPending': true,
      'completionTipPending': true,
    };
    api.tasks.value = [
      {
        'taskId': 'first',
        'title': '作品',
        'status': 'downloading',
        'actions': ['pause'],
      },
    ];
  }

  for (final choice in ['暂不开启', '拒绝', '允许', '已授权']) {
    testWidgets('permission is optional after admission - $choice', (
      tester,
    ) async {
      final api = _OnboardingApi()
        ..grant = choice == '允许'
        ..notifications = choice == '已授权';
      await openApp(tester, api);
      admit(api);
      await tester.pumpAndSettle();
      expect(api.argumentsFor('requestNotifications'), isEmpty);
      if (choice != '已授权') {
        await _tap(tester, choice == '暂不开启' ? choice : '开启通知');
      }
      if (choice == '拒绝') {
        expect(find.textContaining('下载会继续').hitTestable(), findsOneWidget);
      }
      if (choice == '拒绝' || choice == '允许') {
        expect(api.argumentsFor('requestNotifications').single, {
          'openSettingsIfDenied': false,
        });
      } else {
        expect(api.argumentsFor('requestNotifications'), isEmpty);
      }
      expect(api.argumentsFor('openNotificationSettings'), isEmpty);
      expect(api.settings.value.flag('notificationTipPending'), isFalse);
      expect(api.tasks.value.single.text('status'), 'downloading');
      expect(find.text('开启通知'), findsNothing);
      api.tasks.value = [];
      await tester.pumpAndSettle();
      expect(find.byType(WelcomeCard), findsNothing);
    });
  }

  testWidgets('only a usable completed file triggers the first success tip', (
    tester,
  ) async {
    final api = _OnboardingApi();
    await openApp(tester, api);
    admit(api);
    await tester.pumpAndSettle();
    final task = {
      'taskId': 'first',
      'title': '作品',
      'status': 'completed',
      'isAudio': true,
      'storageMode': 'public',
    };
    api.tasks.value = [task];
    await tester.pumpAndSettle();
    expect(find.text('首次下载完成'), findsNothing);
    api.tasks.value = [
      {
        ...task,
        'actions': ['open'],
      },
    ];
    await tester.pumpAndSettle();
    expect(find.text('已保存到公共音乐目录。'), findsOneWidget);
    expect(api.settings.value.flag('completionTipPending'), isFalse);
    await _tap(tester, '打开文件');
    expect(api.argumentsFor('taskAction').single, {
      'taskId': 'first',
      'action': 'open',
    });
    await _tap(tester, '查看历史');
    expect(find.text('测试视频').hitTestable(), findsWidgets);
    api.tasks.value = [];
    await tester.pumpAndSettle();
    api.tasks.value = [
      {
        ...task,
        'taskId': 'another',
        'actions': ['open'],
      },
    ];
    await tester.pumpAndSettle();
    expect(find.text('首次下载完成'), findsNothing);
  });

  testWidgets(
    'system settings only open after a separate tap following denial',
    (tester) async {
      final api = _OnboardingApi()..grant = false;
      await openApp(tester, api);
      await _tap(tester, '设置');
      await _tap(tester, '通知与后台');
      await _tap(tester, '系统通知权限');
      expect(api.argumentsFor('requestNotifications').single, {
        'openSettingsIfDenied': false,
      });
      expect(api.argumentsFor('openNotificationSettings'), isEmpty);
      await _tap(tester, '系统通知权限');
      expect(api.argumentsFor('openNotificationSettings'), hasLength(1));
      api.notifications = true;
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();
      expect(find.text('已开启通知'), findsOneWidget);
    },
  );

  testWidgets(
    'small screen with large type can reach primary action without clipboard access',
    (tester) async {
      final api = _OnboardingApi();
      api.settings.value = {
        ...api.settings.value,
        'clipboardAutoDetect': false,
        'textScale': '1.3',
      };
      await openApp(tester, api);
      tester.view.physicalSize = const Size(320, 568);
      await tester.pumpAndSettle();
      await _tap(tester, '新建下载');
      await tester.pump(const Duration(seconds: 1));
      expect(api.argumentsFor('clipboard'), isEmpty);
      expect(find.textContaining('检查剪贴板'), findsNothing);
      expect(tester.takeException(), isNull);
    },
  );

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

  testWidgets('search opens help and jumps to its related preference', (
    tester,
  ) async {
    final api = _OnboardingApi();
    await openApp(tester, api);
    await _tap(tester, '设置');
    await tester.tap(find.byTooltip('搜索').hitTestable().first);
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField).hitTestable().first, '如何仅用');
    await tester.pumpAndSettle();
    await _tap(tester, '如何仅用 Wi-Fi 下载？');
    await _tap(tester, '下载偏好');
    expect(find.text('仅 Wi-Fi 下载').hitTestable(), findsOneWidget);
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
    expect(find.byType(WelcomeCard), findsNothing);
    expect(find.byType(DownloadPage), findsNothing);
    expect(api.argumentsFor('updateSettings'), isEmpty);
    expect(api.argumentsFor('requestNotifications'), isEmpty);
  });
}
