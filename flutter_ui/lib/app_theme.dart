import 'package:flutter/foundation.dart';
import 'package:material_ui/material_ui.dart';
import 'package:fl_clash/ui/ui.dart';
import 'package:fl_clash/ui/icons/icons.dart';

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
  final theme = ThemeData(
    useMaterial3: true,
    colorScheme: scheme,
    pageTransitionsTheme: _transitions,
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
      if (scheme.brightness == Brightness.dark)
        ElevatedColorScheme(scheme.elevated),
    ],
  ).withAppShapes.withAppSurfaces.withAppTypography;
  _cache[scheme.brightness] = (scheme: scheme, theme: theme);
  return theme;
}
