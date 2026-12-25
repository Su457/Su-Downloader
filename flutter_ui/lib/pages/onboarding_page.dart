import '../app_widgets.dart';
import 'package_migration.dart';

class OnboardingPage extends StatefulWidget {
  const OnboardingPage({super.key, required this.api});

  final NativeApi api;

  @override
  State<OnboardingPage> createState() => _OnboardingPageState();
}

class _OnboardingPageState extends State<OnboardingPage>
    with WidgetsBindingObserver {
  final _pages = PageController();
  int _index = 0;
  bool _notifications = false;
  bool _requesting = false;
  Data? _sibling;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    inspectSibling(widget.api).then((info) {
      if (mounted && info != null) setState(() => _sibling = info);
    });
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _pages.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed && _index == 2) {
      _refreshNotifications();
    }
  }

  Future<void> _refreshNotifications() async {
    final enabled = await perform(
      context,
      () => widget.api.call<bool>('notificationStatus'),
    );
    if (mounted && enabled != null) setState(() => _notifications = enabled);
  }

  Future<void> _requestNotifications() async {
    setState(() => _requesting = true);
    await perform(
      context,
      () => widget.api.call<bool>('requestNotifications', {
        'openSettingsIfDenied': true,
      }),
    );
    if (!mounted) return;
    await _refreshNotifications();
    if (mounted) setState(() => _requesting = false);
  }

  void _finish() {
    perform(context, () => widget.api.setSetting('onboardingCompleted', true));
  }

  void _goTo(int page) {
    final duration = context.motionDuration(const Duration(milliseconds: 260));
    if (duration == Duration.zero) {
      _pages.jumpToPage(page);
    } else {
      _pages.animateToPage(page, duration: duration, curve: Curves.easeOutCubic);
    }
  }

  @override
  Widget build(BuildContext context) {
    final colors = context.colorScheme;
    return Scaffold(
      body: SafeArea(
        child: Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 520),
            child: Column(
              children: [
                Padding(
                  padding: const EdgeInsets.fromLTRB(20, 4, 8, 0),
                  child: Row(
                    children: [
                      Semantics(
                        label: context.tr('第 ${_index + 1} 步，共 3 步', 'Step ${_index + 1} of 3'),
                        child: Row(
                          children: [
                            for (var i = 0; i < 3; i++)
                              Container(
                                margin: const EdgeInsets.only(right: 6),
                                width: 8,
                                height: 8,
                                decoration: BoxDecoration(
                                  shape: BoxShape.circle,
                                  color: i == _index
                                      ? colors.primary
                                      : colors.outlineVariant,
                                ),
                              ),
                          ],
                        ),
                      ),
                      const Spacer(),
                      TextButton(onPressed: _finish, child: Text(context.tr('跳过', 'Skip'))),
                    ],
                  ),
                ),
                Expanded(
                  child: PageView(
                    controller: _pages,
                    onPageChanged: (page) {
                      setState(() => _index = page);
                      if (page == 2) _refreshNotifications();
                    },
                    children: [_welcome(), _storage(), _notificationStep()],
                  ),
                ),
                Padding(
                  padding: const EdgeInsets.fromLTRB(20, 12, 20, 20),
                  child: Row(
                    children: [
                      if (_index > 0) ...[
                        TextButton(
                          onPressed: () => _goTo(_index - 1),
                          child: Text(context.tr('上一步', 'Back')),
                        ),
                        const SizedBox(width: 12),
                      ],
                      Expanded(
                        child: ElasticPress(
                          child: FilledButton(
                            style: FilledButton.styleFrom(
                              minimumSize: const Size(0, 48),
                            ),
                            onPressed: _index == 2
                                ? _finish
                                : () => _goTo(_index + 1),
                            child: Text(_index == 2 ? context.tr('开始使用', 'Get started') : context.tr('下一步', 'Next')),
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _step(String title, List<Widget> content) => Center(
    child: SingleChildScrollView(
      padding: const EdgeInsets.all(20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(title, style: AppTextStyle.title1.of(context)),
          const SizedBox(height: 16),
          ...content,
        ],
      ),
    ),
  );

  Widget _card(Glyph icon, String title, String detail, {String? mode}) {
    final selected =
        widget.api.settings.value.text('storageMode', 'public') == mode;
    final colors = context.colorScheme;
    return Semantics(
      selected: mode == null ? null : selected,
      child: SurfaceCard(
        onTap: mode == null
            ? null
            : () => perform(context, () async {
                if (mode == 'custom') {
                  await widget.api.call<Object?>('pickCustomDirectory');
                } else {
                  await widget.api.setSetting('storageMode', mode);
                }
              }),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            GlyphIcon(icon, color: colors.primary),
            const SizedBox(width: 12),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(title, style: AppTextStyle.headline.of(context)),
                  const SizedBox(height: 6),
                  Text(
                    detail,
                    style: AppTextStyle.subheadline
                        .of(context)
                        .copyWith(color: colors.onSurfaceVariant),
                  ),
                ],
              ),
            ),
            if (selected) GlyphIcon(AppGlyphs.checkCircle, color: colors.primary),
          ],
        ),
      ),
    );
  }

  Widget _welcome() => _step(context.tr('欢迎使用 Su Downloader', 'Welcome to Su Downloader'), [
    Text(
      context.tr(
        '视频 · 图片 · GIF · 音频 · 实况照片',
        'Videos · Images · GIFs · Audio · Live Photos',
      ),
      style: AppTextStyle.subheadline.of(context).copyWith(
        color: context.colorScheme.primary,
      ),
    ),
    const SizedBox(height: 24),
    _card(
      AppGlyphs.send,
      context.tr('系统分享直接下载', 'Download from the share menu'),
      context.tr(
        '在抖音、小红书、X、B 站等应用中点击「分享 → Su Downloader」。',
        'In Douyin, Xiaohongshu, X, Bilibili or another app, choose Share → Su Downloader.',
      ),
    ),
    const SizedBox(height: 12),
    _card(
      AppGlyphs.paste,
      context.tr('粘贴单条或批量链接', 'Paste one link or a batch'),
      context.tr(
        '回到应用内一键粘贴，支持图集逐项勾选与最多 20 条批量下载。',
        'Paste up to 20 links at once or pick individual items from a gallery.',
      ),
    ),
    const SizedBox(height: 20),
    Text(
      context.tr(
        '无需强制登录即可使用基础下载，按需登录解锁高清或受限内容。',
        'Basic downloads work without signing in. Some high-quality or restricted media may require an account.',
      ),
      style: AppTextStyle.footnote.of(context).copyWith(
        color: context.colorScheme.onSurfaceVariant,
      ),
    ),
  ]);

  Widget _storage() => _step(context.tr('设置默认保存位置', 'Choose a default save location'), [
    if (_sibling case final info?) ...[
      PackageMigrationCard(
        api: widget.api,
        info: info,
        actionLabel: context.tr('从备份恢复', 'Restore from backup'),
      ),
      const SizedBox(height: 12),
    ],
    _card(
      AppGlyphs.photos,
      context.tr('公共媒体目录（推荐）', 'Public media folder (recommended)'),
      widget.api.settings.value.flag('legacyPublicStoragePermission')
          ? context.tr(
            '系统相册与文件管理器直接可见，当前系统需要存储权限，卸载应用不会丢失已保存文件。',
            'Files appear in your gallery and file manager and remain after uninstalling. This device requires storage permission.',
          )
          : context.tr(
            '系统相册与文件管理器直接可见，无需额外存储权限，卸载应用不会丢失已保存文件。',
            'Files appear in your gallery and file manager and remain after uninstalling. No extra storage permission is needed.',
          ),
      mode: 'public',
    ),
    const SizedBox(height: 12),
    _card(
      AppGlyphs.lock,
      context.tr('应用专属目录', 'App folder'),
      context.tr(
        '仅应用内可见、不入系统相册；卸载应用时文件会一并删除。',
        'Files are visible only in the app and are deleted when you uninstall it.',
      ),
      mode: 'private',
    ),
    const SizedBox(height: 12),
    _card(
      AppGlyphs.export,
      context.tr('自定义目录', 'Custom folder'),
      context.tr(
        '通过系统目录选择器指定保存位置；卸载应用不删除已导出文件。',
        'Choose a folder with the system picker. Exported files remain after uninstalling.',
      ),
      mode: 'custom',
    ),
  ]);

  Widget _notificationStep() => _step(context.tr('通知与后台下载', 'Notifications and background downloads'), [
    _card(
      _notifications ? AppGlyphs.checkCircle : AppGlyphs.cloudDownload,
      _notifications ? context.tr('已开启通知', 'Notifications are on') : context.tr('尚未开启通知', 'Notifications are off'),
      context.tr(
        '开启后可查看常驻的后台下载进度，接收系统分享完成提醒和实况合成状态提示。',
        'See ongoing progress, completion alerts for shared links and Live Photo processing updates.',
      ),
    ),
    const SizedBox(height: 16),
    if (!_notifications)
      FilledButton.tonal(
        onPressed: _requesting ? null : _requestNotifications,
        child: Text(context.tr('开启进度通知', 'Enable progress notifications')),
      ),
    const SizedBox(height: 8),
    Text(
      context.tr(
        '通知为可选项，稍后也可在系统设置中更改。',
        'Notifications are optional. You can change them later in system settings.',
      ),
      textAlign: TextAlign.center,
      style: AppTextStyle.footnote.of(context),
    ),
  ]);
}
