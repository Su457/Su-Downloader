import 'package:flutter/services.dart' show PlatformException;
export 'package:fl_clash/ui/icons/app_glyphs.dart';
export 'package:fl_clash/ui/icons/glyph_icon.dart';
export 'package:fl_clash/ui/icons/glyph.dart';
import 'package:fl_clash/ui/icons/app_glyphs.dart';
import 'package:fl_clash/ui/icons/glyph_icon.dart';

import 'dart:io';

import 'package:material_ui/material_ui.dart';
import 'package:fl_clash/ui/ui.dart';

import 'native_api.dart';

export 'package:material_ui/material_ui.dart';
export 'package:fl_clash/ui/ui.dart';

export 'native_api.dart';

Future<T?> perform<T>(BuildContext context, Future<T> Function() action) async {
  try {
    return await action();
  } catch (e) {
    if (context.mounted) {
      final message = e is PlatformException
          ? e.message ?? '操作失败'
          : e.toString();
      ScaffoldMessenger.of(context)
          .showSnackBar(SnackBar(content: Text(message)));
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

String statusLabel(String status) =>
    const {
      'queued': '等待中',
      'starting': '准备中',
      'downloading': '下载中',
      'paused': '已暂停',
      'processing': '处理中',
      'cancelling': '正在取消',
      'cancelled': '已取消',
      'completed': '已完成',
      'failed': '失败',
    }[status] ??
    status;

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

  @override
  void didUpdateWidget(ScrollingSegments<T> oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.value == widget.value) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !controller.hasClients) return;
      final position = controller.position;
      if (position.maxScrollExtent <= 0) return;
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
      return SingleChildScrollView(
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
  String accept = '确认',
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
              child: const Text('取消'),
            ),
            TextButton(
              onPressed: () => Navigator.pop(dialogContext, true),
              child: Text(accept),
            ),
          ],
          child: Text(message),
        ),
      ),
    ) ??
    false;

Future<void> showDetails(BuildContext context, NativeApi api, Data task) =>
    showSheet<void>(
      context: context,
      builder: (_) => CommonScaffold(
        title: '任务详情',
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
                  Text(statusLabel(task.text('status'))),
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
            for (final action in (task['actions'] as List? ?? []))
              SurfaceCard(
                onTap: () => perform(
                  context,
                  () => api.taskAction(task.text('taskId'), '$action'),
                ),
                child: Text(
                  const {
                        'pause': '暂停',
                        'resume': '继续',
                        'cancel': '取消任务',
                        'retry': '重新下载',
                        'open': '播放 / 打开',
                        'folder': '打开所在文件夹',
                        'remove': '从队列移除',
                      }['$action'] ??
                      '$action',
                ),
              ),
          ],
        ),
      ),
    );
