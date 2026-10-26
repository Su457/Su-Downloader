import '../app_widgets.dart';
import 'new_task_sheet.dart';

class DownloadPage extends StatelessWidget {
  const DownloadPage({super.key, required this.api, required this.scaffoldKey});
  final NativeApi api;
  final GlobalKey<CommonScaffoldState> scaffoldKey;
  void add(BuildContext context) => showSheet<void>(
    context: context,
    builder: (_) => NewTaskSheet(api: api),
  );
  @override
  Widget build(BuildContext context) => ValueListenableBuilder<List<Data>>(
    valueListenable: api.tasks,
    builder: (context, tasks, _) {
      final active = tasks
          .where(
            (t) => ![
              'completed',
              'failed',
              'cancelled',
            ].contains(t.text('status')),
          )
          .toList();
      final ended = tasks
          .where(
            (t) =>
                ['completed', 'failed', 'cancelled'].contains(t.text('status')),
          )
          .toList()
          .reversed
          .toList();
      final speed = active.fold<int>(0, (sum, t) => sum + t.number('speed'));
      return CommonScaffold(
        key: scaffoldKey,
        title: '下载',
        primaryAction: IconButtonData(
          glyph: AppGlyphs.addCircle,
          tooltip: '新建下载',
          onPressed: () => add(context),
        ),
        menuItems: [
          CommonPopupMenuItem(
            label: '全部暂停',
            glyph: AppGlyphs.block,
            onPressed: active.isEmpty
                ? null
                : () => perform(context, () => api.call<Object?>('pauseAll')),
          ),
        ],
        body: Stack(
          children: [
            Positioned.fill(
              child: AppList(
                key: const PageStorageKey('queue'),
                children: [
                  SurfaceCard(
                    child: Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                'Su Downloader',
                                style: AppTextStyle.headline.of(context),
                              ),
                              const SizedBox(height: 6),
                              Text(
                                '${active.length} 个活动任务',
                                style: AppTextStyle.footnote.of(context),
                              ),
                            ],
                          ),
                        ),
                        const SizedBox(width: 12),
                        Flexible(
                          child: FittedBox(
                            fit: BoxFit.scaleDown,
                            alignment: Alignment.centerRight,
                            child: Text(
                              '${bytes(speed)}/s',
                              style: AppTextStyle.title2.of(context),
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                  ValueListenableBuilder<String?>(
                    valueListenable: api.connectionError,
                    builder: (context, error, _) => error == null
                        ? const SizedBox.shrink()
                        : SurfaceCard(
                            onTap: api.start,
                            child: const Text('暂时无法加载任务，点击重试'),
                          ),
                  ),
                  ValueListenableBuilder<Data>(
                    valueListenable: api.parsing,
                    builder: (context, state, _) => state.text('url').isEmpty
                        ? const SizedBox.shrink()
                        : SurfaceCard(
                            onTap: () => add(context),
                            child: Row(
                              spacing: 12,
                              children: [
                                if (state.flag('parsing'))
                                  const SizedBox(
                                    width: 18,
                                    height: 18,
                                    child: CircularProgressIndicator(
                                      strokeWidth: 2,
                                    ),
                                  ),
                                Expanded(
                                  child: Text(
                                    state.flag('parsing')
                                        ? '正在解析，点击查看'
                                        : state['parsed'] != null
                                        ? '解析完成，继续选择下载内容'
                                        : state.text('error').isNotEmpty
                                        ? '解析失败，点击查看'
                                        : '继续编辑下载链接',
                                  ),
                                ),
                                const GlyphIcon(AppGlyphs.chevronForward),
                              ],
                            ),
                          ),
                  ),
                  if (tasks.isEmpty)
                    EmptyCard(
                      '开始你的第一个下载',
                      '粘贴链接，选择内容，其余交给下载器。',
                      action: FilledButton(
                        onPressed: () => add(context),
                        child: const Text('添加下载'),
                      ),
                    ),
                  if (active.isNotEmpty)
                    Text('进行中', style: AppTextStyle.footnote.of(context)),
                  ...active.map((t) => _TaskCard(api: api, task: t)),
                  if (ended.isNotEmpty)
                    Text('已结束', style: AppTextStyle.footnote.of(context)),
                  ...ended.map((t) => _TaskCard(api: api, task: t)),
                  const SizedBox(height: 72),
                ],
              ),
            ),
            Positioned(
              right: 20,
              bottom: context.bottomInset + 16,
              child: ElasticPress(
                child: FilledButton(
                  onPressed: () => add(context),
                  child: const Padding(
                    padding: EdgeInsets.symmetric(vertical: 14),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      spacing: 8,
                      children: [GlyphIcon(AppGlyphs.add), Text('新建下载')],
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

class _TaskCard extends StatelessWidget {
  const _TaskCard({required this.api, required this.task});
  final NativeApi api;
  final Data task;
  @override
  Widget build(BuildContext context) {
    final actions = (task['actions'] as List? ?? []).cast<String>();
    final primary = actions.contains('pause')
        ? 'pause'
        : actions.contains('resume')
        ? 'resume'
        : actions.contains('retry')
        ? 'retry'
        : null;
    return ContextMenuRegion(
      menuItems: [
        for (final action in actions)
          CommonPopupMenuItem(
            label:
                const {
                  'pause': '暂停',
                  'resume': '继续',
                  'retry': '重新下载',
                  'cancel': '取消任务',
                  'open': '播放 / 打开',
                  'folder': '打开所在文件夹',
                  'remove': '从队列移除',
                }[action] ??
                action,
            danger: action == 'remove' || action == 'cancel',
            onPressed: () => perform(
              context,
              () => api.taskAction(task.text('taskId'), action),
            ),
          ),
      ],
      child: SurfaceCard(
        onTap: () => showDetails(context, api, task),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              spacing: 12,
              children: [
                GestureDetector(
                  onTap: actions.contains('open')
                      ? () => perform(
                          context,
                          () => api.taskAction(task.text('taskId'), 'open'),
                        )
                      : null,
                  child: NativeThumbnail(api: api, url: task.text('thumbnail')),
                ),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        task.text('title'),
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: AppTextStyle.headline.of(context),
                      ),
                      const SizedBox(height: 8),
                      Text(
                        '${task.text('site')} · ${statusLabel(task.text('status'))}',
                        style: AppTextStyle.footnote.of(context),
                      ),
                    ],
                  ),
                ),
                if (primary != null)
                  ElasticPress(
                    child: IconButton.filledTonal(
                      tooltip: primary == 'pause'
                          ? '暂停'
                          : primary == 'resume'
                          ? '继续'
                          : '重试',
                      onPressed: () => perform(
                        context,
                        () => api.taskAction(task.text('taskId'), primary),
                      ),
                      icon: GlyphIcon(
                        primary == 'retry'
                            ? AppGlyphs.refresh
                            : AppGlyphs.playPause(primary == 'pause' ? 1 : 0),
                      ),
                    ),
                  ),
              ],
            ),
            const SizedBox(height: 14),
            if (![
              'completed',
              'failed',
              'cancelled',
            ].contains(task.text('status')))
              ClipRRect(
                borderRadius: BorderRadius.circular(4),
                child: LinearProgressIndicator(
                  minHeight: 5,
                  value: task.text('status') == 'processing'
                      ? null
                      : (task.decimal('progress') / 100).clamp(0, 1),
                ),
              ),
            const SizedBox(height: 8),
            Text(
              task.text('detail'),
              maxLines: 2,
              overflow: TextOverflow.ellipsis,
              style: AppTextStyle.footnote
                  .of(context)
                  .copyWith(
                    color: task.text('status') == 'failed'
                        ? context.colorScheme.error
                        : context.colorScheme.onSurfaceVariant,
                  ),
            ),
          ],
        ),
      ),
    );
  }
}
