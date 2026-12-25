import '../app_widgets.dart';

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

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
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
                        label: '第 ${_index + 1} 步，共 3 步',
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
                      TextButton(onPressed: _finish, child: const Text('跳过')),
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
                          child: const Text('上一步'),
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
                            child: Text(_index == 2 ? '开始使用' : '下一步'),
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

  Widget _welcome() => _step('欢迎使用 Su Downloader', [
    Text(
      '视频 · 图片 · GIF · 音频 · 实况照片',
      style: AppTextStyle.subheadline.of(context).copyWith(
        color: context.colorScheme.primary,
      ),
    ),
    const SizedBox(height: 24),
    _card(
      AppGlyphs.send,
      '系统分享直接下载',
      '在抖音、小红书、X、B 站等应用中点击「分享 → Su Downloader」。',
    ),
    const SizedBox(height: 12),
    _card(
      AppGlyphs.paste,
      '粘贴单条或批量链接',
      '回到应用内一键粘贴，支持图集逐项勾选与最多 20 条批量下载。',
    ),
    const SizedBox(height: 20),
    Text(
      '无需强制登录即可使用基础下载，按需登录解锁高清或受限内容。',
      style: AppTextStyle.footnote.of(context).copyWith(
        color: context.colorScheme.onSurfaceVariant,
      ),
    ),
  ]);

  Widget _storage() => _step('设置默认保存位置', [
    _card(
      AppGlyphs.photos,
      '公共媒体目录（推荐）',
      widget.api.settings.value.flag('legacyPublicStoragePermission')
          ? '系统相册与文件管理器直接可见，当前系统需要存储权限，卸载应用不会丢失已保存文件。'
          : '系统相册与文件管理器直接可见，无需额外存储权限，卸载应用不会丢失已保存文件。',
      mode: 'public',
    ),
    const SizedBox(height: 12),
    _card(
      AppGlyphs.lock,
      '应用专属目录',
      '仅应用内可见、不入系统相册；卸载应用时文件会一并删除。',
      mode: 'private',
    ),
    const SizedBox(height: 12),
    _card(
      AppGlyphs.export,
      '自定义目录',
      '通过系统目录选择器指定保存位置；卸载应用不删除已导出文件。',
      mode: 'custom',
    ),
  ]);

  Widget _notificationStep() => _step('通知与后台下载', [
    _card(
      _notifications ? AppGlyphs.checkCircle : AppGlyphs.cloudDownload,
      _notifications ? '已开启通知' : '尚未开启通知',
      '开启后可查看常驻的后台下载进度，接收系统分享完成提醒和实况合成状态提示。',
    ),
    const SizedBox(height: 16),
    if (!_notifications)
      FilledButton.tonal(
        onPressed: _requesting ? null : _requestNotifications,
        child: const Text('开启进度通知'),
      ),
    const SizedBox(height: 8),
    Text(
      '通知为可选项，稍后也可在系统设置中更改。',
      textAlign: TextAlign.center,
      style: AppTextStyle.footnote.of(context),
    ),
  ]);
}
