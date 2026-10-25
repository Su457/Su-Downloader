import 'package:collection/collection.dart';

import 'dart:async';
import 'dart:math' as math;

import 'package:flutter/services.dart';

import '../app_widgets.dart';

class HistoryPage extends StatefulWidget {
  const HistoryPage({super.key, required this.api, required this.scaffoldKey});
  final NativeApi api;
  final GlobalKey<CommonScaffoldState> scaffoldKey;
  @override
  State<HistoryPage> createState() => _HistoryPageState();
}

class _HistoryPageState extends State<HistoryPage> {
  List<Data> records = [];
  String query = '', filter = 'all';
  String? error;
  Timer? timer;
  int request = 0;
  final scroll = ScrollController();
  final cardKeys = <int, GlobalKey>{};
  int? focusedId;
  FocusedHistoryRoute? focusedRoute;
  @override
  void initState() {
    super.initState();
    widget.api.historyRevision.addListener(reload);
    reload();
  }

  @override
  void dispose() {
    widget.api.historyRevision.removeListener(reload);
    timer?.cancel();
    scroll.dispose();
    request++;
    super.dispose();
  }

  void search(String value) {
    timer?.cancel();
    setState(() => query = value);
    final token = ++request;
    timer = Timer(const Duration(milliseconds: 180), () => reload(token));
  }

  Future<void> reload([int? token]) async {
    final current = token ?? ++request;
    try {
      final result = await widget.api.history(query);
      if (!mounted || current != request) return;
      if (focusedId != null) {
        final before = records
            .where((r) => r.number('id') == focusedId)
            .firstOrNull;
        final after = result
            .where((r) => r.number('id') == focusedId)
            .firstOrNull;
        if (after == null ||
            before == null ||
            !const DeepCollectionEquality().equals(before, after)) {
          final route = focusedRoute;
          if (route?.isCurrent == true) route!.navigator!.pop();
        }
      }
      setState(() {
        records = result;
        error = null;
      });
    } catch (e) {
      if (mounted && current == request) setState(() => error = e.toString());
    }
  }

  bool matches(Data row) {
    final kind = row.text('mediaKind');
    return switch (filter) {
      'video' =>
        ['VIDEO', 'ANIMATED_GIF', 'MULTI_VIDEO'].contains(kind) &&
            !row.flag('isAudio'),
      'audio' => row.flag('isAudio'),
      'gallery' => !['VIDEO', 'ANIMATED_GIF', 'MULTI_VIDEO'].contains(kind),
      'completed' || 'failed' => row.text('status') == filter,
      _ => true,
    };
  }

  Future<void> action(Data row, String action) async {
    if (action == 'delete') {
      final mode = await showFloatingDialog<String>(
        context: context,
        child: Builder(
          builder: (dialogContext) => CommonDialog(
            title: '删除这条记录？',
            destructive: true,
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(dialogContext),
                child: const Text('取消'),
              ),
              TextButton(
                onPressed: () => Navigator.pop(dialogContext, 'record'),
                child: const Text('仅删除记录'),
              ),
              if (row.flag('fileExists'))
                TextButton(
                  onPressed: () => Navigator.pop(dialogContext, 'files'),
                  child: const Text('删除记录和文件'),
                ),
            ],
            child: Text(
              row.flag('fileExists')
                  ? '仅删除记录会保留文件。删除文件将处理以下文件或图集目录，此操作不可恢复：\n\n${(row['associatedFiles'] as List? ?? [row.text('savePath')]).join('\n')}'
                  : '文件不存在或已被移动，本次仅删除历史记录。',
            ),
          ),
        ),
      );
      if (mode == null || !mounted) return;
      await perform(
        context,
        () => widget.api.call<Object?>('historyAction', {
          'id': row.number('id'),
          'action': 'delete',
          'withFiles': mode == 'files',
        }),
      );
    } else {
      await perform(
        context,
        () => widget.api.call<Object?>('historyAction', {
          'id': row.number('id'),
          'action': action,
        }),
      );
    }
  }

  Future<void> focusCard(Data row) async {
    FocusManager.instance.primaryFocus?.unfocus();
    HapticFeedback.mediumImpact();
    final box = cardKeys[row.number('id')]?.currentContext?.findRenderObject();
    if (box is! RenderBox || !box.hasSize) return;
    final origin = box.localToGlobal(Offset.zero) & box.size;
    final route = FocusedHistoryRoute(
      origin: origin,
      reduceMotion: MediaQuery.disableAnimationsOf(context),
      preview: _HistoryCard(api: widget.api, row: row),
      actions: [
        if (row.text('status') == 'failed') ('retry', '重试', AppGlyphs.refresh),
        ('folder', '打开所在文件夹', AppGlyphs.openExternal),
        ('delete', '删除', AppGlyphs.delete),
      ],
    );
    setState(() {
      focusedId = row.number('id');
      focusedRoute = route;
    });
    final selected = await Navigator.of(context).push<String>(route);
    await route.completed;
    if (!mounted) return;
    setState(() {
      focusedId = null;
      focusedRoute = null;
    });
    if (selected != null) await action(row, selected);
  }

  @override
  Widget build(BuildContext context) {
    final visible = records.where(matches).toList();
    return CommonScaffold(
      key: widget.scaffoldKey,
      title: '历史',
      searchInBar: true,
      searchState: AppBarSearchState(onSearch: search),
      menuItems: [
        CommonPopupMenuItem(
          glyph: AppGlyphs.clearAll,
          label: '清空历史记录',
          danger: true,
          onPressed: () async {
            if (await confirm(
                  context,
                  '清空历史记录？',
                  '将清空已完成、失败和取消的记录，已下载文件会保留。',
                  accept: '清空记录',
                  destructive: true,
                ) &&
                context.mounted) {
              await perform(
                context,
                () => widget.api.call<Object?>('clearHistory'),
              );
            }
          },
        ),
      ],
      body: Builder(
        builder: (context) => CustomScrollView(
          controller: scroll,
          keyboardDismissBehavior: ScrollViewKeyboardDismissBehavior.onDrag,
          slivers: [
            SliverPadding(
              padding: EdgeInsets.fromLTRB(
                16,
                context.contentTopPadding,
                16,
                14,
              ),
              sliver: SliverToBoxAdapter(
                child: SingleChildScrollView(
                  scrollDirection: Axis.horizontal,
                  child: Row(
                    spacing: 8,
                    children: [
                      for (final item in const [
                        ('all', '全部'),
                        ('video', '视频'),
                        ('gallery', '图集'),
                        ('audio', '音频'),
                        ('completed', '已完成'),
                        ('failed', '失败'),
                      ])
                        ChoiceChip(
                          label: Text(item.$2),
                          selected: filter == item.$1,
                          onSelected: (_) => setState(() => filter = item.$1),
                        ),
                    ],
                  ),
                ),
              ),
            ),
            if (error != null)
              SliverToBoxAdapter(
                child: Padding(
                  padding: const EdgeInsets.all(16),
                  child: Text('加载失败：$error'),
                ),
              ),
            if (visible.isEmpty)
              SliverPadding(
                padding: const EdgeInsets.all(16),
                sliver: SliverToBoxAdapter(
                  child: EmptyCard(
                    query.isEmpty ? '还没有历史记录' : '没有匹配的记录',
                    query.isEmpty ? '完成或失败的下载会显示在这里' : '换个关键词或分类试试',
                  ),
                ),
              ),
            SliverPadding(
              padding: EdgeInsets.fromLTRB(16, 0, 16, 24 + context.bottomInset),
              sliver: SliverList.builder(
                itemCount: visible.length,
                itemBuilder: (context, i) {
                  final row = visible[i];
                  final id = row.number('id');
                  return Padding(
                    padding: const EdgeInsets.only(bottom: 10),
                    child: Opacity(
                      opacity: focusedId == id ? 0 : 1,
                      child: GestureDetector(
                        key: cardKeys.putIfAbsent(id, GlobalKey.new),
                        onLongPress: () => focusCard(row),
                        child: _HistoryCard(
                          api: widget.api,
                          row: row,
                          onTap: () {
                            FocusManager.instance.primaryFocus?.unfocus();
                            action(row, 'open');
                          },
                        ),
                      ),
                    ),
                  );
                },
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _HistoryCard extends StatelessWidget {
  const _HistoryCard({required this.api, required this.row, this.onTap});
  final NativeApi api;
  final Data row;
  final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) => SurfaceCard(
    onTap: onTap,
    child: Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      spacing: 12,
      children: [
        NativeThumbnail(api: api, url: row.text('thumbnail')),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                row.text('title'),
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
                style: AppTextStyle.headline.of(context),
              ),
              const SizedBox(height: 8),
              Text(
                '${row.text('site')} · ${statusLabel(row.text('status'))}',
                style: AppTextStyle.footnote
                    .of(context)
                    .copyWith(
                      color: row.text('status') == 'failed'
                          ? context.colorScheme.error
                          : context.colorScheme.onSurfaceVariant,
                    ),
              ),
              const SizedBox(height: 4),
              Text(
                '${bytes(row.number('fileSize'))} · ${row.text('downloadTime')}',
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: AppTextStyle.caption1.of(context),
              ),
            ],
          ),
        ),
      ],
    ),
  );
}

class FocusedHistoryRoute extends PopupRoute<String> {
  FocusedHistoryRoute({
    required this.origin,
    this.reduceMotion = false,
    required this.preview,
    required this.actions,
  });
  final bool reduceMotion;
  final Rect origin;
  final Widget preview;
  final List<(String, String, Glyph)> actions;
  @override
  Color get barrierColor => Colors.black.withValues(alpha: .38);
  @override
  bool get barrierDismissible => true;
  @override
  String get barrierLabel => '关闭操作菜单';
  @override
  Duration get transitionDuration =>
      reduceMotion ? Duration.zero : const Duration(milliseconds: 450);
  @override
  Duration get reverseTransitionDuration =>
      reduceMotion ? Duration.zero : const Duration(milliseconds: 300);
  @override
  Widget buildPage(
    BuildContext context,
    Animation<double> animation,
    Animation<double> secondary,
  ) {
    final screen = MediaQuery.sizeOf(context);
    final safe = MediaQuery.paddingOf(context);
    final width = math.min(screen.width - 32, origin.width * 1.03);
    final maxHeight = screen.height - safe.vertical - 32;
    final cardHeight = math.min(origin.height * 1.03, maxHeight * .48);
    final menuHeight = math.min(
      actions.length * 54.0,
      maxHeight - cardHeight - 12,
    );
    final total = cardHeight + 12 + menuHeight;
    final top = origin.top.clamp(
      safe.top + 16,
      math.max(safe.top + 16, screen.height - safe.bottom - total - 16),
    );
    final target = Rect.fromLTWH(
      (screen.width - width) / 2,
      top.toDouble(),
      width,
      cardHeight,
    );
    return AnimatedBuilder(
      animation: animation,
      builder: (context, _) {
        final t = Curves.easeOutCubic.transform(animation.value);
        final rect = Rect.lerp(origin, target, t)!;
        return Stack(
          children: [
            Positioned.fromRect(
              rect: rect,
              child: IgnorePointer(child: preview),
            ),
            Positioned(
              left: target.left,
              top: rect.bottom + 12,
              width: width,
              height: menuHeight,
              child: Opacity(
                opacity: t,
                child: Transform.translate(
                  offset: Offset(0, 12 * (1 - t)),
                  child: Material(
                    color: Colors.transparent,
                    child: CommonCard(
                      radius: AppCorner.xl,
                      child: ListView(
                        padding: EdgeInsets.zero,
                        shrinkWrap: true,
                        children: [
                          for (final item in actions)
                            ListTile(
                              leading: GlyphIcon(
                                item.$3,
                                color: item.$1 == 'delete'
                                    ? context.colorScheme.error
                                    : null,
                              ),
                              title: Text(
                                item.$2,
                                style: TextStyle(
                                  color: item.$1 == 'delete'
                                      ? context.colorScheme.error
                                      : null,
                                ),
                              ),
                              onTap: () => Navigator.pop(context, item.$1),
                            ),
                        ],
                      ),
                    ),
                  ),
                ),
              ),
            ),
          ],
        );
      },
    );
  }
}
