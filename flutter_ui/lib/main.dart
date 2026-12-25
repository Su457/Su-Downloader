import 'dart:async';
import 'dart:convert';
import 'dart:developer' as developer;

import 'package:flutter/foundation.dart'
    show LicenseRegistry, LicenseEntryWithLineBreaks, kDebugMode, mapEquals;
import 'package:flutter/services.dart';

import 'app_theme.dart';

import 'package:fl_clash/ui/icons/app_glyphs.dart';
import 'package:material_ui/material_ui.dart';
import 'package:fl_clash/ui/ui.dart';

import 'l10n.dart';
import 'native_api.dart';
import 'ui_localizations.dart';
import 'pages/download_page.dart';
import 'pages/history_page.dart';
import 'pages/onboarding_page.dart';
import 'pages/settings_page.dart';
import 'pages/share_page.dart';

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
  // A separate Flutter engine handles the Android share target. Leave '/' out
  // of its routes so the navigator never builds a second copy of the home UI.
  final _sharing = WidgetsBinding.instance.platformDispatcher.defaultRouteName ==
      SharePage.route;
  bool _ready = false;
  bool _holdingFirstFrame = false;
  AppDynamicColors _dynamicColors = noAppDynamicColors;
  Data? _launchTheme;

  Future<void> _initialize() async {
    final dynamicColors = loadAppDynamicColors()
        .timeout(
          const Duration(seconds: 2),
          onTimeout: () => noAppDynamicColors,
        )
        .catchError((Object _) => noAppDynamicColors);
    try {
      await widget.api.start().timeout(const Duration(seconds: 5));
      _dynamicColors = await dynamicColors;
    } catch (e) {
      if (mounted) {
        final locale = resolveAppLocale(
          widget.api.settings.value,
          WidgetsBinding.instance.platformDispatcher.locale,
        );
        widget.api.connectionError.value = locale.languageCode == 'en'
            ? 'Could not initialize the interface. Tap to retry.'
            : '界面初始化失败，请点击重试';
      }
    } finally {
      if (mounted) setState(() => _ready = true);
      _releaseFirstFrame();
    }
  }

  void _releaseFirstFrame() {
    if (!_holdingFirstFrame) return;
    _holdingFirstFrame = false;
    WidgetsBinding.instance.allowFirstFrame();
  }

  void _cacheLaunchTheme(Data settings, ThemeData light, ThemeData dark) {
    if (!widget.api.connect) return;
    final data = <String, dynamic>{
      'mode': settings.text('themeMode', 'system'),
      'lightBackground': light.scaffoldBackgroundColor.toARGB32(),
      'darkBackground': dark.scaffoldBackgroundColor.toARGB32(),
    };
    if (mapEquals(data, _launchTheme)) return;
    _launchTheme = data;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !identical(data, _launchTheme)) return;
      unawaited(
        widget.api
            .call<Object?>('syncLaunchTheme', data)
            .catchError((Object _) => null),
      );
    });
  }

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    WidgetsBinding.instance.deferFirstFrame();
    _holdingFirstFrame = true;
    unawaited(_initialize());
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _releaseFirstFrame();
    super.dispose();
  }

  @override
  void didChangeLocales(List<Locale>? locales) {
    if (widget.api.settings.value.text('appLanguage') == 'system') {
      setState(() {});
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) widget.api.synchronize();
  }

  @override
  Widget build(BuildContext context) {
    if (!_ready) return const SizedBox.shrink();
    return ValueListenableBuilder<Data>(
      valueListenable: widget.api.settings,
      builder: (context, settings, _) {
        final light = _dynamicColors.light;
        final dark = _dynamicColors.dark;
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

        final lightTheme = theme(Brightness.light);
        final darkTheme = theme(Brightness.dark);
        if (!_sharing) _cacheLaunchTheme(settings, lightTheme, darkTheme);
        final glass = settings.text('glassMode', 'standard') != 'none';
        final onboarding = !_sharing && !settings.flag('onboardingCompleted', true);
        return MaterialApp(
          title: 'Su Downloader',
          debugShowCheckedModeBanner: false,
          scrollBehavior: const BaseScrollBehavior(),
          locale: resolveAppLocale(
            settings,
            WidgetsBinding.instance.platformDispatcher.locale,
          ),
          supportedLocales: const [Locale('zh'), Locale('en')],
          localizationsDelegates: const [
            SuUiLocalizations.delegate,
            ...GlobalMaterialLocalizations.delegates,
          ],
          theme: lightTheme,
          darkTheme: darkTheme,
          themeMode: switch (settings.text('themeMode', 'system')) {
            'light' => ThemeMode.light,
            'dark' => ThemeMode.dark,
            _ => ThemeMode.system,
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
          home: _sharing
              ? null
              : onboarding
              ? OnboardingPage(api: widget.api)
              : _Home(api: widget.api),
          routes: {
            if (_sharing) SharePage.route: (_) => SharePage(api: widget.api),
          },
        );
      },
    );
  }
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
              destinations: [
                NavigationDockDestination(
                  glyph: AppGlyphs.cloudDownload,
                  label: context.tr('下载', 'Downloads'),
                ),
                NavigationDockDestination(
                  glyph: AppGlyphs.clock,
                  label: context.tr('历史', 'History'),
                ),
                NavigationDockDestination(
                  glyph: AppGlyphs.settings,
                  label: context.tr('设置', 'Settings'),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
