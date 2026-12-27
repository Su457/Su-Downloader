import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/app_widgets.dart';
import 'package:flutter_ui/pages/new_task_sheet.dart';
import 'package:flutter_ui/pages/onboarding_page.dart';
import 'package:flutter_ui/pages/share_page.dart';

import 'widget_test.dart' show FakeApi, openApp;

class _LanguageApi extends FakeApi {
  _LanguageApi(String language) {
    settings.value = {...settings.value, 'appLanguage': language};
  }

  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    final result = await super.call<T>(method, args);
    if (method == 'updateSettings') {
      settings.value = {...settings.value, args.text('key'): args['value']};
    }
    return result;
  }
}

Iterable<String> _dockLabels(WidgetTester tester) => tester
    .widget<NavigationDock>(find.byType(NavigationDock))
    .destinations
    .map((destination) => destination.label);

Future<void> _tap(WidgetTester tester, String label) async {
  final target = find.text(label);
  if (target.hitTestable().evaluate().isEmpty) {
    await tester.ensureVisible(target.last);
    await tester.pumpAndSettle();
  }
  await tester.tap(target.hitTestable().last);
  await tester.pumpAndSettle();
}

void main() {
  const english = ['Downloads', 'History', 'Settings'];
  const chinese = ['下载', '历史', '设置'];

  testWidgets('missing preference stays Chinese on an English phone', (
    tester,
  ) async {
    tester.platformDispatcher.localeTestValue = const Locale('en', 'US');
    addTearDown(tester.platformDispatcher.clearLocaleTestValue);
    await openApp(tester, FakeApi());
    expect(_dockLabels(tester), chinese);
    expect(find.text('开始你的第一个下载'), findsOneWidget);
  });

  testWidgets('system follows live changes and explicit choices take priority', (
    tester,
  ) async {
    tester.platformDispatcher.localeTestValue = const Locale('en', 'US');
    addTearDown(tester.platformDispatcher.clearLocaleTestValue);
    final api = _LanguageApi('system');
    await openApp(tester, api);
    expect(_dockLabels(tester), english);

    tester.platformDispatcher.localeTestValue = const Locale('zh', 'CN');
    await tester.pumpAndSettle();
    expect(_dockLabels(tester), chinese);
    api.settings.value = {...api.settings.value, 'appLanguage': 'en'};
    await tester.pumpAndSettle();
    expect(_dockLabels(tester), english);
    expect(find.text('Start your first download'), findsOneWidget);

    await _tap(tester, 'New download');
    expect(find.byType(NewTaskSheet), findsOneWidget);
    expect(find.text('Media link'), findsOneWidget);
    expect(find.text('Paste'), findsOneWidget);
    expect(find.text('Parse and choose'), findsOneWidget);
    expect(find.text('Download with defaults'), findsOneWidget);
  });

  testWidgets('English settings sections, groups and About controls', (
    tester,
  ) async {
    await openApp(tester, _LanguageApi('en'));
    await _tap(tester, 'Settings');
    for (final section in [
      'Downloads',
      'General',
      'Network & Account',
      'Data & Maintenance',
      'About',
    ]) {
      expect(find.widgetWithText(ListHeader, section), findsOneWidget);
    }
    for (final group in [
      'Download preferences',
      'Storage & Files',
      'Subtitles',
      'Appearance & Interaction',
      'Notifications & Background',
      'Network proxy',
      'Accounts & Sign-in',
      'Privacy & Backup',
      'Download engine',
    ]) {
      expect(find.text(group), findsOneWidget);
    }
    await tester.ensureVisible(find.text('About & Feedback'));
    await tester.pumpAndSettle();
    await _tap(tester, 'About & Feedback');
    expect(find.text('Disclaimer'), findsOneWidget);
    expect(find.text('Check app updates'), findsOneWidget);
  });

  testWidgets('language picker sends the bridge key and rebuilds in English', (
    tester,
  ) async {
    final api = _LanguageApi('zh');
    await openApp(tester, api);
    await _tap(tester, '设置');
    await _tap(tester, '外观与交互');
    await _tap(tester, '语言');
    await _tap(tester, 'English');
    expect(api.calls.singleWhere((call) => call.$1 == 'updateSettings').$2, {
      'key': 'appLanguage',
      'value': 'en',
    });
    expect(find.text('Language'), findsOneWidget);
    await _tap(tester, 'Language');
    expect(find.text('简体中文'), findsOneWidget);
    expect(find.text('Follow system'), findsWidgets);
    expect(find.text('English'), findsWidgets);
  });

  testWidgets('settings search matches both names in English', (tester) async {
    await openApp(tester, _LanguageApi('en'));
    await _tap(tester, 'Settings');
    await tester.tap(find.byTooltip('Search').hitTestable().first);
    await tester.pumpAndSettle();
    for (final query in ['语言', 'Language']) {
      await tester.enterText(find.byType(TextField).hitTestable().first, query);
      await tester.pumpAndSettle();
      expect(
        find.descendant(of: find.byType(AppList), matching: find.text('Language')),
        findsOneWidget,
      );
    }
  });

  testWidgets('English onboarding covers all three steps', (tester) async {
    final api = _LanguageApi('en');
    api.settings.value = {...api.settings.value, 'onboardingCompleted': false};
    await openApp(tester, api);
    expect(find.byType(OnboardingPage), findsOneWidget);
    expect(find.text('Welcome to Su Downloader'), findsOneWidget);
    await _tap(tester, 'Next');
    expect(find.text('Choose a default save location'), findsOneWidget);
    await _tap(tester, 'Next');
    expect(find.text('Notifications and background downloads'), findsOneWidget);
    expect(find.text('Get started'), findsOneWidget);
  });

  testWidgets('share activity uses the English preference', (tester) async {
    tester.platformDispatcher.defaultRouteNameTestValue = SharePage.route;
    addTearDown(tester.platformDispatcher.clearDefaultRouteNameTestValue);
    final api = _LanguageApi('en');
    api.share.value = {
      'urls': ['https://youtu.be/example'],
      'directory': '公共相册 · Movies/Su Downloader',
      'notifications': false,
    };
    await openApp(tester, api);
    expect(find.byType(SharePage), findsOneWidget);
    expect(find.text('YouTube link'), findsOneWidget);
    expect(find.text('Public gallery · Movies/Su Downloader'), findsOneWidget);
    expect(find.text('Download and return'), findsOneWidget);
    expect(find.text('Preview and choose content'), findsOneWidget);
  });
}
