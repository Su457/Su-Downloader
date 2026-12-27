import '../app_widgets.dart';
import 'login_page.dart';
import 'help_page.dart';
import 'onboarding_page.dart';
import 'new_task_sheet.dart';
import 'settings_page.dart';

class DownloadPage extends StatelessWidget {
  const DownloadPage({super.key, required this.api, required this.scaffoldKey, required this.showHistory});
  final VoidCallback showHistory;
  final NativeApi api;
  final GlobalKey<CommonScaffoldState> scaffoldKey;
  void add(BuildContext context) => showSheet<void>(
    context: context,
    builder: (_) => NewTaskSheet(api: api),
  );
  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: Listenable.merge([api.tasks, api.settings]),
    builder: (context, _) {
      final tasks = api.tasks.value;
      final welcome = tasks.isEmpty && !api.settings.value.flag('onboardingCompleted', true);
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
        title: context.tr('下载', 'Downloads'),
        primaryAction: tasks.isEmpty ? IconButtonData(
          glyph: AppGlyphs.info,
          tooltip: localizedLabel(context, '使用帮助'),
          onPressed: () => BaseNavigator.push(context, HelpPage(api: api)),
        ) : null,
        menuItems: [
          if (tasks.isNotEmpty)
          CommonPopupMenuItem(
            label: context.tr('全部暂停', 'Pause all'),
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
                  if (tasks.isNotEmpty)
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
                                context.tr(
                                  '${active.length} 个活动任务',
                                  counted(active.length, 'active download'),
                                ),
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
                            child: Text(context.tr('暂时无法加载任务，点击重试', 'Could not load downloads. Tap to retry.')),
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
                                        ? context.tr('正在解析，点击查看', 'Parsing link. Tap to view.')
                                        : state['parsed'] != null
                                        ? context.tr('解析完成，继续选择下载内容', 'Ready to choose what to download')
                                        : state.text('error').isNotEmpty
                                        ? context.tr('解析失败，点击查看', 'Parsing failed. Tap for details.')
                                        : context.tr('继续编辑下载链接', 'Continue editing the link'),
                                  ),
                                ),
                                const GlyphIcon(AppGlyphs.chevronForward),
                              ],
                            ),
                          ),
                  ),
                  _BatchBanner(api: api),
                  if (welcome)
                    WelcomeCard(api: api, onAdd: () => add(context))
                  else if (tasks.isEmpty)
                    EmptyCard(
                      context.tr('暂无下载任务', 'No downloads'),
                      context.tr('点「新建下载」粘贴链接，或从其他应用分享。', 'Start a new download or share a link from another app.'),
                    )
                  else
                    FirstDownloadTips(api: api, showHistory: showHistory),
                  if (active.isNotEmpty)
                    Text(context.tr('进行中', 'In progress'), style: AppTextStyle.footnote.of(context)),
                  ...active.map((t) => _TaskCard(api: api, task: t)),
                  if (ended.isNotEmpty)
                    Text(context.tr('已结束', 'Finished'), style: AppTextStyle.footnote.of(context)),
                  ...ended.map((t) => _TaskCard(api: api, task: t)),
                  const SizedBox(height: 88),
                ],
              ),
            ),
            if (!welcome)
            Positioned(
              right: 20,
              bottom: context.bottomInset + 16,
              child: ElasticPress(
                child: FilledButton(
                  onPressed: () => add(context),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(vertical: 14),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      spacing: 8,
                      children: [const GlyphIcon(AppGlyphs.add), Text(context.tr('新建下载', 'New download'))],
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
      title: context.tr('批量解析失败详情', 'Batch parsing failures'),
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
                    Text(item.text('error', context.tr('解析失败', 'Parsing failed'))),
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
                    ? context.tr(
                      '批量解析中 ${batch.number('completed')} / $total（成功 $succeeded · 失败 $failed）',
                      'Parsing ${batch.number('completed')} / $total ($succeeded succeeded · $failed failed)',
                    )
                    : context.tr(
                      '批量解析完成：$succeeded 条已入队${failed > 0 ? ' · $failed 条失败' : ''}',
                      'Done · $succeeded queued${failed > 0 ? ' · $failed failed' : ''}',
                    ),
              ),
            ),
            if (details) const GlyphIcon(AppGlyphs.chevronForward),
            TextButton(
              onPressed: () => perform(
                context,
                () => api.call<Object?>(active ? 'cancelBatch' : 'clearBatch'),
              ),
              child: Text(active ? context.tr('停止', 'Stop') : context.tr('关闭', 'Close')),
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
          glyph: switch (action) {
            'pause' => AppGlyphs.playPause(1),
            'resume' => AppGlyphs.playPause(0),
            'retry' || 'retryFailedItems' || 'reparse' => AppGlyphs.refresh,
            'cancel' => AppGlyphs.block,
            'open' => play ? AppGlyphs.playPause(0) : AppGlyphs.photos,
            'share' => AppGlyphs.send,
            'saveToGallery' => AppGlyphs.export,
            'folder' => AppGlyphs.openExternal,
            'remove' => AppGlyphs.delete,
            _ => null,
          },
          label: taskActionLabel(context, action),
          danger: action == 'remove' || action == 'cancel',
          onPressed: () => runAction(context, action),
        ),
    ];
    Widget actionButton(
      String label,
      String action, {
      Glyph? glyph,
      bool primary = false,
    }) => AppActionChip(
      label: label,
      glyph: glyph,
      primary: primary,
      onPressed: () => runAction(context, action),
    );
    final diagnosis = dataOf(task['diagnosis']);
    final kind = diagnosis.text('kind');
    final site = diagnosis.text('site');
    void settings(String group, String key) => BaseNavigator.push(
      context,
      SettingsGroupPage(api: api, group: group, focusKey: key),
    );
    final cardActions = <Widget>[
      if (status == 'completed') ...[
        if (actions.contains('open'))
          actionButton(
            play ? context.tr('播放', 'Play') : context.tr('查看', 'View'),
            'open',
            glyph: play ? AppGlyphs.playPause(0) : AppGlyphs.photos,
            primary: true,
          ),
        if (actions.contains('share'))
          actionButton(
            context.tr('分享', 'Share'),
            'share',
            glyph: AppGlyphs.send,
          ),
        if (!play && actions.contains('saveToGallery'))
          actionButton(
            context.tr('存入相册', 'Save to gallery'),
            'saveToGallery',
            glyph: AppGlyphs.export,
          )
        else if (actions.contains('folder'))
          actionButton(
            context.tr('打开目录', 'Open folder'),
            'folder',
            glyph: AppGlyphs.openExternal,
          ),
        if (actions.contains('retryFailedItems'))
          actionButton(
            context.tr('仅重试失败项', 'Retry failed items'),
            'retryFailedItems',
            glyph: AppGlyphs.refresh,
          ),
      ] else if (status == 'failed') ...[
        if (actions.contains('retryFailedItems'))
          actionButton(
            context.tr('仅重试失败项', 'Retry failed items'),
            'retryFailedItems',
            glyph: AppGlyphs.refresh,
            primary: true,
          ),
        if (['login', 'expired'].contains(kind))
          AppActionChip(
            label: site.isEmpty
                ? context.tr('重新登录', 'Sign in again')
                : context.tr(
                    '重新登录 $site',
                    'Sign in to ${siteLabel(context, site)} again',
                  ),
            glyph: AppGlyphs.lockOpen,
            primary: !actions.contains('retryFailedItems'),
            onPressed: () => BaseNavigator.push(
              context,
              site.isEmpty
                  ? LoginPickerPage(api: api)
                  : LoginPage(site: {'name': site}),
            ),
          ),
        if (['forbidden', 'partial'].contains(kind) &&
            actions.contains('reparse'))
          actionButton(
            context.tr('重新解析', 'Parse again'),
            'reparse',
            glyph: AppGlyphs.refresh,
            primary: !actions.contains('retryFailedItems'),
          ),
        if (kind == 'engine')
          AppActionChip(
            label: context.tr('检查引擎更新', 'Check for engine updates'),
            glyph: AppGlyphs.wrench,
            primary: !actions.contains('retryFailedItems'),
            onPressed: () => checkEngineUpdate(context, api),
          ),
        if (['proxy', 'network'].contains(kind))
          AppActionChip(
            label: context.tr('检查代理', 'Check proxy'),
            glyph: AppGlyphs.wifi,
            onPressed: () => settings('网络代理', 'proxyEnabled'),
          ),
        if (['space', 'storage'].contains(kind))
          AppActionChip(
            label: context.tr('存储设置', 'Storage settings'),
            glyph: AppGlyphs.sliders,
            onPressed: () => settings('存储与文件', 'storageMode'),
          ),
        if (actions.contains('retry'))
          actionButton(
            context.tr('重试', 'Retry'),
            'retry',
            glyph: AppGlyphs.refresh,
            primary: !actions.contains('retryFailedItems') &&
                !['login', 'expired', 'forbidden', 'partial', 'engine'].contains(kind),
          ),
      ] else if (status == 'paused' && task.flag('pausedBySystem'))
        AppActionChip(
          label: localizedLabel(context,'后台运行设置'),
          glyph: AppGlyphs.settings,
          onPressed: () => settings('通知与后台','romKeepAliveGuide'),
        )
      else if (actions.contains('retryFailedItems'))
        actionButton(
          context.tr('仅重试失败项', 'Retry failed items'),
          'retryFailedItems',
          glyph: AppGlyphs.refresh,
          primary: true,
        ),
    ];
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
                        '${siteLabel(context, task.text('site'))} · ${statusLabelFor(context, task.text('status'))}',
                        style: AppTextStyle.footnote.of(context),
                      ),
                    ],
                  ),
                ),
                if (primary != null)
                  ElasticPress(
                    child: IconButton.filledTonal(
                      tooltip: primary == 'pause' ? context.tr('暂停', 'Pause') : context.tr('继续', 'Resume'),
                      onPressed: () => runAction(context, primary),
                      icon: GlyphIcon(AppGlyphs.playPause(primary == 'pause' ? 1 : 0)),
                    ),
                  )
                else if (terminal && items.isNotEmpty)
                  CommonPopupBox(
                    targetBuilder: (open) => IconButton(
                      tooltip: context.tr('更多操作', 'More actions'),
                      onPressed: open,
                      icon: const GlyphIcon(AppGlyphs.more),
                    ),
                    popupBuilder: (_) => CommonPopupMenu(items: items),
                  ),
              ],
            ),
            if (!terminal) ...[
              const SizedBox(height: 12),
              AppProgressBar(
                minHeight: 5,
                value: task.text('status') == 'processing'
                    ? null
                    : (task.decimal('progress') / 100).clamp(0, 1),
              ),
              const SizedBox(height: 8),
            ] else
              const SizedBox(height: 10),
            Text(
              taskDetailFor(context, task),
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
            if (cardActions.isNotEmpty)
              Padding(
                padding: const EdgeInsets.only(top: 10),
                child: Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: cardActions,
                ),
              ),
          ],
        ),
      ),
    );
  }
}
