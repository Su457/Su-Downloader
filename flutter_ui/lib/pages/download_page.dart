import '../app_widgets.dart';
import 'login_page.dart';
import 'new_task_sheet.dart';
import 'settings_page.dart';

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
                  _BatchBanner(api: api),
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

class _BatchBanner extends StatelessWidget {
  const _BatchBanner({required this.api});
  final NativeApi api;

  void showFailures(BuildContext context, Data batch) => showSheet<void>(
    context: context,
    builder: (_) => CommonScaffold(
      title: '批量解析失败详情',
      body: AppList(
        children: [
          for (final item in rowsOf(batch['items']))
            if (item.text('status') == 'failed')
              SurfaceCard(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  spacing: 6,
                  children: [
                    if (item.text('title').isNotEmpty) Text(item.text('title')),
                    Text(
                      item.text('url'),
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                    ),
                    Text(item.text('error', '解析失败')),
                  ],
                ),
              ),
        ],
      ),
    ),
  );

  @override
  Widget build(BuildContext context) => ValueListenableBuilder<Data>(
    valueListenable: api.batch,
    builder: (context, batch, _) {
      final total = batch.number('total');
      if (total <= 0) return const SizedBox.shrink();
      final active = batch.flag('active');
      final succeeded = batch.number('succeeded');
      final failed = batch.number('failed');
      final details = !active && failed > 0;
      return SurfaceCard(
        onTap: details ? () => showFailures(context, batch) : null,
        child: Row(
          spacing: 8,
          children: [
            if (active)
              const SizedBox.square(
                dimension: 18,
                child: CircularProgressIndicator(strokeWidth: 2),
              ),
            Expanded(
              child: Text(
                active
                    ? '批量解析中 ${batch.number('completed')} / $total（成功 $succeeded · 失败 $failed）'
                    : '批量解析完成：$succeeded 条已入队${failed > 0 ? ' · $failed 条失败' : ''}',
              ),
            ),
            if (details) const GlyphIcon(AppGlyphs.chevronForward),
            TextButton(
              onPressed: () => perform(
                context,
                () => api.call<Object?>(active ? 'cancelBatch' : 'clearBatch'),
              ),
              child: Text(active ? '停止' : '关闭'),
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

  Future<void> runAction(BuildContext context, String action) async {
    await perform(context, () async {
      await api.taskAction(task.text('taskId'), action);
      if (action != 'reparse') return;
      await api.synchronize();
      if (!context.mounted) return;
      await showSheet<void>(
        context: context,
        builder: (_) => NewTaskSheet(api: api),
      );
    });
  }

  @override
  Widget build(BuildContext context) {
    final actions = (task['actions'] as List? ?? []).cast<String>();
    final status = task.text('status');
    final terminal = ['completed', 'failed', 'cancelled'].contains(status);
    final primary = actions.contains('pause')
        ? 'pause'
        : actions.contains('resume')
        ? 'resume'
        : null;
    final play = !task.flag('isCollection') &&
        (task.flag('isAudio') ||
            ['VIDEO', 'AUDIO'].contains(task.text('mediaKind', 'VIDEO')));
    final items = [
      for (final action in actions)
        CommonPopupMenuItem(
          label: const {
            'pause': '暂停',
            'resume': '继续',
            'retry': '重新下载',
            'retryFailedItems': '仅重试失败项',
            'reparse': '重新解析',
            'cancel': '取消任务',
            'open': '播放 / 打开',
            'share': '分享',
            'saveToGallery': '存入相册',
            'folder': '打开所在文件夹',
            'remove': '从队列移除',
          }[action] ?? action,
          danger: action == 'remove' || action == 'cancel',
          onPressed: () => runAction(context, action),
        ),
    ];
    Widget button(String label, String action) => TextButton(
      onPressed: () => runAction(context, action),
      child: Text(label),
    );
    final diagnosis = dataOf(task['diagnosis']);
    final kind = diagnosis.text('kind');
    final site = diagnosis.text('site');
    void settings(String group, String key) => BaseNavigator.push(
      context,
      SettingsGroupPage(api: api, group: group, focusKey: key),
    );
    return ContextMenuRegion(
      menuItems: items,
      child: SurfaceCard(
        onTap: () => showDetails(context, task, items),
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
                      tooltip: primary == 'pause' ? '暂停' : '继续',
                      onPressed: () => runAction(context, primary),
                      icon: GlyphIcon(AppGlyphs.playPause(primary == 'pause' ? 1 : 0)),
                    ),
                  )
                else if (terminal && items.isNotEmpty)
                  CommonPopupBox(
                    targetBuilder: (open) => IconButton(
                      tooltip: '更多操作',
                      onPressed: open,
                      icon: const GlyphIcon(AppGlyphs.more),
                    ),
                    popupBuilder: (_) => CommonPopupMenu(items: items),
                  ),
              ],
            ),
            const SizedBox(height: 14),
            if (!terminal)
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
              task.text('detail', task.text('error')),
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
            if (status == 'completed')
              Wrap(
                spacing: 6,
                children: [
                  if (actions.contains('open')) button(play ? '播放' : '查看', 'open'),
                  if (actions.contains('share')) button('分享', 'share'),
                  if (!play && actions.contains('saveToGallery'))
                    button('存入相册', 'saveToGallery')
                  else if (actions.contains('folder'))
                    button('打开目录', 'folder'),
                ],
              ),
            if (actions.contains('retryFailedItems'))
              button('仅重试失败项', 'retryFailedItems'),
            if (status == 'failed')
              Wrap(
                spacing: 6,
                children: [
                  if (['login', 'expired'].contains(kind))
                    TextButton(
                      onPressed: () => BaseNavigator.push(
                        context,
                        site.isEmpty
                            ? LoginPickerPage(api: api)
                            : LoginPage(site: {'name': site}),
                      ),
                      child: Text(site.isEmpty ? '重新登录' : '重新登录 $site'),
                    ),
                  if (['forbidden', 'partial'].contains(kind) &&
                      actions.contains('reparse'))
                    button('重新解析', 'reparse'),
                  if (kind == 'engine')
                    TextButton(
                      onPressed: () => checkEngineUpdate(context, api),
                      child: const Text('检查引擎更新'),
                    ),
                  if (['proxy', 'network'].contains(kind))
                    TextButton(
                      onPressed: () => settings('网络与登录', 'proxyEnabled'),
                      child: const Text('检查代理'),
                    ),
                  if (['space', 'storage'].contains(kind))
                    TextButton(
                      onPressed: () => settings('存储与文件', 'storageMode'),
                      child: const Text('存储设置'),
                    ),
                  if (actions.contains('retry')) button('重试', 'retry'),
                ],
              ),
          ],
        ),
      ),
    );
  }
}
