import 'dart:async';

import 'package:dynamic_color/dynamic_color.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/main.dart';
import 'package:flutter_ui/app_widgets.dart';
import 'package:flutter_ui/pages/download_page.dart';

class StartupApi extends NativeApi {
  StartupApi() : super(connect: true);
  final ready = Completer<void>();
  final calls = <(String, Data)>[];
  @override
  Future<void> start() => ready.future;
  @override
  Future<List<Data>> history(String query) async => [];
  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    calls.add((method, Map.of(args)));
    return null;
  }

  void finish(Data config) {
    acceptSnapshot({'revision': 1, 'settings': config, 'tasks': []});
    ready.complete();
  }
}

void main() {
  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          DynamicColorPlugin.channel,
          (_) async => null,
        );
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(DynamicColorPlugin.channel, null);
  });
  Future<void> begin(WidgetTester tester, StartupApi api) async {
    tester.view.physicalSize = const Size(390, 844);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    tester.binding.resetFirstFrameSent();
    await tester.pumpWidget(SuDownloaderApp(api: api));
    expect(find.byType(DownloadPage), findsNothing);
    expect(tester.binding.sendFramesToEngine, isFalse);
  }

  ThemeData current(WidgetTester tester) =>
      Theme.of(tester.element(find.byType(DownloadPage)));
  Data launch(StartupApi api) =>
      api.calls.lastWhere((call) => call.$1 == 'syncLaunchTheme').$2;
  Future<void> close(WidgetTester tester, StartupApi api) async {
    await tester.pumpWidget(const SizedBox.shrink());
    await api.dispose();
  }

  testWidgets(
    'first visible home uses the saved light seed and caches both backgrounds',
    (tester) async {
      final api = StartupApi();
      await begin(tester, api);
      await tester.pump(const Duration(milliseconds: 200));
      expect(find.text('开始你的第一个下载'), findsNothing);
      api.finish({
        'themeMode': 'light',
        'themeSeed': 0xFF3BC6CE,
        'glassMode': 'none',
      });
      await tester.pumpAndSettle();
      final theme = current(tester);
      expect(theme.brightness, Brightness.light);
      expect(
        theme.colorScheme,
        seededColorScheme(
          seedColor: const Color(0xFF3BC6CE),
          brightness: Brightness.light,
          style: ColorStyle.vivid,
        ),
      );
      expect(tester.binding.sendFramesToEngine, isTrue);
      expect(launch(api)['mode'], 'light');
      expect(
        launch(api)['lightBackground'],
        theme.scaffoldBackgroundColor.toARGB32(),
      );
      expect(tester.takeException(), isNull);
      await close(tester, api);
    },
  );
  testWidgets(
    'pure black is used on the first dark frame and in the native cache',
    (tester) async {
      final api = StartupApi();
      await begin(tester, api);
      api.finish({'themeMode': 'dark', 'pureBlack': true, 'glassMode': 'none'});
      await tester.pumpAndSettle();
      expect(current(tester).brightness, Brightness.dark);
      expect(current(tester).scaffoldBackgroundColor, Colors.black);
      expect(launch(api)['darkBackground'], 0xFF000000);
      api.settings.value = {...api.settings.value, 'themeMode': 'light'};
      await tester.pumpAndSettle();
      expect(current(tester).brightness, Brightness.light);
      expect(launch(api)['mode'], 'light');
      expect(
        launch(api)['lightBackground'],
        current(tester).scaffoldBackgroundColor.toARGB32(),
      );
      await close(tester, api);
    },
  );
  testWidgets('dynamic color is resolved before the first home appears', (
    tester,
  ) async {
    final accent = Completer<Object?>();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(DynamicColorPlugin.channel, (call) async {
          if (call.method == DynamicColorPlugin.accentColorMethodName) {
            return accent.future;
          }
          return null;
        });
    final api = StartupApi();
    await begin(tester, api);
    api.finish({
      'themeMode': 'light',
      'dynamicColor': true,
      'glassMode': 'none',
    });
    await tester.pump(const Duration(milliseconds: 100));
    expect(find.byType(DownloadPage), findsNothing);
    accent.complete(0xFFEE6600);
    await tester.pumpAndSettle();
    final dynamicSeed = ColorScheme.fromSeed(seedColor: const Color(0xFFEE6600))
        .primary;
    expect(
      current(tester).colorScheme,
      seededColorScheme(
        seedColor: dynamicSeed,
        brightness: Brightness.light,
        style: ColorStyle.vivid,
      ),
    );
    expect(tester.takeException(), isNull);
    await close(tester, api);
  });
  testWidgets('an unresponsive palette cannot keep the splash indefinitely', (
    tester,
  ) async {
    final palette = Completer<Object?>();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(DynamicColorPlugin.channel, (call) async {
          if (call.method == DynamicColorPlugin.methodName) {
            return palette.future;
          }
          return null;
        });
    final api = StartupApi();
    await begin(tester, api);
    api.finish({
      'themeMode': 'light',
      'dynamicColor': true,
      'themeSeed': 0xFF3BC6CE,
      'glassMode': 'none',
    });
    await tester.pump(const Duration(seconds: 3));
    await tester.pumpAndSettle();
    expect(current(tester).brightness, Brightness.light);
    final firstPrimary = current(tester).colorScheme.primary;
    palette.complete(null);
    await tester.pumpAndSettle();
    expect(current(tester).colorScheme.primary, firstPrimary);
    expect(tester.takeException(), isNull);
    await close(tester, api);
  });
  testWidgets('system mode follows brightness without losing the saved seed', (
    tester,
  ) async {
    tester.platformDispatcher.platformBrightnessTestValue = Brightness.light;
    addTearDown(tester.platformDispatcher.clearPlatformBrightnessTestValue);
    final api = StartupApi();
    await begin(tester, api);
    api.finish({
      'themeMode': 'system',
      'themeSeed': 0xFF3BC6CE,
      'glassMode': 'none',
    });
    await tester.pumpAndSettle();
    expect(current(tester).brightness, Brightness.light);
    tester.platformDispatcher.platformBrightnessTestValue = Brightness.dark;
    await tester.pumpAndSettle();
    expect(current(tester).brightness, Brightness.dark);
    expect(launch(api)['mode'], 'system');
    expect(
      launch(api)['darkBackground'],
      current(tester).scaffoldBackgroundColor.toARGB32(),
    );
    await close(tester, api);
  });
  testWidgets('a failed startup releases the splash and exposes retry', (
    tester,
  ) async {
    final api = StartupApi();
    await begin(tester, api);
    await tester.pump(const Duration(seconds: 6));
    await tester.pumpAndSettle();
    expect(tester.binding.sendFramesToEngine, isTrue);
    expect(find.text('暂时无法加载任务，点击重试').hitTestable(), findsOneWidget);
    expect(tester.takeException(), isNull);
    api.ready.complete();
    await close(tester, api);
  });
  testWidgets('unsupported dynamic color falls back to the saved seed', (
    tester,
  ) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          DynamicColorPlugin.channel,
          (_) async => throw PlatformException(code: 'unsupported'),
        );
    final api = StartupApi();
    await begin(tester, api);
    api.finish({
      'themeMode': 'dark',
      'dynamicColor': true,
      'themeSeed': 0xFFF0924E,
      'glassMode': 'none',
    });
    await tester.pumpAndSettle();
    expect(
      current(tester).colorScheme,
      seededColorScheme(
        seedColor: const Color(0xFFF0924E),
        brightness: Brightness.dark,
        style: ColorStyle.vivid,
      ),
    );
    expect(tester.takeException(), isNull);
    await close(tester, api);
  });
  testWidgets('closing during initialization releases the first frame once', (
    tester,
  ) async {
    final api = StartupApi();
    await begin(tester, api);
    await tester.pumpWidget(const SizedBox.shrink());
    expect(tester.binding.sendFramesToEngine, isTrue);
    api.ready.complete();
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
    await api.dispose();
  });
}
