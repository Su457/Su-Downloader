import 'dart:async';
import 'dart:convert';

import 'package:flutter/physics.dart';
import 'package:flutter/scheduler.dart' show Ticker;

import '../app_widgets.dart';

class HistoryPage extends StatefulWidget {
  const HistoryPage({super.key, required this.api, required this.scaffoldKey});
  final NativeApi api;
  final GlobalKey<CommonScaffoldState> scaffoldKey;
  @override
  State<HistoryPage> createState() => _HistoryPageState();
}

class _HistoryPageState extends State<HistoryPage> {
  static const filters = [
    ('all', '全部'),
    ('video', '视频'),
    ('gallery', '图集'),
    ('audio', '音频'),
    ('completed', '已完成'),
    ('failed', '失败'),
  ];
  final pages = PageController(keepPage: false);
  int filterIndex = 0;
  List<Data> records = [];
  String query = '';
  String? error;
  Timer? timer;
  int request = 0;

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
    pages.dispose();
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
      setState(() {
        records = result;
        error = null;
      });
    } catch (e) {
      if (mounted && current == request) setState(() => error = e.toString());
    }
  }

  bool matches(Data row, String filter) {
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
      final files =
          (row['associatedFiles'] as List?)?.whereType<String>().toList() ??
          <String>[];
      final canDeleteFiles = row.flag('fileExists') && files.isNotEmpty;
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
              if (canDeleteFiles)
                TextButton(
                  onPressed: () => Navigator.pop(dialogContext, 'files'),
                  child: const Text('删除记录和文件'),
                ),
            ],
            child: SingleChildScrollView(
              child: Text(
                canDeleteFiles
                    ? '仅删除记录会保留文件。选择“删除记录和文件”将删除以下 ${files.length} 个文件，操作不可恢复。\n\n${files.join('\n')}'
                    : '未找到可删除的文件，本次仅删除历史记录。',
              ),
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
          if (mode == 'files') 'confirmedFiles': files,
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

  bool canShare(Data row) =>
      row.text('status') == 'completed' && row.flag('fileExists');

  Future<void> details(Data row) => showSheet<void>(
    context: context,
    builder: (_) => CommonScaffold(
      title: '历史详情',
      body: AppList(
        children: [
          SurfaceCard(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              spacing: 12,
              children: [
                Text(
                  row.text('title'),
                  style: AppTextStyle.headline.of(context),
                ),
                Text(
                  '${row.text('site')} · ${statusLabel(row.text('status'))}',
                ),
                SelectableText(row.text('url')),
                SelectableText(
                  row.text('savePath').isEmpty
                      ? '保存路径未记录'
                      : row.text('savePath'),
                ),
                Text('下载时间：${row.text('downloadTime')}'),
                Text('文件大小：${bytes(row.number('fileSize'))}'),
                if (row.text('quality').isNotEmpty)
                  Text(
                    '清晰度：${row.text('quality') == 'best' ? '自动最佳' : row.text('quality')}',
                  ),
                if (row.text('fileFormat').isNotEmpty)
                  Text('格式：${row.text('fileFormat').toUpperCase()}'),
                if (row.text('error').isNotEmpty)
                  SelectableText(row.text('error')),
              ],
            ),
          ),
          generateSection(
            items: [
              if (row.flag('fileExists'))
                ListItem(
                  title: const Text('播放 / 打开'),
                  onTap: () => action(row, 'open'),
                ),
              if (canShare(row))
                ListItem(
                  title: const Text('分享'),
                  onTap: () => action(row, 'share'),
                ),
              if (row.flag('canSaveToGallery'))
                ListItem(
                  title: const Text('存入相册'),
                  onTap: () => action(row, 'saveToGallery'),
                ),
              ListItem(
                title: const Text('打开所在文件夹'),
                onTap: () => action(row, 'folder'),
              ),
              if (row.text('status') == 'failed')
                ListItem(
                  title: const Text('重试'),
                  onTap: () => action(row, 'retry'),
                ),
            ],
          ),
        ],
      ),
    ),
  );

  @override
  Widget build(BuildContext context) {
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
        builder: (context) => Column(
          children: [
            Padding(
              padding: EdgeInsets.fromLTRB(
                16,
                context.contentTopPadding,
                16,
                14,
              ),
              child: ScrollingSegments<String>(
                segments: filters,
                value: filters[filterIndex].$1,
                indicator: ListenableBuilder(
                  listenable: pages,
                  builder: (context, _) => _HistoryIndicator(
                    page:
                        pages.hasClients && pages.position.hasContentDimensions
                        ? pages.page ?? filterIndex.toDouble()
                        : filterIndex.toDouble(),
                    count: filters.length,
                  ),
                ),
                onChanged: (value) => pages.jumpToPage(
                  filters.indexWhere((segment) => segment.$1 == value),
                ),
              ),
            ),
            Expanded(
              child: PageView.builder(
                controller: pages,
                itemCount: filters.length,
                onPageChanged: (index) => setState(() => filterIndex = index),
                itemBuilder: buildList,
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget buildList(BuildContext context, int index) {
    final (filter, label) = filters[index];
    final visible = records.where((row) => matches(row, filter)).toList();
    return CustomScrollView(
      key: PageStorageKey('history-$filter'),
      primary: false,
      keyboardDismissBehavior: ScrollViewKeyboardDismissBehavior.onDrag,
      slivers: [
        if (error != null)
          SliverToBoxAdapter(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Text('加载失败：$error'),
            ),
          )
        else if (visible.isEmpty)
          SliverPadding(
            padding: const EdgeInsets.all(16),
            sliver: SliverToBoxAdapter(
              child: switch ((query.isEmpty, filter)) {
                (false, _) => const EmptyCard('没有匹配的记录', '换个关键词或分类试试'),
                (true, 'all') => const EmptyCard('还没有历史记录', '完成或失败的下载会显示在这里'),
                _ => EmptyCard('暂无$label记录', '左右滑动可查看其他分类'),
              },
            ),
          ),
        SliverPadding(
          padding: EdgeInsets.fromLTRB(16, 0, 16, 24 + context.bottomInset),
          sliver: SliverList.builder(
            itemCount: visible.length,
            itemBuilder: (context, i) {
              final row = visible[i];
              return Padding(
                padding: const EdgeInsets.only(bottom: 10),
                child: ContextMenuRegion(
                  key: ValueKey(jsonEncode(row)),
                  menuItems: [
                    if (canShare(row))
                      CommonPopupMenuItem(
                        glyph: AppGlyphs.send,
                        label: '分享',
                        onPressed: () => action(row, 'share'),
                      ),
                    if (row.flag('canSaveToGallery'))
                      CommonPopupMenuItem(
                        glyph: AppGlyphs.export,
                        label: '存入相册',
                        onPressed: () => action(row, 'saveToGallery'),
                      ),
                    if (row.text('status') == 'failed')
                      CommonPopupMenuItem(
                        glyph: AppGlyphs.refresh,
                        label: '重试',
                        onPressed: () => action(row, 'retry'),
                      ),
                    CommonPopupMenuItem(
                      glyph: AppGlyphs.openExternal,
                      label: '打开所在文件夹',
                      onPressed: () => action(row, 'folder'),
                    ),
                    CommonPopupMenuItem(
                      glyph: AppGlyphs.delete,
                      label: '删除',
                      danger: true,
                      onPressed: () => action(row, 'delete'),
                    ),
                  ],
                  child: _HistoryCard(
                    api: widget.api,
                    row: row,
                    onTap: () {
                      FocusManager.instance.primaryFocus?.unfocus();
                      details(row);
                    },
                    onOpen: row.flag('fileExists') ? () => action(row, 'open') : null,
                    onShare: canShare(row) ? () => action(row, 'share') : null,
                  ),
                ),
              );
            },
          ),
        ),
      ],
    );
  }
}

/// The leading edge tracks the page quickly. The softer edge catches up
/// and briefly squeezes the pill as it settles.
class _HistoryIndicator extends StatefulWidget {
  const _HistoryIndicator({required this.page, required this.count});
  final double page;
  final int count;

  @override
  State<_HistoryIndicator> createState() => _HistoryIndicatorState();
}

class _HistoryIndicatorState extends State<_HistoryIndicator>
    with SingleTickerProviderStateMixin {
  static const fast = SpringDescription(mass: 1, stiffness: 1250, damping: 65);
  static const soft = SpringDescription(mass: 1, stiffness: 390, damping: 23);
  late final Ticker ticker;
  late double front, back;
  double frontSpeed = 0, backSpeed = 0, direction = 1;
  Duration previous = Duration.zero;

  @override
  void initState() {
    super.initState();
    ticker = createTicker(tick);
    front = back = widget.page;
  }

  @override
  void didUpdateWidget(_HistoryIndicator oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.page == widget.page) return;
    direction = (widget.page - oldWidget.page).sign;
    if (context.disableAnimations) {
      settle();
    } else if (!ticker.isActive) {
      previous = Duration.zero;
      ticker.start();
    }
  }

  void settle() {
    ticker.stop();
    front = back = widget.page;
    frontSpeed = backSpeed = 0;
  }

  void tick(Duration elapsed) {
    final dt =
        (elapsed - previous).inMicroseconds / Duration.microsecondsPerSecond;
    previous = elapsed;
    if (dt <= 0) return;
    final lead = SpringSimulation(fast, front, widget.page, frontSpeed);
    final tail = SpringSimulation(soft, back, widget.page, backSpeed);
    setState(() {
      if (lead.isDone(dt) && tail.isDone(dt)) {
        settle();
      } else {
        front = lead.x(dt);
        frontSpeed = lead.dx(dt);
        back = tail.x(dt);
        backSpeed = tail.dx(dt);
      }
    });
  }

  @override
  void dispose() {
    ticker.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final stretch = ((front - back) * direction).clamp(-.12, .48);
    final width = 1 + stretch;
    final start = (front - (direction > 0 ? stretch : 0)).clamp(
      0.0,
      widget.count - width,
    );
    return Align(
      alignment: AlignmentDirectional(
        2 * start / (widget.count - width) - 1,
        0,
      ),
      child: FractionallySizedBox(
        widthFactor: width / widget.count,
        heightFactor: 1 - stretch * .30,
        child: DecoratedBox(
          key: const ValueKey('history-indicator'),
          decoration: ShapeDecoration(
            color: context.colorScheme.primary,
            shape: AppShape.full,
          ),
        ),
      ),
    );
  }
}

class _HistoryCard extends StatelessWidget {
  const _HistoryCard({
    required this.api,
    required this.row,
    this.onTap,
    this.onOpen,
    this.onShare,
  });
  final NativeApi api;
  final Data row;
  final VoidCallback? onTap, onOpen, onShare;
  @override
  Widget build(BuildContext context) => SurfaceCard(
    glass: true,
    onTap: onTap,
    child: Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      spacing: 12,
      children: [
        Semantics(
          label: onOpen == null ? null : '播放或打开 ${row.text('title')}',
          button: onOpen != null,
          child: GestureDetector(
            onTap: onOpen,
            child: NativeThumbnail(api: api, url: row.text('thumbnail')),
          ),
        ),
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
        if (onShare != null)
          IconButton(
            tooltip: '分享',
            onPressed: onShare,
            icon: const GlyphIcon(AppGlyphs.send),
          ),
      ],
    ),
  );
}
