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
  List<(String, String)> get filters => [
    ('all', context.tr('全部', 'All')),
    ('video', context.tr('视频', 'Video')),
    ('gallery', context.tr('图集', 'Gallery')),
    ('audio', context.tr('音频', 'Audio')),
    ('completed', context.tr('已完成', 'Completed')),
    ('failed', context.tr('失败', 'Failed')),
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
            title: context.tr('删除这条记录？', 'Delete this entry?'),
            destructive: true,
            actions: [
              TextButton(
                onPressed: () => Navigator.pop(dialogContext),
                child: Text(context.tr('取消', 'Cancel')),
              ),
              TextButton(
                onPressed: () => Navigator.pop(dialogContext, 'record'),
                child: Text(context.tr('仅删除记录', 'Delete entry only')),
              ),
              if (canDeleteFiles)
                TextButton(
                  onPressed: () => Navigator.pop(dialogContext, 'files'),
                  child: Text(context.tr('删除记录和文件', 'Delete entry and files')),
                ),
            ],
            child: SingleChildScrollView(
              child: Text(
                canDeleteFiles
                    ? context.tr(
                      '仅删除记录会保留文件。选择“删除记录和文件”将删除以下 ${files.length} 个文件，操作不可恢复。\n\n${files.join('\n')}',
                      'Deleting only the entry keeps your files. Deleting the entry and files permanently removes the following ${counted(files.length, 'file')}.\n\n${files.join('\n')}',
                    )
                    : context.tr(
                      '未找到可删除的文件，本次仅删除历史记录。',
                      'No files found. Only the history entry will be deleted.',
                    ),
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
      title: context.tr('历史详情', 'History details'),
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
                  '${siteLabel(context, row.text('site'))} · ${statusLabelFor(context, row.text('status'))}',
                ),
                SelectableText(row.text('url')),
                SelectableText(
                  row.text('savePath').isEmpty
                      ? context.tr('保存路径未记录', 'No saved path')
                      : row.text('savePath'),
                ),
                Text(context.tr(
                  '下载时间：${row.text('downloadTime')}',
                  'Downloaded on ${row.text('downloadTime')}',
                )),
                Text(context.tr(
                  '文件大小：${bytes(row.number('fileSize'))}',
                  'File size: ${bytes(row.number('fileSize'))}',
                )),
                if (row.text('quality').isNotEmpty)
                  Text(
                    context.tr(
                      '清晰度：${row.text('quality') == 'best' ? '自动最佳' : row.text('quality')}',
                      'Quality: ${row.text('quality') == 'best' ? 'Best available' : row.text('quality')}',
                    ),
                  ),
                if (row.text('fileFormat').isNotEmpty)
                  Text(context.tr(
                    '格式：${row.text('fileFormat').toUpperCase()}',
                    'Format: ${row.text('fileFormat').toUpperCase().replaceAll('图片', 'Images')}',
                  )),
                if (row.text('error').isNotEmpty)
                  SelectableText(row.text('error')),
              ],
            ),
          ),
          generateSection(
            items: [
              if (row.flag('fileExists'))
                ListItem(
                  title: Text(context.tr('播放 / 打开', 'Play / Open')),
                  onTap: () => action(row, 'open'),
                ),
              if (canShare(row))
                ListItem(
                  title: Text(context.tr('分享', 'Share')),
                  onTap: () => action(row, 'share'),
                ),
              if (row.flag('canSaveToGallery'))
                ListItem(
                  title: Text(context.tr('存入相册', 'Save to gallery')),
                  onTap: () => action(row, 'saveToGallery'),
                ),
              ListItem(
                title: Text(context.tr('打开所在文件夹', 'Open containing folder')),
                onTap: () => action(row, 'folder'),
              ),
              if (row.text('status') == 'failed')
                ListItem(
                  title: Text(context.tr('重试', 'Retry')),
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
      title: context.tr('历史', 'History'),
      searchInBar: true,
      searchState: AppBarSearchState(onSearch: search),
      menuItems: [
        CommonPopupMenuItem(
          glyph: AppGlyphs.clearAll,
          label: context.tr('清空历史记录', 'Clear history'),
          danger: true,
          onPressed: () async {
            if (await confirm(
                  context,
                  context.tr('清空历史记录？', 'Clear history?'),
                  context.tr(
                    '将清空已完成、失败和取消的记录，已下载文件会保留。',
                    'Completed, failed and cancelled entries will be removed. Downloaded files will be kept.',
                  ),
                  accept: context.tr('清空记录', 'Clear history'),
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
              child: Text(context.tr('加载失败：$error', 'Could not load history: $error')),
            ),
          )
        else if (visible.isEmpty)
          SliverPadding(
            padding: const EdgeInsets.all(16),
            sliver: SliverToBoxAdapter(
              child: switch ((query.isEmpty, filter)) {
                (false, _) => EmptyCard(context.tr('没有匹配的记录', 'No matching entries'), context.tr('换个关键词或分类试试', 'Try a different search or category')),
                (true, 'all') => EmptyCard(context.tr('还没有历史记录', 'No history yet'), context.tr('完成或失败的下载会显示在这里', 'Completed and failed downloads will appear here')),
                _ => EmptyCard(context.tr('暂无$label记录', 'No ${label.toLowerCase()} downloads'), context.tr('左右滑动可查看其他分类', 'Swipe to see other categories')),
              },
            ),
          ),
        SliverPadding(
          padding: EdgeInsets.fromLTRB(16, 0, 16, 24 + context.bottomInset),
          sliver: SliverList.builder(
            itemCount: visible.length,
            itemBuilder: (context, i) {
              final row = visible[i];
              final play = _isPlayableHistory(row);
              final failed = row.text('status') == 'failed';
              final menuItems = [
                if (row.flag('fileExists'))
                  CommonPopupMenuItem(
                    glyph: play ? AppGlyphs.playPause(0) : AppGlyphs.photos,
                    label: context.tr('播放 / 打开', 'Play / Open'),
                    onPressed: () => action(row, 'open'),
                  ),
                if (canShare(row))
                  CommonPopupMenuItem(
                    glyph: AppGlyphs.send,
                    label: context.tr('分享', 'Share'),
                    onPressed: () => action(row, 'share'),
                  ),
                if (row.flag('canSaveToGallery'))
                  CommonPopupMenuItem(
                    glyph: AppGlyphs.export,
                    label: context.tr('存入相册', 'Save to gallery'),
                    onPressed: () => action(row, 'saveToGallery'),
                  ),
                if (failed)
                  CommonPopupMenuItem(
                    glyph: AppGlyphs.refresh,
                    label: context.tr('重试', 'Retry'),
                    onPressed: () => action(row, 'retry'),
                  ),
                CommonPopupMenuItem(
                  glyph: AppGlyphs.openExternal,
                  label: context.tr('打开所在文件夹', 'Open containing folder'),
                  onPressed: () => action(row, 'folder'),
                ),
                CommonPopupMenuItem(
                  glyph: AppGlyphs.delete,
                  label: context.tr('删除', 'Delete'),
                  danger: true,
                  onPressed: () => action(row, 'delete'),
                ),
              ];
              return Padding(
                padding: const EdgeInsets.only(bottom: 10),
                child: ContextMenuRegion(
                  key: ValueKey(jsonEncode(row)),
                  menuItems: menuItems,
                  child: _HistoryCard(
                    api: widget.api,
                    row: row,
                    menuItems: menuItems,
                    onTap: () {
                      FocusManager.instance.primaryFocus?.unfocus();
                      details(row);
                    },
                    onOpen: row.flag('fileExists') ? () => action(row, 'open') : null,
                    onRetry: failed ? () => action(row, 'retry') : null,
                    onDelete: () => action(row, 'delete'),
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

final _digitsPattern = RegExp(r'^\d+$');
final _historyTimePattern = RegExp(
  r'^(\d{4})-(\d{2}-\d{2})(?:\s+(\d{2}:\d{2})(?::\d{2})?)?$',
);

bool _isPlayableHistory(Data row) =>
    row.flag('isAudio') ||
    const ['VIDEO', 'AUDIO'].contains(row.text('mediaKind'));

String _historySpec(BuildContext context, Data row) {
  final mediaKind = row.text('mediaKind');
  final isAudio = row.flag('isAudio');
  final rawQuality = row.text('quality').trim();
  final qualityLabel = _digitsPattern.hasMatch(rawQuality)
      ? '${rawQuality}p'
      : '';
  final rawFormat = row.text('fileFormat').trim();
  final formatLabel = rawFormat.isEmpty
      ? ''
      : rawFormat.toUpperCase().replaceAll('图片', context.tr('图片', 'Images'));
  if (isAudio) {
    return formatLabel.isNotEmpty ? formatLabel : context.tr('音频', 'Audio');
  }
  if (mediaKind == 'VIDEO') {
    return [
      if (qualityLabel.isNotEmpty) qualityLabel,
      if (formatLabel.isNotEmpty) formatLabel,
    ].join(' ');
  }
  if (mediaKind == 'ANIMATED_GIF') return 'GIF';
  if (mediaKind == 'LIVE_PHOTO') {
    return formatLabel.isNotEmpty
        ? formatLabel
        : context.tr('实况', 'Live Photo');
  }
  if (const [
    'GALLERY',
    'MIXED_GALLERY',
    'MIXED_MEDIA',
    'MULTI_VIDEO',
  ].contains(mediaKind)) {
    return formatLabel.isNotEmpty ? formatLabel : context.tr('图集', 'Gallery');
  }
  return formatLabel;
}

String _compactHistoryTime(String raw, {DateTime? now}) {
  final trimmed = raw.trim();
  final match = _historyTimePattern.firstMatch(trimmed);
  if (match == null) return trimmed;
  final year = match.group(1)!;
  final md = match.group(2)!;
  final time = match.group(3);
  final currentYear = (now ?? DateTime.now()).year.toString();
  final date = year == currentYear ? md : '$year-$md';
  return time != null ? '$date $time' : date;
}

class _HistoryCard extends StatelessWidget {
  const _HistoryCard({
    required this.api,
    required this.row,
    required this.menuItems,
    this.onTap,
    this.onOpen,
    this.onRetry,
    this.onDelete,
  });
  final NativeApi api;
  final Data row;
  final List<CommonPopupMenuItem> menuItems;
  final VoidCallback? onTap, onOpen, onRetry, onDelete;

  @override
  Widget build(BuildContext context) {
    final scheme = context.colorScheme;
    final status = row.text('status');
    final failed = status == 'failed';
    final cancelled = status == 'cancelled';
    final missingFile = status == 'completed' && !row.flag('fileExists');
    final play = _isPlayableHistory(row);
    final site = siteLabel(context, row.text('site'));
    final spec = _historySpec(context, row);
    final metaParts = failed || cancelled
        ? [if (site.isNotEmpty) site, statusLabelFor(context, status)]
        : missingFile
        ? [
            if (site.isNotEmpty) site,
            if (spec.isNotEmpty) spec,
            context.tr('文件已移除', 'File removed'),
          ]
        : [
            if (site.isNotEmpty) site,
            if (spec.isNotEmpty) spec,
            if (site.isEmpty && spec.isEmpty) statusLabelFor(context, status),
          ];
    final compactTime = _compactHistoryTime(row.text('downloadTime'));
    final detailParts = [
      if (row.number('fileSize') > 0) bytes(row.number('fileSize')),
      if (compactTime.isNotEmpty) compactTime,
    ];
    final errorText = row.text('error');
    final thumbnail = NativeThumbnail(api: api, url: row.text('thumbnail'));
    return SurfaceCard(
      onTap: onTap,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            spacing: 12,
            children: [
              Semantics(
                label: onOpen == null
                    ? null
                    : context.tr(
                        '播放或打开 ${row.text('title')}',
                        'Play or open ${row.text('title')}',
                      ),
                button: onOpen != null,
                child: GestureDetector(
                  onTap: onOpen,
                  child: Stack(
                    children: [
                      if (missingFile)
                        Opacity(opacity: 0.55, child: thumbnail)
                      else
                        thumbnail,
                      if (onOpen != null)
                        Positioned(
                          right: 6,
                          bottom: 6,
                          child: DecoratedBox(
                            decoration: BoxDecoration(
                              color: Colors.black.withValues(alpha: 0.62),
                              borderRadius: BorderRadius.circular(999),
                            ),
                            child: Padding(
                              padding: const EdgeInsets.all(4),
                              child: GlyphIcon(
                                play
                                    ? AppGlyphs.playPause(0)
                                    : AppGlyphs.photos,
                                size: 12,
                                color: Colors.white,
                              ),
                            ),
                          ),
                        ),
                    ],
                  ),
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
                    const SizedBox(height: 6),
                    Text(
                      metaParts.join(' · '),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: AppTextStyle.footnote
                          .of(context)
                          .copyWith(
                            color: failed
                                ? scheme.error
                                : scheme.onSurfaceVariant,
                          ),
                    ),
                    if (detailParts.isNotEmpty) ...[
                      const SizedBox(height: 4),
                      Text(
                        detailParts.join(' · '),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: AppTextStyle.caption1
                            .of(context)
                            .copyWith(color: scheme.onSurfaceVariant),
                      ),
                    ],
                  ],
                ),
              ),
              CommonPopupBox(
                targetBuilder: (open) => IconButton(
                  tooltip: context.tr('更多操作', 'More actions'),
                  onPressed: open,
                  icon: const GlyphIcon(AppGlyphs.more),
                ),
                popupBuilder: (_) => CommonPopupMenu(items: menuItems),
              ),
            ],
          ),
          if (failed) ...[
            if (errorText.isNotEmpty) ...[
              const SizedBox(height: 10),
              Text(
                errorText,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: AppTextStyle.footnote
                    .of(context)
                    .copyWith(color: scheme.error),
              ),
            ],
            const SizedBox(height: 10),
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                if (onRetry != null)
                  AppActionChip(
                    label: context.tr('重试', 'Retry'),
                    glyph: AppGlyphs.refresh,
                    primary: true,
                    onPressed: onRetry,
                  ),
                if (onDelete != null)
                  AppActionChip(
                    label: context.tr('删除', 'Delete'),
                    glyph: AppGlyphs.delete,
                    onPressed: onDelete,
                  ),
              ],
            ),
          ],
        ],
      ),
    );
  }
}
