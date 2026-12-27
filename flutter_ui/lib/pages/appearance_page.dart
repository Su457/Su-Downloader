import 'dart:convert';

import '../app_widgets.dart';
import '../flclash_theme/theme_preview.dart';
import '../flclash_theme/color_swatch.dart';
import '../flclash_theme/palette.dart';

const defaultThemeColors = [
  0xFF007AFF,
  0xFFCB30E0,
  0xFFFF2D55,
  0xFFFF383C,
  0xFFFF8D28,
  0xFFFFCC00,
  0xFF34C759,
  0xFF8E8E93,
];
const legacySeeds = [
  0xFF8D9BFF,
  0xFF3BC6CE,
  0xFF3CBE82,
  0xFFEC82B4,
  0xFFF0924E,
  0xFFEF6B6B,
  0xFFDDB13F,
  0xFF8AA3CC,
];

class AppearancePage extends StatefulWidget {
  const AppearancePage({super.key, required this.api, this.focusKey});
  final NativeApi api;
  final String? focusKey;
  @override
  State<AppearancePage> createState() => _AppearancePageState();
}

class _AppearancePageState extends State<AppearancePage> {
  NativeApi get api => widget.api;
  final target = GlobalKey();
  bool revealed = false;
  double? scaleDraft;
  Future<void> update(BuildContext context, String key, Object value) =>
      perform(context, () => api.setSetting(key, value));
  ColorScheme scheme(
    Data config,
    Brightness brightness, {
    bool? black,
    Color? seed,
  }) => seededColorScheme(
    seedColor:
        seed ??
        Color(
          config.number(
            'themeSeed',
            legacySeeds[config.number('themePreset').clamp(0, 7)],
          ),
        ),
    brightness: brightness,
    style: ColorStyle.values.firstWhere(
      (s) => s.name == config.text('colorStyle'),
      orElse: () => ColorStyle.vivid,
    ),
  ).toPureBlack(black ?? config.flag('pureBlack'));
  Widget thumb(Data config, ColorScheme color, {bool? glass}) =>
      MiniScreenThumb(
        screen: MiniScreen(
          colorScheme: color,
          floatingBar: true,
          liquidGlass: glass ?? config.text('glassMode', 'standard') != 'none',
        ),
      );
  List<int> colors(Data config) {
    try {
      final parsed = jsonDecode(config.text('themeColors', '[]')) as List;
      if (parsed.isNotEmpty) {
        return parsed.cast<num>().map((v) => v.toInt()).toList();
      }
    } catch (_) {}
    return List.of(defaultThemeColors);
  }

  Future<void> custom(BuildContext context, Data config, {int? editing}) async {
    final value = await showSheet<int>(
      context: context,
      props: const SheetProps(detents: [.9]),
      builder: (_) => CustomThemeColor(
        initial: Color(editing ?? config.number('themeSeed', 0xFF007AFF)),
        preview: (color) => Row(
          mainAxisAlignment: MainAxisAlignment.center,
          spacing: 20,
          children: [
            for (final b in Brightness.values)
              SizedBox(
                width: 72,
                height: 96,
                child: ClipRSuperellipse(
                  borderRadius: AppRadius.md,
                  child: MiniScreen(
                    colorScheme: scheme(config, b, seed: color),
                    floatingBar: true,
                    liquidGlass: config.text('glassMode', 'standard') != 'none',
                  ),
                ),
              ),
          ],
        ),
      ),
    );
    if (value == null || !context.mounted) return;
    final list = colors(config);
    if (editing != null) list.remove(editing);
    if (!list.contains(value)) list.add(value);
    await update(context, 'themeColors', jsonEncode(list));
    if (context.mounted) await update(context, 'themeSeed', value);
    if (context.mounted) await update(context, 'dynamicColor', false);
  }

  @override
  Widget build(BuildContext context) => ValueListenableBuilder<Data>(
    valueListenable: api.settings,
    builder: (context, config, _) {
      final light = scheme(config, Brightness.light);
      final dark = scheme(config, Brightness.dark);
      final current = context.colorScheme;
      final content = <Widget>[];
      content.add(
        generateGroup([
          ListItem<String>.options(
            title: Text(localizedLabel(context, '语言')),
            value: config.text('appLanguage', 'system'),
            options: [for (final choice in languageChoices) choice.$1],
            textBuilder: (value) => localizedLabel(
              context,
              languageChoices.firstWhere((choice) => choice.$1 == value).$2,
            ),
            onChanged: (value) => update(context, 'appLanguage', value),
          ),
        ]),
      );
      content.add(ThemeLivePreview(config: config, scheme: current));

      content.add(
        PreviewChoiceGroup<String>(
          info: Info(label: localizedLabel(context, '主题模式'), glyph: AppGlyphs.sun),
          value: config.text('themeMode', 'system'),
          choices: [
            PreviewChoice(
              value: 'system',
              label: localizedLabel(context, '跟随系统'),
              pictogram: MiniScreenThumb(
                screen: MiniSplitScreen(
                  light: MiniScreen(colorScheme: light, floatingBar: true),
                  dark: MiniScreen(colorScheme: dark, floatingBar: true),
                ),
              ),
            ),
            PreviewChoice(
              value: 'light',
              label: localizedLabel(context, '浅色'),
              pictogram: thumb(config, light),
            ),
            PreviewChoice(
              value: 'dark',
              label: localizedLabel(context, '深色'),
              pictogram: thumb(config, dark),
            ),
          ],
          onChanged: (v) => update(context, 'themeMode', v),
        ),
      );
      content.add(
        PreviewChoiceGroup<bool>(
          info: Info(label: context.tr('纯黑模式', 'Pure black mode'), glyph: AppGlyphs.pureBlack),
          value: config.flag('pureBlack'),
          choices: [
            for (final black in [false, true])
              PreviewChoice(
                value: black,
                label: black ? context.tr('纯黑', 'Pure black') : localizedLabel(context, '标准'),
                pictogram: thumb(
                  config,
                  scheme(config, Brightness.dark, black: black),
                ),
              ),
          ],
          onChanged: (v) => update(context, 'pureBlack', v),
        ),
      );
      content.add(
        InfoHeader(
          info: Info(label: localizedLabel(context, '主题颜色'), glyph: AppGlyphs.palette),
        ),
      );
      final palette = colors(config);
      content.add(
        SurfaceCard(
          child: Wrap(
            spacing: 12,
            runSpacing: 12,
            children: [
              ThemeColorSwatch(
                color: null,
                systemColor: current.primary,
                isSelected: config.flag('dynamicColor'),
                label: context.tr('跟随系统取色', 'Use system colors'),
                onPressed: () => update(context, 'dynamicColor', true),
              ),
              for (final color in palette)
                ThemeColorSwatch(
                  color: Color(color),
                  systemColor: current.primary,
                  isSelected:
                      !config.flag('dynamicColor') &&
                      config.number('themeSeed', 0xFF8D9BFF) == color,
                  label: Color(color).hex,
                  onPressed: () async {
                    await update(context, 'themeSeed', color);
                    if (context.mounted) {
                      await update(context, 'dynamicColor', false);
                    }
                  },
                  menuItems: [
                    CommonPopupMenuItem(
                      glyph: AppGlyphs.edit,
                      label: context.tr('编辑', 'Edit'),
                      onPressed: () => custom(context, config, editing: color),
                    ),
                    CommonPopupMenuItem(
                      glyph: AppGlyphs.delete,
                      label: context.tr('删除', 'Delete'),
                      danger: true,
                      onPressed: () async {
                        if (await confirm(
                              context,
                              context.tr('删除颜色？', 'Delete color?'),
                              context.tr('从预设颜色中移除此颜色。', 'Remove this color from your presets.'),
                              accept: context.tr('删除', 'Delete'),
                              destructive: true,
                            ) &&
                            context.mounted) {
                          palette.remove(color);
                          if (palette.isEmpty) palette.add(0xFF007AFF);
                          await update(
                            context,
                            'themeColors',
                            jsonEncode(palette),
                          );
                          if (context.mounted &&
                              config.number('themeSeed') == color) {
                            await update(context, 'themeSeed', palette.first);
                          }
                        }
                      },
                    ),
                  ],
                ),
              AddColorButton(onPressed: () => custom(context, config)),
            ],
          ),
        ),
      );
      content.add(
        PreviewChoiceGroup<String>(
          info: Info(label: localizedLabel(context, '配色风格'), glyph: AppGlyphs.palette),
          value: config.text('colorStyle', 'vivid'),
          choices: [
            for (final entry in const [
              ('vivid', '鲜明'),
              ('tinted', '染色'),
              ('soft', '柔和'),
              ('monochrome', '单色'),
            ])
              PreviewChoice(
                value: entry.$1,
                label: localizedLabel(context, entry.$2),
                pictogram: MiniScreenThumb(
                  screen: MiniScreen(
                    colorScheme: seededColorScheme(
                      seedColor: Color(config.number('themeSeed', 0xFF8D9BFF)),
                      brightness: current.brightness,
                      style: ColorStyle.values.byName(entry.$1),
                    ),
                    floatingBar: true,
                    liquidGlass: config.text('glassMode') != 'none',
                  ),
                ),
              ),
          ],
          onChanged: (v) => update(context, 'colorStyle', v),
        ),
      );
      content.add(
        TextButton(
          onPressed: () async {
            if (await confirm(
                  context,
                  context.tr('恢复默认颜色？', 'Reset colors?'),
                  context.tr(
                    '恢复 FlClash 默认主题色与鲜明配色风格。',
                    'Restore the default FlClash theme color and vivid color style.',
                  ),
                  accept: context.tr('恢复默认', 'Reset'),
                ) &&
                context.mounted) {
              await update(context, 'themeSeed', 0xFF007AFF);
              if (context.mounted) {
                await update(context, 'colorStyle', 'vivid');
              }
              if (context.mounted) {
                await update(
                  context,
                  'themeColors',
                  jsonEncode(defaultThemeColors),
                );
              }
              if (context.mounted) {
                await update(context, 'dynamicColor', false);
              }
            }
          },
          child: Text(context.tr('恢复默认颜色', 'Reset colors')),
        ),
      );

      content.add(
        PreviewChoiceGroup<String>(
          info: Info(label: localizedLabel(context, '玻璃效果'), glyph: AppGlyphs.liquidGlass),
          value: config.text('glassMode', 'standard'),
          choices: [
            for (final entry in const [
              ('none', '关闭'),
              ('standard', '标准'),
              ('ultra', '完整'),
            ])
              PreviewChoice(
                value: entry.$1,
                label: localizedLabel(context, entry.$2),
                pictogram: thumb(config, current, glass: entry.$1 != 'none'),
              ),
          ],
          onChanged: (v) => update(context, 'glassMode', v),
        ),
      );
      content.add(
        PreviewChoiceGroup<String>(
          info: Info(label: localizedLabel(context, '页面切换动画'), glyph: AppGlyphs.motion),
          value: config.text('tabAnimation', 'fade'),
          choices: [
            for (final entry in const [('slide', '滑动'), ('fade', '淡入淡出')])
              PreviewChoice(
                value: entry.$1,
                label: localizedLabel(context, entry.$2),
                pictogram: MiniScreenThumb(
                  screen: MiniScreen(
                    colorScheme: current,
                    floatingBar: true,
                    liquidGlass: config.text('glassMode') != 'none',
                    selected: 1,
                    previous: 0,
                    progress: .55,
                    tabAnimation: TabAnimation.values.byName(entry.$1),
                  ),
                ),
              ),
          ],
          onChanged: (v) => update(context, 'tabAnimation', v),
        ),
      );
      final scale =
          scaleDraft ??
          (double.tryParse(config.text('textScale', '1')) ?? 1).clamp(.85, 1.4);
      content.add(
        SurfaceCard(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Text(localizedLabel(context, '文字大小'), style: AppTextStyle.headline.of(context)),
              const SizedBox(height: 8),
              MediaQuery(
                data: MediaQuery.of(context)
                    .copyWith(textScaler: TextScaler.linear(scale)),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text('Aa', style: AppTextStyle.title1.of(context)),
                    const SizedBox(height: 8),
                    Text(context.tr(
                      '下载、历史、设置。调整到舒适的文字大小。',
                      'Downloads, History, Settings. Choose a comfortable text size.',
                    )),
                  ],
                ),
              ),
              const SizedBox(height: 16),
              Text('${(scale * 100).round()}%'),
              SliderTheme(
                data: SliderDefaultsM3(context),
                child: Slider(
                  min: .85,
                  max: 1.4,
                  divisions: 11,
                  value: scale,
                  onChanged: (v) => setState(() => scaleDraft = v),
                  onChangeEnd: (v) async {
                    await update(context, 'textScale', v.toStringAsFixed(2));
                    if (mounted) setState(() => scaleDraft = null);
                  },
                ),
              ),
              Text(context.tr(
                '同时尊重系统字号；系统关闭动画时会减弱界面动效。',
                'System text size also applies. Motion is reduced when system animations are off.',
              )),
            ],
          ),
        ),
      );
      final focusIndex = switch (widget.focusKey) {
        'appLanguage' => 0,
        'themeMode' => 2,
        'pureBlack' => 3,
        'themeSeed' || 'dynamicColor' || 'themeColors' => 4,
        'colorStyle' => 6,
        'glassMode' => 8,
        'resetColors' => 7,
        'tabAnimation' => 9,
        'textScale' => 10,
        _ => null,
      };
      if (!revealed && focusIndex != null) {
        revealed = true;
        WidgetsBinding.instance.addPostFrameCallback((_) {
          final context = target.currentContext;
          if (context != null) {
            Scrollable.ensureVisible(
              context,
              duration: context.motionDuration(
                const Duration(milliseconds: 300),
              ),
              alignment: .1,
            );
          }
        });
      }
      return CommonScaffold(
        title: localizedLabel(context, '外观与交互'),
        body: Builder(
          builder: (bodyContext) => SingleChildScrollView(
            key: const PageStorageKey('appearance'),
            padding: EdgeInsets.fromLTRB(
              16,
              bodyContext.contentTopPadding,
              16,
              24 + bodyContext.bottomInset,
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              spacing: 16,
              children: [
                for (var i = 0; i < content.length; i++)
                  KeyedSubtree(
                    key: i == focusIndex ? target : null,
                    child: content[i],
                  ),
              ],
            ),
          ),
        ),
      );
    },
  );
}

class CustomThemeColor extends StatefulWidget {
  const CustomThemeColor({
    super.key,
    required this.initial,
    required this.preview,
  });
  final Color initial;
  final Widget Function(Color) preview;
  @override
  State<CustomThemeColor> createState() => _CustomThemeColorState();
}

class _CustomThemeColorState extends State<CustomThemeColor> {
  late final controller = ValueNotifier<Color>(widget.initial);
  @override
  void dispose() {
    controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => CommonScaffold(
    title: context.tr('自定义颜色', 'Custom color'),
    confirmationAction: IconButtonData(
      glyph: AppGlyphs.check,
      tooltip: context.tr('确定', 'OK'),
      onPressed: () => Navigator.of(context).pop(controller.value.toARGB32()),
    ),
    body: AppList(
      children: [
        ValueListenableBuilder<Color>(
          valueListenable: controller,
          builder: (context, color, _) => SurfaceCard(
            child: Column(
              children: [
                widget.preview(color),
                const SizedBox(height: 16),
                HexColorField(
                  color: color,
                  onChanged: (v) => controller.value = v,
                ),
              ],
            ),
          ),
        ),
        Palette(controller: controller),
      ],
    ),
  );
}
