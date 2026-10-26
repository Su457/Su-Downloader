import 'dart:async';
import 'dart:convert';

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
                child: ScrollingSegments<String>(
                  segments: const [
                    ('all', '全部'),
                    ('video', '视频'),
                    ('gallery', '图集'),
                    ('audio', '音频'),
                    ('completed', '已完成'),
                    ('failed', '失败'),
                  ],
                  value: filter,
                  onChanged: (value) => setState(() => filter = value),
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
                  return Padding(
                    padding: const EdgeInsets.only(bottom: 10),
                    child: ContextMenuRegion(
                      key: ValueKey(jsonEncode(row)),
                      menuItems: [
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
                        onOpen: () => action(row, 'open'),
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
  const _HistoryCard({
    required this.api,
    required this.row,
    this.onTap,
    this.onOpen,
  });
  final NativeApi api;
  final Data row;
  final VoidCallback? onTap, onOpen;
  @override
  Widget build(BuildContext context) => SurfaceCard(
    glass: true,
    onTap: onTap,
    child: Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      spacing: 12,
      children: [
        Semantics(
          label: '播放或打开 ${row.text('title')}',
          button: true,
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
      ],
    ),
  );
}
