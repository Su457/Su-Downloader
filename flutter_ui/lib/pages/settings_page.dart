import 'appearance_page.dart';
import '../app_widgets.dart';
import 'login_page.dart';

class SettingSpec {
  const SettingSpec(
    this.key,
    this.title,
    this.kind, {
    this.choices = const [],
    this.hint = '',
  });
  final String key, title, kind, hint;
  final List<(Object, String)> choices;

  bool enabled(Data config) =>
      config.flag(key, key == 'clipboardAutoDetect' || key == 'saveHistory');
}

const settingGroups = <String, List<SettingSpec>>{
  '外观与交互': [
    SettingSpec(
      'themeMode',
      '主题模式',
      'choice',
      choices: [('system', '跟随系统'), ('light', '浅色'), ('dark', '深色')],
    ),
    SettingSpec('themeSeed', '主题颜色', 'color'),
    SettingSpec('dynamicColor', '使用系统动态取色', 'bool'),
    SettingSpec(
      'colorStyle',
      '配色风格',
      'choice',
      choices: [
        ('vivid', '鲜明'),
        ('tinted', '染色'),
        ('soft', '柔和'),
        ('monochrome', '单色'),
      ],
    ),
    SettingSpec(
      'glassMode',
      '玻璃效果',
      'choice',
      choices: [('none', '关闭'), ('standard', '标准'), ('ultra', '完整')],
    ),
    SettingSpec('pureBlack', '纯黑背景', 'bool'),
    SettingSpec(
      'tabAnimation',
      '页面切换',
      'choice',
      choices: [('fade', '淡入淡出'), ('slide', '滑动')],
    ),
    SettingSpec(
      'textScale',
      '文字大小',
      'choice',
      choices: [('0.9', '较小'), ('1.0', '标准'), ('1.15', '较大'), ('1.3', '更大')],
    ),
  ],
  '下载偏好': [
    SettingSpec(
      'defaultContentType',
      '默认下载内容',
      'choice',
      choices: [
        ('VIDEO', '仅视频'),
        ('VIDEO_SUBS', '视频＋字幕'),
        ('AUDIO', '仅音频'),
        ('MP3', 'MP3'),
      ],
    ),
    SettingSpec(
      'defaultQuality',
      '默认清晰度',
      'choice',
      choices: [
        ('best', '自动最佳'),
        ('2160', '4K'),
        ('1440', '2K'),
        ('1080', '1080p'),
        ('720', '720p'),
        ('480', '480p'),
      ],
    ),
    SettingSpec(
      'defaultFormat',
      '默认格式',
      'choice',
      choices: [
        ('mp4', 'MP4'),
        ('mkv', 'MKV'),
        ('webm', 'WEBM'),
        ('mp3', 'MP3'),
        ('flac', 'FLAC'),
      ],
    ),
    SettingSpec('maxConcurrent', '同时下载数量', 'number', hint: '1–10'),
    SettingSpec('retries', '失败重试次数', 'number', hint: '0–20'),
    SettingSpec('rateLimit', '下载限速', 'input', hint: '留空不限速，例如 2M'),
  ],
  '存储与文件': [
    SettingSpec(
      'storageMode',
      '保存位置',
      'storage',
      choices: [
        ('public', '公共媒体目录（推荐，相册可见）'),
        ('private', '应用专属目录'),
        ('custom', '自定义目录'),
      ],
    ),
    SettingSpec('autoClassify', '按站点分类建文件夹', 'bool'),
    SettingSpec('defaultDirectory', '应用内保存目录', 'input', hint: '填写相对路径'),
    SettingSpec(
      'conflictAction',
      '同名文件处理',
      'choice',
      choices: [('rename', '自动重命名'), ('overwrite', '覆盖'), ('skip', '跳过')],
    ),
  ],
  '字幕': [
    SettingSpec('subtitleDownload', '自动下载字幕', 'bool'),
    SettingSpec('subtitleEmbed', '字幕嵌入视频', 'bool'),
    SettingSpec('subtitleLanguage', '字幕语言', 'input', hint: 'zh-Hans,en'),
  ],
  '网络与登录': [
    SettingSpec('proxyEnabled', '使用代理', 'bool'),
    SettingSpec(
      'proxyType',
      '代理协议',
      'choice',
      choices: [
        ('http', 'HTTP'),
        ('https', 'HTTPS'),
        ('socks4', 'SOCKS4'),
        ('socks5', 'SOCKS5'),
      ],
    ),
    SettingSpec('proxyUrl', '代理地址', 'input', hint: '127.0.0.1:7890'),
    SettingSpec('login', '登录账号与 Cookie', 'login'),
    SettingSpec('clearCookies', '清除已保存的 Cookie', 'action'),
  ],
  '通知与后台': [
    SettingSpec(
      'shareMode',
      '系统分享方式',
      'choice',
      choices: [
        ('sheet', '快捷确认面板'),
        ('preview', '自动解析预览'),
        ('quick', '极速后台直下'),
      ],
    ),
    SettingSpec('notifyOnComplete', '下载完成通知', 'bool'),
    SettingSpec('persistentProgress', '常驻进度通知', 'bool'),
  ],
  '引擎与高级': [
    SettingSpec(
      'douyinParseMode',
      '抖音视频解析',
      'choice',
      choices: [('hd', '高清优先'), ('fast', '极速优先（720p）')],
    ),
    SettingSpec('autoUpdateYtdlp', '启动时自动更新 yt-dlp', 'bool'),
    SettingSpec('engine', 'yt-dlp 版本与更新', 'engine'),
    SettingSpec('ytDlpArgs', 'yt-dlp 高级参数', 'multiline'),
  ],
  '隐私与安全': [
    SettingSpec('clipboardAutoDetect', '打开新建面板时自动识别剪贴板链接', 'bool'),
    SettingSpec('saveHistory', '记录下载历史', 'bool'),
    SettingSpec('exportDiagnostics', '复制脱敏诊断信息', 'diagnostics'),
  ],
};
const seedColors = [
  0xFF007AFF,
  0xFF8D9BFF,
  0xFF3BC6CE,
  0xFF3CBE82,
  0xFFEC82B4,
  0xFFF0924E,
  0xFFEF6B6B,
  0xFFDDB13F,
  0xFF8AA3CC,
];
String settingValue(SettingSpec spec, Data config) {
  if (spec.kind == 'bool') return spec.enabled(config) ? '已开启' : '已关闭';
  final value = spec.key == 'storageMode'
      ? config.text('storageMode', 'public')
      : config[spec.key];
  for (final choice in spec.choices) {
    if (choice.$1.toString() == value?.toString()) return choice.$2;
  }
  if (spec.kind == 'color') return '自定义与预设颜色';
  if (spec.kind == 'login') return '管理本机登录凭证';
  if (spec.kind == 'engine') return '查看版本、检查更新';
  if (spec.kind == 'action') return '所有站点';
  if (spec.kind == 'diagnostics') return '包含设备型号、版本、可用空间、登录状态数量和近期错误类型';
  return value?.toString().isNotEmpty == true ? value.toString() : '未设置';
}

class SettingsPage extends StatefulWidget {
  const SettingsPage({super.key, required this.api, required this.scaffoldKey});
  final NativeApi api;
  final GlobalKey<CommonScaffoldState> scaffoldKey;
  @override
  State<SettingsPage> createState() => _SettingsPageState();
}

class _SettingsPageState extends State<SettingsPage> {
  String query = '';
  @override
  Widget build(BuildContext context) => ValueListenableBuilder<Data>(
    valueListenable: widget.api.settings,
    builder: (context, config, _) => CommonScaffold(
      key: widget.scaffoldKey,
      title: '设置',
      searchInBar: true,
      searchState: AppBarSearchState(
        onSearch: (v) => setState(() => query = v),
      ),
      body: AppList(
        key: const PageStorageKey('settings'),
        children: [
          if (query.isEmpty)
            generateSection(
              items: [
                for (final group in settingGroups.entries)
                  ListItem.open(
                    leading: GlyphIcon(
                      group.key == '外观与交互'
                          ? AppGlyphs.palette
                          : group.key == '网络与登录'
                          ? AppGlyphs.wifi
                          : group.key == '引擎与高级'
                          ? AppGlyphs.wrench
                          : AppGlyphs.sliders,
                    ),
                    title: Text(group.key),
                    subtitle: Text(
                      group.key == '隐私与安全'
                          ? '剪贴板、下载历史与诊断信息'
                          : group.value
                                .take(2)
                                .map((s) => settingValue(s, config))
                                .join(' · '),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                    widget: SettingsGroupPage(
                      api: widget.api,
                      group: group.key,
                    ),
                  ),
              ],
            )
          else
            generateSection(
              items: [
                for (final group in settingGroups.entries)
                  for (final spec in group.value)
                    if (spec.title.toLowerCase().contains(
                          query.toLowerCase(),
                        ) ||
                        group.key.contains(query))
                      ListItem.open(
                        title: Text(spec.title),
                        subtitle: Text(group.key),
                        widget: SettingsGroupPage(
                          api: widget.api,
                          group: group.key,
                          focusKey: spec.key,
                        ),
                      ),
              ],
            ),
          generateSection(
            items: [
              ListItem.open(
                title: const Text('关于与开源'),
                trailing: Text(config.text('appVersion', '1.6.3')),
                widget: AboutPage(version: config.text('appVersion', '1.6.3')),
              ),
            ],
          ),
        ],
      ),
    ),
  );
}

class SettingsGroupPage extends StatefulWidget {
  const SettingsGroupPage({
    super.key,
    required this.api,
    required this.group,
    this.focusKey,
  });
  final NativeApi api;
  final String group;
  final String? focusKey;
  @override
  State<SettingsGroupPage> createState() => _SettingsGroupPageState();
}

class _SettingsGroupPageState extends State<SettingsGroupPage> {
  final target = GlobalKey();
  bool revealed = false;
  String? loginWarning;
  Data? stats;
  bool working = false;

  Future<void> refreshStorage() async {
    final result = await perform(
      context,
      () => widget.api.call<Object?>('storageStats'),
    );
    if (mounted) setState(() => stats = dataOf(result));
  }

  Future<void> manageStorage(bool exportFiles) async {
    if (working) return;
    final accepted = await confirm(
      context,
      exportFiles ? '导出旧文件？' : '清理临时文件与缓存？',
      exportFiles
          ? '将应用目录中的媒体移到公共目录。同名文件会自动重命名，导出成功后删除应用内副本。'
          : '清除缩略图和已移出队列的临时文件。下载中和已暂停的任务会保留。',
      accept: exportFiles ? '导出' : '清理',
    );
    if (!mounted || !accepted) return;
    setState(() => working = true);
    final result = await perform(
      context,
      () => widget.api.call<Object?>(
        exportFiles ? 'exportPrivateDownloads' : 'cleanTempFiles',
      ),
    );
    if (!mounted) return;
    setState(() => working = false);
    if (result != null) {
      final data = dataOf(result);
      final size = bytes(data.number('bytes'));
      final retained = data.number('retained');
      final message = exportFiles
          ? '已迁移 ${data.number('count')} 个文件，共 $size'
              '${retained > 0 ? '，另有 $retained 个副本未能删除' : ''}'
          : '已释放 $size';
      if (!exportFiles) widget.api.clearThumbnailCache();
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(message)),
      );
    }
    await refreshStorage();
  }

  Widget storageCard() {
    final data = stats;
    final free = data?.number('freeBytes') ?? 0;
    final total = data?.number('totalBytes') ?? 0;
    return SurfaceCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const Text('存储空间'),
          const SizedBox(height: 10),
          if (data == null || working) const LinearProgressIndicator(),
          if (data != null && total > 0) ...[
            Text('可用 ${bytes(free)} / 共 ${bytes(total)}'),
            const SizedBox(height: 8),
            LinearProgressIndicator(value: 1 - free / total),
            const SizedBox(height: 12),
            Text('应用目录 · ${data.number('privateCount')} 个文件 · ${bytes(data.number('privateBytes'))}'),
            Text('临时文件与缓存 · ${bytes(data.number('tempBytes'))}'),
          ] else if (data != null)
            TextButton(onPressed: refreshStorage, child: const Text('重新读取空间信息')),
          const SizedBox(height: 8),
          TextButton(
            onPressed: working ? null : () => manageStorage(true),
            child: const Text('导出应用目录中的旧文件到公共相册'),
          ),
          TextButton(
            onPressed: working ? null : () => manageStorage(false),
            child: const Text('清理临时文件与缓存'),
          ),
        ],
      ),
    );
  }

  @override
  void initState() {
    super.initState();
    if (widget.group == '网络与登录') refreshCredentials();
    if (widget.group == '存储与文件') refreshStorage();
  }

  Future<void> refreshCredentials() async {
    final result = await perform(
      context,
      () => widget.api.call<Object?>('loginSites'),
    );
    if (!mounted) return;
    final sites = rowsOf(result);
    int count(String status) =>
        sites.where((row) => row.text('status') == status).length;
    final warning = [
      if (count('expired') > 0) '${count('expired')} 个已过期',
      if (count('expiring') > 0) '${count('expiring')} 个即将到期',
    ].join(' · ');
    setState(() => loginWarning = warning.isEmpty ? null : warning);
  }

  @override
  Widget build(BuildContext context) => widget.group == '外观与交互'
      ? AppearancePage(api: widget.api, focusKey: widget.focusKey)
      : ValueListenableBuilder<Data>(
          valueListenable: widget.api.settings,
          builder: (context, config, _) {
            if (!revealed && widget.focusKey != null) {
              revealed = true;
              WidgetsBinding.instance.addPostFrameCallback((_) {
                final c = target.currentContext;
                if (c != null) {
                  Scrollable.ensureVisible(
                    c,
                    duration: context.motionDuration(
                      const Duration(milliseconds: 300),
                    ),
                    alignment: .25,
                  );
                }
              });
            }
            return CommonScaffold(
              title: widget.group,
              body: AppList(
                children: [
                  generateSection(
                    items: [
                      for (final spec in settingGroups[widget.group]!)
                        if ((spec.key != 'defaultDirectory' ||
                                config.text('storageMode') == 'private') &&
                            (!['proxyUrl', 'proxyType'].contains(spec.key) ||
                                config.flag('proxyEnabled') ||
                                spec.key == widget.focusKey))
                          _SettingRow(
                            key: spec.key == widget.focusKey ? target : null,
                            api: widget.api,
                            spec: spec,
                            config: config,
                            loginWarning: loginWarning,
                            refreshCredentials: refreshCredentials,
                          ),
                    ],
                  ),
                  if (widget.group == '存储与文件') storageCard(),
                  if (widget.group == '隐私与安全')
                    const SurfaceCard(
                      child: Text(
                        '关闭自动识别后仍可手动粘贴。关闭历史记录只影响新记录，已有历史和下载文件会保留。',
                      ),
                    ),
                  if (widget.group == '网络与登录')
                    const SurfaceCard(
                      child: Text('国内站点和相关 CDN 按现有规则直连；Cookie 只保存在本机。'),
                    ),
                  if (widget.group == '引擎与高级')
                    const SurfaceCard(
                      child: Text(
                        '抖音「高清优先」走桌面网页获取最高 4K；「极速优先」约 1 秒出结果但通常最高 720p，解析后可在新建面板单次切换高清重解析。抖音图集与实况图不受影响。',
                      ),
                    ),
                ],
              ),
            );
          },
        );
}

class _SettingRow extends StatelessWidget {
  const _SettingRow({
    super.key,
    required this.api,
    required this.spec,
    required this.config,
    required this.loginWarning,
    required this.refreshCredentials,
  });
  final String? loginWarning;
  final VoidCallback refreshCredentials;
  final NativeApi api;
  final SettingSpec spec;
  final Data config;
  Future<void> open(BuildContext context) async {
    if (spec.kind == 'diagnostics') {
      final copied = await perform(
        context,
        () => api.call<bool>('exportDiagnostics'),
      );
      if (context.mounted && copied == true) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('脱敏诊断信息已复制到剪贴板')),
        );
      }
    } else if (spec.kind == 'action') {
      if (await confirm(
            context,
            '清除 Cookie？',
            '将清除所有站点的登录凭证，不影响已下载文件。',
            accept: '清除',
            destructive: true,
          ) &&
          context.mounted) {
        await perform(context, () => api.call<Object?>('clearCookies'));
        if (context.mounted) refreshCredentials();
      }
    } else if (spec.kind == 'engine') {
      await checkEngineUpdate(context, api);
    } else {
      final value = await showFormSheet<String>(
        context: context,
        builder: (_) => EditValueSheet(
          title: spec.title,
          value: config.text(spec.key),
          hint: spec.hint,
          number: spec.kind == 'number',
          multiline: spec.kind == 'multiline',
          minNumber: spec.key == 'maxConcurrent' ? 1 : 0,
          maxNumber: spec.key == 'maxConcurrent' ? 10 : 20,
        ),
      );
      if (value != null && context.mounted) {
        await perform(
          context,
          () => api.setSetting(
            spec.key,
            spec.kind == 'number' ? int.parse(value) : value,
          ),
        );
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    if (spec.kind == 'storage') {
      final selected = config.text('storageMode', 'public');
      final uri = Uri.tryParse(config.text('customTreeUri'));
      final segments = uri?.pathSegments ?? const <String>[];
      return Column(
        children: [
          for (final choice in spec.choices)
            ListItem(
              title: Text(choice.$2),
              subtitle: choice.$1 == 'custom' && segments.isNotEmpty
                  ? Text(segments.last, maxLines: 2, overflow: TextOverflow.ellipsis)
                  : null,
              trailing: selected == choice.$1
                  ? const GlyphIcon(AppGlyphs.check)
                  : null,
              onTap: () => perform(context, () async {
                if (choice.$1 == 'custom') {
                  await api.call<Object?>('pickCustomDirectory');
                } else {
                  await api.setSetting(spec.key, choice.$1);
                }
              }),
            ),
        ],
      );
    }
    if (spec.kind == 'bool') {
      return ListItem.toggle(
        title: Text(spec.title),
        value: spec.enabled(config),
        onChanged: (v) => perform(context, () => api.setSetting(spec.key, v)),
      );
    }
    if (spec.kind == 'choice') {
      final selected = spec.choices.firstWhere(
        (c) => c.$1.toString() == config[spec.key]?.toString(),
        orElse: () => spec.choices.first,
      );
      return ListItem<Object>.options(
        title: Text(spec.title),
        value: selected.$1,
        options: spec.choices.map((c) => c.$1).toList(),
        textBuilder: (v) => spec.choices.firstWhere((c) => c.$1 == v).$2,
        onChanged: (v) => perform(context, () => api.setSetting(spec.key, v)),
      );
    }
    if (spec.kind == 'login') {
      return ListItem.open(
        title: Text(spec.title),
        subtitle: Text(
          loginWarning ?? settingValue(spec, config),
          style: loginWarning == null
              ? null
              : TextStyle(color: context.colorScheme.error),
        ),
        widget: LoginPickerPage(api: api),
        onChanged: (_) => refreshCredentials(),
      );
    }
    return ListItem(
      title: Text(spec.title),
      subtitle: Text(
        settingValue(spec, config),
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
      ),
      trailing: const GlyphIcon(AppGlyphs.chevronForward),
      onTap: () => open(context),
    );
  }
}

Future<void> checkEngineUpdate(BuildContext context, NativeApi api) async {
  final version = await perform(
    context,
    () => api.call<String>('engineVersion'),
  );
  if (!context.mounted) return;
  if (await confirm(
        context,
        'yt-dlp ${version ?? "内置版本"}',
        '检查并安装可用的引擎更新。',
        accept: '检查更新',
      ) &&
      context.mounted) {
    final result = await perform(
      context,
      () => api.call<String>('updateEngine'),
    );
    if (context.mounted && result != null) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(result == '已是最新版本' ? result : '已更新到 yt-dlp $result'),
        ),
      );
    }
  }
}

class EditValueSheet extends StatefulWidget {
  const EditValueSheet({
    super.key,
    required this.title,
    required this.value,
    this.hint = '',
    this.number = false,
    this.multiline = false,
    this.minNumber = 0,
    this.maxNumber = 20,
  });
  final String title, value, hint;
  final bool number, multiline;
  final int minNumber, maxNumber;
  @override
  State<EditValueSheet> createState() => _EditValueSheetState();
}

class _EditValueSheetState extends State<EditValueSheet> {
  late final controller = TextEditingController(text: widget.value);
  String? error;
  @override
  void dispose() {
    controller.dispose();
    super.dispose();
  }

  void save() {
    if (widget.number) {
      final value = int.tryParse(controller.text.trim());
      if (value == null ||
          value < widget.minNumber ||
          value > widget.maxNumber) {
        setState(
          () => error = '请输入 ${widget.minNumber}–${widget.maxNumber} 之间的整数',
        );
        return;
      }
    }
    Navigator.of(context).pop(controller.text.trim());
  }

  @override
  Widget build(BuildContext context) => CommonScaffold(
    title: widget.title,
    confirmationAction: IconButtonData(
      glyph: AppGlyphs.check,
      tooltip: '保存',
      onPressed: save,
    ),
    body: Builder(
      builder: (bodyContext) => Padding(
        padding: EdgeInsets.fromLTRB(16, bodyContext.contentTopPadding, 16, 20),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            SurfaceCard(
              child: TextField(
                controller: controller,
                autofocus: true,
                textInputAction: widget.multiline
                    ? TextInputAction.newline
                    : TextInputAction.done,
                onSubmitted: widget.multiline ? null : (_) => save(),
                minLines: widget.multiline ? 6 : 1,
                maxLines: widget.multiline ? 12 : 2,
                keyboardType: widget.number
                    ? TextInputType.number
                    : TextInputType.text,
                decoration: InputDecoration(
                  hintText: widget.hint,
                  errorText: error,
                ),
              ),
            ),
          ],
        ),
      ),
    ),
  );
}

class AboutPage extends StatelessWidget {
  const AboutPage({super.key, this.version = '1.6.3'});
  final String version;
  @override
  Widget build(BuildContext context) => CommonScaffold(
    title: '关于与开源',
    body: AppList(
      children: [
        SurfaceCard(
          child: Text(
            'Su Downloader $version\nAndroid Flutter 界面\n下载引擎：yt-dlp / FFmpeg',
          ),
        ),
        SurfaceCard(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('免责声明', style: AppTextStyle.headline.of(context)),
              const SizedBox(height: 8),
              const SelectableText(
                '1. 本应用为开源的本地媒体下载管理工具，仅用于技术学习与个人合法内容管理，与任何第三方平台均无隶属或合作关系。\n'
                '2. 请仅下载您拥有版权、获得合法授权或平台允许保存的内容，切勿用于侵权、绕过 DRM/付费限制或违反平台条款与当地法律的用途。\n'
                '3. 登录凭据、Cookie 与下载记录仅保存在本机，不上传至任何服务器。\n'
                '4. 本应用按“现状”提供，不附带任何担保；使用本应用产生的后果与责任由使用者自行承担。',
              ),
            ],
          ),
        ),
        SurfaceCard(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('FlClash', style: AppTextStyle.headline.of(context)),
              const SizedBox(height: 8),
              const SelectableText(
                '通用界面组件来自 FlClash v0.9.2\n7fd417fb9a9a277c6a9339a8ac87f907df7c25f7\nhttps://github.com/chen08209/FlClash\n版权所有归上游贡献者；Su Downloader 于 2026-10-26 提取并适配。',
              ),
              const SizedBox(height: 12),
              const Text('本安卓改版按 GPL-3.0 提供。对应源码与构建脚本：'),
              const SelectableText('https://github.com/Su457/Su-Downloader'),
              TextButton(
                onPressed: () => showLicensePage(
                  context: context,
                  applicationName: 'Su Downloader',
                  applicationVersion: version,
                ),
                child: const Text('查看开源许可证'),
              ),
            ],
          ),
        ),
      ],
    ),
  );
}
