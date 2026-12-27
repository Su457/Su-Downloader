import '../app_widgets.dart';
import 'help_page.dart';
import 'package_migration.dart';
import 'settings_page.dart';

String storageHint(BuildContext context, Data config, String mode) {
  if (mode == 'private') {
    return context.tr(
      '仅在应用内可见，卸载应用会删除文件。',
      'Files are available in the app and deleted on uninstall.',
    );
  }
  if (mode == 'custom') {
    final folder = Uri.tryParse(config.text('customTreeUri'))?.pathSegments;
    return folder != null && folder.isNotEmpty
        ? folder.last
        : context.tr('通过系统选择文件夹并授权访问。', 'Choose a folder and grant access.');
  }
  return config.flag('legacyPublicStoragePermission')
      ? context.tr(
          '保存到相册或音乐目录，卸载后保留。此设备需要存储权限。',
          'Saved to Gallery or Music and kept after uninstall. Storage permission required.',
        )
      : context.tr(
          '保存到相册或音乐目录，卸载后保留。',
          'Saved to Gallery or Music and kept after uninstall.',
        );
}

class WelcomeCard extends StatefulWidget {
  const WelcomeCard({super.key, required this.api, required this.onAdd});
  final NativeApi api;
  final VoidCallback onAdd;
  @override
  State<WelcomeCard> createState() => _WelcomeCardState();
}

class _WelcomeCardState extends State<WelcomeCard> {
  Data? sibling;
  @override
  void initState() {
    super.initState();
    if (!widget.api.settings.value.flag('migrationTipDismissed')) {
      inspectSibling(widget.api).then((info) {
        if (mounted && info != null) setState(() => sibling = info);
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final config = widget.api.settings.value;
    final mode = config.text('storageMode', 'public');
    final location = switch (mode) {
      'private' => '应用专属目录',
      'custom' => '自定义目录',
      _ => '公共媒体目录',
    };
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      spacing: 12,
      children: [
        SurfaceCard(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Stack(
                alignment: Alignment.topCenter,
                children: [
                  const _MediaIllustration(),
                  Align(
                    alignment: Alignment.topRight,
                    child: IconButton(
                      tooltip: context.tr('跳过引导', 'Skip guide'),
                      icon: const GlyphIcon(AppGlyphs.close),
                      onPressed: () => perform(
                        context,
                        () =>
                            widget.api.setSetting('onboardingCompleted', true),
                      ),
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 12),
              Text(
                context.tr('开始你的第一个下载', 'Start your first download'),
                textAlign: TextAlign.center,
                style: AppTextStyle.title2.of(context),
              ),
              const SizedBox(height: 8),
              Text(
                context.tr(
                  '复制作品链接，粘贴后选择清晰度和格式。',
                  'Copy a link, paste it here, then choose quality and format.',
                ),
                textAlign: TextAlign.center,
                style: AppTextStyle.subheadline
                    .of(context)
                    .copyWith(color: context.colorScheme.onSurfaceVariant),
              ),
              const SizedBox(height: 22),
              FilledButton.icon(
                onPressed: widget.onAdd,
                icon: const GlyphIcon(AppGlyphs.add),
                label: Text(context.tr('新建下载', 'New download')),
              ),
              TextButton(
                onPressed: () => BaseNavigator.push(
                  context,
                  HelpArticle(api: widget.api, topic: shareHelp),
                ),
                child: Text(
                  context.tr('如何从其他应用分享？', 'How do I share from another app?'),
                ),
              ),
            ],
          ),
        ),
        generateSection(
          items: [
            ListItem.open(
              leading: const GlyphIcon(AppGlyphs.export),
              title: Text(context.tr('保存位置', 'Save location')),
              subtitle: Text(
                '${localizedLabel(context, location)} · ${storageHint(context, config, mode)}',
                maxLines: 4,
                overflow: TextOverflow.ellipsis,
              ),
              widget: SettingsGroupPage(
                api: widget.api,
                group: '存储与文件',
                focusKey: 'storageMode',
              ),
            ),
          ],
        ),
        if (sibling != null && !config.flag('migrationTipDismissed'))
          PackageMigrationCard(
            api: widget.api,
            info: sibling!,
            actionLabel: localizedLabel(context, '从备份恢复'),
            onDismiss: () => perform(
              context,
              () => widget.api.setSetting('migrationTipDismissed', true),
            ),
          ),
      ],
    );
  }
}

class _MediaIllustration extends StatelessWidget {
  const _MediaIllustration();
  @override
  Widget build(BuildContext context) {
    final colors = context.colorScheme;
    Widget tile(
      Glyph glyph,
      double angle,
      Color background,
      Color foreground,
    ) => Transform.rotate(
      angle: angle,
      child: Container(
        width: 62,
        height: 64,
        decoration: BoxDecoration(
          color: background,
          borderRadius: BorderRadius.circular(16),
        ),
        alignment: Alignment.center,
        child: GlyphIcon(glyph, size: 32, color: foreground),
      ),
    );
    return ExcludeSemantics(
      child: SizedBox(
        width: 132,
        height: 112,
        child: Stack(
          alignment: Alignment.bottomCenter,
          children: [
            Positioned(
              left: 10,
              top: 20,
              child: tile(
                AppGlyphs.photos,
                -.21,
                colors.secondaryContainer,
                colors.onSecondaryContainer,
              ),
            ),
            Positioned(
              right: 10,
              top: 12,
              child: tile(
                AppGlyphs.playPause(0),
                .18,
                colors.primaryContainer,
                colors.onPrimaryContainer,
              ),
            ),
            Container(
              width: 50,
              height: 50,
              alignment: Alignment.center,
              decoration: BoxDecoration(
                color: colors.primary,
                shape: BoxShape.circle,
                border: Border.all(color: colors.surface, width: 3),
              ),
              child: GlyphIcon(
                AppGlyphs.cloudDownload,
                size: 26,
                color: colors.onPrimary,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class NotificationAccess extends StatefulWidget {
  const NotificationAccess({super.key, required this.api, this.tip = false});
  final NativeApi api;
  final bool tip;
  @override
  State<NotificationAccess> createState() => _NotificationAccessState();
}

class _NotificationAccessState extends State<NotificationAccess>
    with WidgetsBindingObserver {
  bool? enabled;
  bool requesting = false;
  bool denied = false;
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    refresh();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed && !requesting) refresh();
  }

  Future<void> refresh() async {
    final status = await perform(
      context,
      () => widget.api.call<bool>('notificationStatus'),
    );
    if (!mounted || requesting) return;
    setState(() => enabled = status);
    if (status == true && widget.tip) dismiss();
  }

  void dismiss() => perform(
    context,
    () => widget.api.setSetting('notificationTipPending', false),
  );
  Future<void> request() async {
    if (requesting) return;
    setState(() => requesting = true);
    final api = widget.api;
    final tip = widget.tip;
    final allowed = await perform(context, () async {
      final result = await api.call<bool>('requestNotifications', {
        'openSettingsIfDenied': false,
      });
      if (tip && result != null) {
        await api.setSetting('notificationTipPending', false);
      }
      return result;
    });
    if (!mounted) return;
    setState(() {
      requesting = false;
      enabled = allowed;
      denied = allowed == false;
    });
    if (widget.tip && allowed == false) {
      showAppNotice(
        context,
        context.tr(
          '下载会继续，可稍后在「设置 → 通知与后台」开启通知。',
          'Downloads continue. Enable notifications later in Settings → Notifications & Background.',
        ),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    final enable = context.tr('开启通知', 'Enable notifications');
    if (!widget.tip) {
      return ListItem(
        title: Text(localizedLabel(context, '系统通知权限')),
        subtitle: Text(
          enabled == true
              ? context.tr('已开启通知', 'Notifications enabled')
              : denied
              ? context.tr(
                  '未获授权，点此前往系统设置',
                  'Permission denied. Tap to open system settings',
                )
              : enabled == false
              ? context.tr('尚未开启通知，点此申请', 'Off. Tap to enable notifications')
              : context.tr('正在检查…', 'Checking…'),
        ),
        trailing: enabled == true
            ? const GlyphIcon(AppGlyphs.check)
            : const GlyphIcon(AppGlyphs.chevronForward),
        onTap: requesting || enabled == true
            ? null
            : denied
            ? () => perform(
                context,
                () => widget.api.call<Object?>('openNotificationSettings'),
              )
            : request,
      );
    }
    if (enabled != false) return const SizedBox.shrink();
    return SurfaceCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        spacing: 6,
        children: [
          Text(
            context.tr('在通知栏查看下载进度', 'Follow downloads in notifications'),
            style: AppTextStyle.headline.of(context),
          ),
          Text(
            context.tr(
              '离开应用后也能查看进度、暂停或取消。不开启也能下载。',
              'Check progress, pause or cancel outside the app. Notifications are optional.',
            ),
            style: AppTextStyle.footnote.of(context),
          ),
          Wrap(
            spacing: 8,
            children: [
              FilledButton.tonal(
                onPressed: requesting ? null : request,
                child: Text(enable),
              ),
              TextButton(
                onPressed: requesting ? null : dismiss,
                child: Text(context.tr('暂不开启', 'Not now')),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

class FirstDownloadTips extends StatefulWidget {
  const FirstDownloadTips({
    super.key,
    required this.api,
    required this.showHistory,
  });
  final NativeApi api;
  final VoidCallback showHistory;
  @override
  State<FirstDownloadTips> createState() => _FirstDownloadTipsState();
}

class _FirstDownloadTipsState extends State<FirstDownloadTips> {
  String? shownId;
  @override
  Widget build(BuildContext context) {
    final api = widget.api;
    final settings = api.settings.value;
    final tasks = api.tasks.value;
    final pending = settings.flag('completionTipPending');
    final completed = tasks
        .where(
          (t) =>
              t.text('status') == 'completed' &&
              (t['actions'] as List? ?? []).contains('open') &&
              (shownId == null ? pending : shownId == t.text('taskId')),
        )
        .firstOrNull;
    if (completed == null) {
      if (settings.flag('notificationTipPending') &&
          tasks.any(
            (t) => ![
              'completed',
              'failed',
              'cancelled',
            ].contains(t.text('status')),
          )) {
        return NotificationAccess(api: api, tip: true);
      }
      return const SizedBox.shrink();
    }
    final id = completed.text('taskId');
    if (shownId == null &&
        PageActivityScope.isActiveOf(context) &&
        ModalRoute.of(context)?.isCurrent != false) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (!mounted || shownId != null) return;
        shownId = id;
        perform(context, () => api.setSetting('completionTipPending', false));
      });
    }
    final destination = switch (completed.text('storageMode')) {
      'private' => context.tr(
        '已保存到应用专属目录，卸载前请迁出文件。',
        'Saved in the app folder. Move files before uninstalling.',
      ),
      'custom' => context.tr('已保存到所选的自定义目录。', 'Saved to your chosen folder.'),
      _ when completed.flag('isAudio') && !completed.flag('isCollection') =>
        context.tr('已保存到公共音乐目录。', 'Saved to Music.'),
      _ => context.tr(
        '已保存到公共媒体目录，可在相册查看。',
        'Saved to public media. Check your gallery.',
      ),
    };
    return SurfaceCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: Text(
                  context.tr('首次下载完成', 'First download complete'),
                  style: AppTextStyle.headline.of(context),
                ),
              ),
              IconButton(
                tooltip: context.tr('关闭提示', 'Dismiss tip'),
                icon: const GlyphIcon(AppGlyphs.close),
                onPressed: () => setState(() => shownId = ''),
              ),
            ],
          ),
          Text(destination),
          Wrap(
            spacing: 8,
            children: [
              TextButton(
                onPressed: () =>
                    perform(context, () => api.taskAction(id, 'open')),
                child: Text(context.tr('打开文件', 'Open file')),
              ),
              if (settings.flag('saveHistory', true))
                TextButton(
                  onPressed: widget.showHistory,
                  child: Text(context.tr('查看历史', 'View history')),
                ),
            ],
          ),
        ],
      ),
    );
  }
}
