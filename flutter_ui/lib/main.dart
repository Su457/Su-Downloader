import 'dart:convert';
import 'dart:developer' as developer;

import 'package:flutter/foundation.dart'
    show LicenseRegistry, LicenseEntryWithLineBreaks, kDebugMode;
import 'package:flutter/services.dart';

import 'app_theme.dart';

import 'package:dynamic_color/dynamic_color.dart';
import 'package:fl_clash/ui/icons/app_glyphs.dart';
import 'package:material_ui/material_ui.dart';
import 'package:fl_clash/ui/ui.dart';

import 'native_api.dart';
import 'ui_localizations.dart';
import 'pages/download_page.dart';
import 'pages/history_page.dart';
import 'pages/settings_page.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  LicenseRegistry.addLicense(() async* {
    yield LicenseEntryWithLineBreaks([
      'FlClash UI / Su Downloader Android',
    ], await rootBundle.loadString('LICENSE'));
  });
  final api = NativeApi();
  if (kDebugMode) {
    // Local debug VM only. AOT removes this branch in release builds.
    developer.registerExtension('ext.su.bridge', (method, params) async {
      try {
        final args = dataOf(jsonDecode(params['args'] ?? '{}'));
        final result = await api.call<Object?>(params['command']!, args);
        return developer.ServiceExtensionResponse.result(
          jsonEncode({'result': result}),
        );
      } catch (e) {
        return developer.ServiceExtensionResponse.error(
          developer.ServiceExtensionResponse.extensionError,
          e.toString(),
        );
      }
    });
  }
  runApp(SuDownloaderApp(api: api));
}

const themeSeeds = <int>[
  0xFF8D9BFF,
  0xFF3BC6CE,
  0xFF3CBE82,
  0xFFEC82B4,
  0xFFF0924E,
  0xFFEF6B6B,
  0xFFDDB13F,
  0xFF8AA3CC,
];

class SuDownloaderApp extends StatefulWidget {
  const SuDownloaderApp({super.key, required this.api});
  final NativeApi api;
  @override
  State<SuDownloaderApp> createState() => _SuDownloaderAppState();
}

class _SuDownloaderAppState extends State<SuDownloaderApp>
    with WidgetsBindingObserver {
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    widget.api.start();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) widget.api.synchronize();
  }

  @override
  Widget build(BuildContext context) => ValueListenableBuilder<Data>(
    valueListenable: widget.api.settings,
    builder: (context, settings, _) => DynamicColorBuilder(
      builder: (light, dark) {
        final preset = settings
            .number('themePreset')
            .clamp(0, themeSeeds.length - 1);
        final seed = Color(settings.number('themeSeed', themeSeeds[preset]));
        final style = ColorStyle.values.firstWhere(
          (s) => s.name == settings.text('colorStyle'),
          orElse: () => ColorStyle.vivid,
        );
        ThemeData theme(Brightness brightness) {
          final dynamicSeed = brightness == Brightness.dark
              ? dark?.primary
              : light?.primary;
          final scheme = seededColorScheme(
            seedColor: settings.flag('dynamicColor')
                ? dynamicSeed ?? seed
                : seed,
            brightness: brightness,
            style: style,
          ).toPureBlack(settings.flag('pureBlack'));
          return appTheme(scheme);
        }

        final glass = settings.text('glassMode', 'standard') != 'none';
        return MaterialApp(
          title: 'Su Downloader',
          debugShowCheckedModeBanner: false,
          scrollBehavior: const BaseScrollBehavior(),
          locale: const Locale('zh'),
          supportedLocales: const [Locale('zh'), Locale('en')],
          localizationsDelegates: const [
            SuUiLocalizations.delegate,
            ...GlobalMaterialLocalizations.delegates,
          ],
          theme: theme(Brightness.light),
          darkTheme: theme(Brightness.dark),
          themeMode: switch (settings.text('themeMode', 'dark')) {
            'light' => ThemeMode.light,
            'system' => ThemeMode.system,
            _ => ThemeMode.dark,
          },
          themeAnimationDuration: Duration.zero,
          builder: (context, child) {
            final media = MediaQuery.of(context);
            final scale =
                (double.tryParse(settings.text('textScale', '1')) ?? 1).clamp(
                  .85,
                  1.4,
                );
            return MediaQuery(
              data: media.copyWith(
                textScaler: TextScaler.linear(
                  media.textScaler.scale(1) * scale,
                ),
              ),
              child: Builder(
                builder: (context) => ViewScope(
                  size: media.size,
                  isMobile: true,
                  child: MeasureScope(
                    measure: Measure.of(
                      context,
                      MediaQuery.textScalerOf(context).scale(1),
                    ),
                    child: LiquidGlassScope(
                      enabled: glass,
                      quality: settings.text('glassMode') == 'ultra'
                          ? LiquidGlassQuality.ultra
                          : LiquidGlassQuality.standard,
                      child: LiquidGlassHost(
                        enabled: glass,
                        child: AnnotatedRegion<SystemUiOverlayStyle>(
                          value: SystemUiOverlayStyle(
                            statusBarColor: Colors.transparent,
                            statusBarIconBrightness:
                                Theme.of(context).brightness == Brightness.dark
                                ? Brightness.light
                                : Brightness.dark,
                            systemNavigationBarIconBrightness:
                                Theme.of(context).brightness == Brightness.dark
                                ? Brightness.light
                                : Brightness.dark,
                            systemNavigationBarColor: Colors.transparent,
                            systemNavigationBarDividerColor: Colors.transparent,
                            systemNavigationBarContrastEnforced: true,
                          ),
                          child: ThemeCrossFade(
                            child: AppBarInsetScope(child: child!),
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            );
          },
          home: _Home(api: widget.api),
        );
      },
    ),
  );
}

class _Home extends StatefulWidget {
  const _Home({required this.api});
  final NativeApi api;
  @override
  State<_Home> createState() => _HomeState();
}

class _HomeState extends State<_Home> {
  int index = 0;
  final keys = List.generate(3, (_) => GlobalKey<CommonScaffoldState>());
  late final pages = <Widget>[
    DownloadPage(api: widget.api, scaffoldKey: keys[0]),
    HistoryPage(api: widget.api, scaffoldKey: keys[1]),
    SettingsPage(api: widget.api, scaffoldKey: keys[2]),
  ];
  void select(int next) {
    if (next == index) return;
    keys[index].currentState?.handleExitSearching();
    FocusManager.instance.primaryFocus?.unfocus();
    setState(() => index = next);
  }

  @override
  Widget build(BuildContext context) {
    final slide =
        widget.api.settings.value.text('tabAnimation', 'fade') == 'slide';
    final duration = context.motionDuration(
      slide ? const Duration(milliseconds: 300) : fadeTabDuration,
    );
    return Material(
      color: SurfaceLevel.page.colorOf(context.colorScheme),
      child: Stack(
        children: [
          Positioned.fill(
            child: BottomInsetScope(
              inset: NavigationDock.insetOf(context),
              child: Stack(
                children: [
                  for (var i = 0; i < pages.length; i++)
                    Positioned.fill(
                      child: IgnorePointer(
                        ignoring: i != index,
                        child: ExcludeSemantics(
                          excluding: i != index,
                          child: AnimatedOpacity(
                            opacity: i == index ? 1 : 0,
                            duration: duration,
                            curve: fadeTabCurve,
                            child: AnimatedSlide(
                              offset: slide && i != index
                                  ? Offset(i < index ? -.25 : .25, 0)
                                  : Offset.zero,
                              duration: duration,
                              curve: Curves.easeOut,
                              child: TickerMode(
                                enabled: i == index,
                                child: PageActivityScope(
                                  isActive: i == index,
                                  child: pages[i],
                                ),
                              ),
                            ),
                          ),
                        ),
                      ),
                    ),
                ],
              ),
            ),
          ),
          Positioned(
            left: 0,
            right: 0,
            bottom: 8,
            child: NavigationDock(
              selectedIndex: index,
              onSelected: select,
              destinations: const [
                NavigationDockDestination(
                  glyph: AppGlyphs.cloudDownload,
                  label: '下载',
                ),
                NavigationDockDestination(glyph: AppGlyphs.clock, label: '历史'),
                NavigationDockDestination(
                  glyph: AppGlyphs.settings,
                  label: '设置',
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
