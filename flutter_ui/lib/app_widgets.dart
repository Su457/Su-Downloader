import 'package:flutter/services.dart' show PlatformException;
export 'package:fl_clash/ui/icons/app_glyphs.dart';
export 'package:fl_clash/ui/icons/glyph_icon.dart';
export 'package:fl_clash/ui/icons/glyph.dart';
import 'package:fl_clash/ui/icons/app_glyphs.dart';
import 'package:fl_clash/ui/icons/glyph.dart';
import 'package:fl_clash/ui/icons/glyph_icon.dart';

import 'dart:io';

import 'package:material_ui/material_ui.dart';
import 'package:fl_clash/ui/ui.dart';

import 'l10n.dart';
import 'native_api.dart';

export 'package:material_ui/material_ui.dart';
export 'package:fl_clash/ui/ui.dart';

export 'l10n.dart';
export 'native_api.dart';

void showAppNotice(
  BuildContext context,
  String message, {
  bool isError = false,
  Glyph? glyph,
}) {
  final messenger = ScaffoldMessenger.maybeOf(context);
  if (messenger == null) return;
  final scheme = context.colorScheme;
  final accent = isError ? scheme.error : scheme.primary;
  final bottomInset = context.bottomInset;
  final bottomMargin = bottomInset > 0 ? bottomInset + 12 : 16.0;
  messenger
    ..clearSnackBars()
    ..showSnackBar(
      SnackBar(
        behavior: SnackBarBehavior.floating,
        margin: EdgeInsets.fromLTRB(16, 0, 16, bottomMargin),
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
        duration: Duration(milliseconds: isError ? 3200 : 2400),
        content: Row(
          spacing: 10,
          children: [
            GlyphIcon(
              glyph ?? (isError ? AppGlyphs.warning : AppGlyphs.checkCircle),
              size: 18,
              color: accent,
            ),
            Expanded(
              child: Text(
                message,
                maxLines: 3,
                overflow: TextOverflow.ellipsis,
                style: AppTextStyle.subheadline
                    .of(context)
                    .copyWith(color: scheme.onSurface),
              ),
            ),
          ],
        ),
      ),
    );
}

class AppProgressBar extends StatelessWidget {
  const AppProgressBar({super.key, this.value, this.minHeight = 6});
  final double? value;
  final double minHeight;

  @override
  Widget build(BuildContext context) => ClipRRect(
    borderRadius: BorderRadius.circular(999),
    child: LinearProgressIndicator(minHeight: minHeight, value: value),
  );
}

class AppActionChip extends StatelessWidget {
  const AppActionChip({
    super.key,
    required this.label,
    required this.onPressed,
    this.glyph,
    this.primary = false,
  });

  final String label;
  final VoidCallback? onPressed;
  final Glyph? glyph;
  final bool primary;

  @override
  Widget build(BuildContext context) {
    final scheme = context.colorScheme;
    final style = ButtonStyle(
      minimumSize: const WidgetStatePropertyAll(Size(0, 34)),
      padding: const WidgetStatePropertyAll(
        EdgeInsets.symmetric(horizontal: 12, vertical: 6),
      ),
      tapTargetSize: MaterialTapTargetSize.shrinkWrap,
      visualDensity: VisualDensity.compact,
      textStyle: WidgetStatePropertyAll(
        AppTextStyle.footnote.of(context, emphasized: primary),
      ),
      shape: WidgetStatePropertyAll(
        RoundedSuperellipseBorder(borderRadius: AppRadius.md),
      ),
    );
    final child = glyph == null
        ? Text(label)
        : Row(
            mainAxisSize: MainAxisSize.min,
            spacing: 5,
            children: [GlyphIcon(glyph!, size: 15), Text(label)],
          );
    if (primary) {
      return FilledButton.tonal(
        onPressed: onPressed,
        style: style,
        child: child,
      );
    }
    return OutlinedButton(
      onPressed: onPressed,
      style: style.copyWith(
        side: WidgetStatePropertyAll(
          BorderSide(color: scheme.outlineVariant.withValues(alpha: 0.7)),
        ),
      ),
      child: child,
    );
  }
}

Future<T?> perform<T>(BuildContext context, Future<T> Function() action) async {
  try {
    return await action();
  } catch (e) {
    if (context.mounted) {
      final message = e is PlatformException
          ? e.message ?? context.tr('操作失败', 'Action failed')
          : e.toString();
      showAppNotice(context, message, isError: true);
    }
    return null;
  }
}

String bytes(num value) {
  if (value < 1024) return '${value.toInt()} B';
  if (value < 1048576) return '${(value / 1024).toStringAsFixed(1)} KB';
  if (value < 1073741824) return '${(value / 1048576).toStringAsFixed(1)} MB';
  return '${(value / 1073741824).toStringAsFixed(2)} GB';
}

class AppList extends StatelessWidget {
  const AppList({
    super.key,
    required this.children,
    this.controller,
    this.topPadding,
    this.bottomPadding,
  });
  final double? topPadding, bottomPadding;
  final List<Widget> children;
  final ScrollController? controller;
  @override
  Widget build(BuildContext context) => ListView.separated(
    controller: controller,
    padding: EdgeInsets.fromLTRB(
      16,
      topPadding ?? context.contentTopPadding,
      16,
      bottomPadding ?? 24 + context.bottomInset,
    ),
    keyboardDismissBehavior: ScrollViewKeyboardDismissBehavior.onDrag,
    itemCount: children.length,
    separatorBuilder: (_, _) => const SizedBox(height: 10),
    itemBuilder: (_, i) => children[i],
  );
}

class SurfaceCard extends StatelessWidget {
  const SurfaceCard({
    super.key,
    required this.child,
    this.onTap,
    this.glass = false,
  });
  final bool glass;
  final Widget child;
  final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) {
    if (glass && LiquidGlassScope.of(context)) {
      return LiquidGlass(
        style: LiquidGlassStyle.regular(context.colorScheme),
        borderRadius: AppRadius.xl,
        child: Material(
          color: Colors.transparent,
          shape: AppShape.xl,
          clipBehavior: Clip.antiAlias,
          child: InkWell(
            customBorder: AppShape.xl,
            onTap: onTap,
            child: Padding(padding: const EdgeInsets.all(16), child: child),
          ),
        ),
      );
    }
    return CommonCard(
      radius: AppCorner.xl,
      padding: const EdgeInsets.all(16),
      onPressed: onTap,
      child: child,
    );
  }
}

/// Keeps the selected segment in view on narrow screens.
class ScrollingSegments<T> extends StatefulWidget {
  const ScrollingSegments({
    super.key,
    required this.segments,
    required this.value,
    required this.onChanged,
    this.indicator,
  });
  final List<(T, String)> segments;
  final Widget? indicator;
  final T value;
  final ValueChanged<T> onChanged;
  @override
  State<ScrollingSegments<T>> createState() => _ScrollingSegmentsState<T>();
}

class _ScrollingSegmentsState<T> extends State<ScrollingSegments<T>> {
  final controller = ScrollController();
  bool _fadeLeft = false;
  bool _fadeRight = false;
  double? _lastWidth;
  int? _lastCount;

  @override
  void initState() {
    super.initState();
    controller.addListener(_syncFade);
    WidgetsBinding.instance.addPostFrameCallback((_) => _syncFade());
  }

  void _syncFade() {
    if (!mounted || !controller.hasClients) return;
    final position = controller.position;
    if (!position.hasContentDimensions) return;
    final left = position.pixels > 1;
    final right = position.pixels < position.maxScrollExtent - 1;
    if (left == _fadeLeft && right == _fadeRight) return;
    setState(() {
      _fadeLeft = left;
      _fadeRight = right;
    });
  }

  @override
  void didUpdateWidget(ScrollingSegments<T> oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.segments.length != widget.segments.length) {
      WidgetsBinding.instance.addPostFrameCallback((_) => _syncFade());
    }
    if (oldWidget.value == widget.value) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !controller.hasClients) return;
      final position = controller.position;
      if (position.maxScrollExtent <= 0) {
        _syncFade();
        return;
      }
      final index = widget.segments.indexWhere((s) => s.$1 == widget.value);
      if (index < 0) return;
      final viewport = position.viewportDimension;
      final segmentWidth =
          (viewport + position.maxScrollExtent - 8) / widget.segments.length;
      final center = 4 + (index + .5) * segmentWidth;
      final offset = (center - viewport / 2).clamp(
        0.0,
        position.maxScrollExtent,
      );
      final duration = context.motionDuration(
        const Duration(milliseconds: 250),
      );
      if (duration == Duration.zero) {
        controller.jumpTo(offset);
      } else {
        controller.animateTo(
          offset,
          duration: duration,
          curve: Curves.easeOutCubic,
        );
      }
    });
  }

  @override
  void dispose() {
    controller.removeListener(_syncFade);
    controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, constraints) {
      final style = AppTextStyle.subheadline.of(context);
      var segmentWidth = 72.0;
      for (final segment in widget.segments) {
        final painter = TextPainter(
          text: TextSpan(text: segment.$2, style: style),
          textDirection: Directionality.of(context),
          textScaler: MediaQuery.textScalerOf(context),
        )..layout();
        segmentWidth = (painter.width + 32).clamp(
          segmentWidth,
          double.infinity,
        );
        painter.dispose();
      }
      final width = (segmentWidth * widget.segments.length + 8).clamp(
        constraints.maxWidth,
        double.infinity,
      );
      if (_lastWidth != width || _lastCount != widget.segments.length) {
        _lastWidth = width;
        _lastCount = widget.segments.length;
        WidgetsBinding.instance.addPostFrameCallback((_) => _syncFade());
      }
      final surface = context.raisedSurfaceLevel.colorOf(context.colorScheme);
      final clear = surface.withValues(alpha: 0);
      return ClipPath(
        clipper: ShapeBorderClipper(shape: AppShape.full),
        child: Stack(
          children: [
            SingleChildScrollView(
              controller: controller,
              scrollDirection: Axis.horizontal,
              child: SizedBox(
                width: width,
                child: SegmentedControl<T>(
                  segments: widget.segments,
                  indicator: widget.indicator,
                  value: widget.value,
                  onChanged: widget.onChanged,
                ),
              ),
            ),
            if (_fadeLeft)
              Positioned(
                left: 0,
                top: 0,
                bottom: 0,
                width: 20,
                child: IgnorePointer(
                  child: DecoratedBox(
                    decoration: BoxDecoration(
                      gradient: LinearGradient(
                        begin: Alignment.centerLeft,
                        end: Alignment.centerRight,
                        colors: [surface, clear],
                      ),
                    ),
                  ),
                ),
              ),
            if (_fadeRight)
              Positioned(
                right: 0,
                top: 0,
                bottom: 0,
                width: 20,
                child: IgnorePointer(
                  child: DecoratedBox(
                    decoration: BoxDecoration(
                      gradient: LinearGradient(
                        begin: Alignment.centerRight,
                        end: Alignment.centerLeft,
                        colors: [surface, clear],
                      ),
                    ),
                  ),
                ),
              ),
          ],
        ),
      );
    },
  );
}

class EmptyCard extends StatelessWidget {
  const EmptyCard(this.title, this.description, {super.key, this.action});
  final String title, description;
  final Widget? action;
  @override
  Widget build(BuildContext context) => SurfaceCard(
    child: Padding(
      padding: const EdgeInsets.symmetric(vertical: 30),
      child: Column(
        children: [
          GlyphIcon(
            AppGlyphs.cloudDownload,
            size: 40,
            color: context.colorScheme.primary,
          ),
          const SizedBox(height: 16),
          Text(title, style: AppTextStyle.headline.of(context)),
          const SizedBox(height: 8),
          Text(
            description,
            textAlign: TextAlign.center,
            style: AppTextStyle.footnote
                .of(context)
                .copyWith(color: context.colorScheme.onSurfaceVariant),
          ),
          if (action != null)
            Padding(padding: const EdgeInsets.only(top: 16), child: action!),
        ],
      ),
    ),
  );
}

class NativeThumbnail extends StatelessWidget {
  const NativeThumbnail({super.key, required this.api, required this.url});
  final NativeApi api;
  final String url;
  @override
  Widget build(BuildContext context) => ClipPath(
    clipper: ShapeBorderClipper(shape: AppShape.md),
    child: SizedBox(
      width: 100,
      height: 70,
      child: ColoredBox(
        color: context.colorScheme.surfaceContainerHigh,
        child: FutureBuilder<String?>(
          future: api.thumbnail(url),
          builder: (context, snapshot) {
            Widget fallback() => Center(
              child: GlyphIcon(
                AppGlyphs.photos,
                color: context.colorScheme.onSurfaceVariant,
              ),
            );
            if (!snapshot.hasData) return fallback();
            return Image.file(
              File(snapshot.data!),
              fit: BoxFit.cover,
              cacheWidth: 400,
              errorBuilder: (_, _, _) => fallback(),
            );
          },
        ),
      ),
    ),
  );
}

Future<bool> confirm(
  BuildContext context,
  String title,
  String message, {
  String? accept,
  bool destructive = false,
}) async =>
    await showFloatingDialog<bool>(
      context: context,
      child: Builder(
        builder: (dialogContext) => CommonDialog(
          title: title,
          destructive: destructive,
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(dialogContext, false),
              child: Text(dialogContext.tr('取消', 'Cancel')),
            ),
            TextButton(
              onPressed: () => Navigator.pop(dialogContext, true),
              child: Text(accept ?? dialogContext.tr('确认', 'Confirm')),
            ),
          ],
          child: Text(message),
        ),
      ),
    ) ??
    false;

Future<void> showDetails(
  BuildContext context,
  Data task,
  List<CommonPopupMenuItem> items,
) =>
    showSheet<void>(
      context: context,
      builder: (sheetContext) => CommonScaffold(
        title: sheetContext.tr('任务详情', 'Download details'),
        body: AppList(
          children: [
            SurfaceCard(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    task.text('title'),
                    style: AppTextStyle.headline.of(context),
                  ),
                  const SizedBox(height: 12),
                  Text(statusLabelFor(sheetContext, task.text('status'))),
                  const SizedBox(height: 8),
                  SelectableText(task.text('url')),
                  const SizedBox(height: 12),
                  SelectableText(
                    task.text('resultPath', task.text('outputDir')),
                  ),
                  if (task.text('error').isNotEmpty)
                    Padding(
                      padding: const EdgeInsets.only(top: 12),
                      child: SelectableText(task.text('error')),
                    ),
                ],
              ),
            ),
            if (items.isNotEmpty)
              generateSection(
                items: [
                  for (final item in items)
                    ListItem(
                      leading: item.glyph == null
                          ? null
                          : GlyphIcon(
                              item.glyph!,
                              color: item.danger
                                  ? sheetContext.colorScheme.error
                                  : null,
                            ),
                      title: Text(
                        item.label,
                        style: item.danger
                            ? TextStyle(color: sheetContext.colorScheme.error)
                            : null,
                      ),
                      onTap: () {
                        Navigator.of(sheetContext).pop();
                        item.onPressed?.call();
                      },
                    ),
                ],
              ),
          ],
        ),
      ),
    );
