import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:dynamic_color/dynamic_color.dart';
import 'package:material_ui/material_ui.dart';
import 'package:fl_clash/ui/ui.dart';
import 'package:fl_clash/ui/icons/icons.dart';

typedef AppDynamicColors = ({ColorScheme? light, ColorScheme? dark});
const noAppDynamicColors = (light: null, dark: null);

// Resolve the same palette as DynamicColorBuilder before exposing the first frame.
Future<AppDynamicColors> loadAppDynamicColors() async {
  try {
    final palette = await DynamicColorPlugin.getCorePalette();
    if (palette != null) {
      return (
        light: palette.toColorScheme(),
        dark: palette.toColorScheme(brightness: Brightness.dark),
      );
    }
  } on PlatformException {
    // The accent fallback also supports systems without a core palette.
  }
  try {
    final accent = await DynamicColorPlugin.getAccentColor();
    if (accent != null) {
      return (
        light: ColorScheme.fromSeed(seedColor: accent),
        dark: ColorScheme.fromSeed(
          seedColor: accent,
          brightness: Brightness.dark,
        ),
      );
    }
  } on PlatformException {
    // Unsupported devices keep the user's stored seed.
  }
  return noAppDynamicColors;
}

// Adapted from FlClash v0.9.2 lib/manager/theme_manager.dart (GPL-3.0).
// Only the Riverpod/configuration wrapper is replaced.
const _transitions = PageTransitionsTheme(
  builders: {
    TargetPlatform.android: commonSharedXPageTransitions,
    TargetPlatform.windows: commonSharedXPageTransitions,
    TargetPlatform.linux: commonSharedXPageTransitions,
    TargetPlatform.macOS: commonSharedXPageTransitions,
  },
);
Widget _back(BuildContext context) =>
    GlyphIcon(AppGlyphs.backFor(Theme.of(context).platform));
Widget _close(BuildContext context) => const GlyphIcon(AppGlyphs.close);
final _cache = <Brightness, ({ColorScheme scheme, ThemeData theme})>{};
ThemeData appTheme(ColorScheme scheme) {
  final previous = _cache[scheme.brightness];
  if (previous?.scheme == scheme) return previous!.theme;
  final isDark = scheme.brightness == Brightness.dark;
  final noticeBg = isDark
      ? scheme.surfaceContainerHigh
      : Color.alphaBlend(
          scheme.primary.withValues(alpha: 0.04),
          scheme.surfaceContainerLowest,
        );
  final theme = ThemeData(
    useMaterial3: true,
    colorScheme: scheme,
    pageTransitionsTheme: _transitions,
    snackBarTheme: SnackBarThemeData(
      behavior: SnackBarBehavior.floating,
      elevation: isDark ? 4 : 3,
      backgroundColor: noticeBg,
      contentTextStyle: TextStyle(
        color: scheme.onSurface,
        fontSize: 14,
        height: 1.35,
      ),
      shape: RoundedSuperellipseBorder(
        borderRadius: AppRadius.lg,
        side: BorderSide(
          color: scheme.outlineVariant.withValues(alpha: isDark ? 0.45 : 0.65),
          width: 1,
        ),
      ),
      dismissDirection: DismissDirection.horizontal,
    ),
    actionIconTheme: const ActionIconThemeData(
      backButtonIconBuilder: _back,
      closeButtonIconBuilder: _close,
    ),
    fontFamilyFallback: appFontFamilyFallback(
      platform: defaultTargetPlatform,
      locales: [
        const Locale('zh'),
        ...WidgetsBinding.instance.platformDispatcher.locales,
      ],
    ),
    extensions: [
      if (isDark) ElevatedColorScheme(scheme.elevated),
    ],
  ).withAppShapes.withAppSurfaces.withAppTypography;
  _cache[scheme.brightness] = (scheme: scheme, theme: theme);
  return theme;
}
