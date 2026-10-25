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
    SettingSpec('usePublicStorage', '保存到公共下载目录', 'bool'),
    SettingSpec('defaultDirectory', '默认保存目录', 'input'),
    SettingSpec('autoClassify', '按站点分类建文件夹', 'bool'),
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
    SettingSpec('autoAcquireDouyinCookie', '抖音自动获取 Cookie', 'bool'),
    SettingSpec('login', '登录账号与 Cookie', 'login'),
    SettingSpec('clearCookies', '清除已保存的 Cookie', 'action'),
  ],
  '通知与后台': [
    SettingSpec('notifyOnComplete', '下载完成通知', 'bool'),
    SettingSpec('persistentProgress', '常驻进度通知', 'bool'),
  ],
  '引擎与高级': [
    SettingSpec('autoUpdateYtdlp', '启动时自动更新 yt-dlp', 'bool'),
    SettingSpec('engine', 'yt-dlp 版本与更新', 'engine'),
    SettingSpec('ytDlpArgs', 'yt-dlp 高级参数', 'multiline'),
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
  if (spec.kind == 'bool') return config.flag(spec.key) ? '已开启' : '已关闭';
  final value = config[spec.key];
  for (final choice in spec.choices) {
    if (choice.$1.toString() == value?.toString()) return choice.$2;
  }
  if (spec.kind == 'color') return '自定义与预设颜色';
  if (spec.kind == 'login') return '管理本机登录凭证';
  if (spec.kind == 'engine') return '查看版本、检查更新';
  if (spec.kind == 'action') return '所有站点';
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
            ...settingGroups.entries.map(
              (group) => SurfaceCard(
                onTap: () => BaseNavigator.push(
                  context,
                  SettingsGroupPage(api: widget.api, group: group.key),
                ),
                child: Row(
                  spacing: 14,
                  children: [
                    GlyphIcon(
                      group.key == '外观与交互'
                          ? AppGlyphs.palette
                          : group.key == '网络与登录'
                          ? AppGlyphs.wifi
                          : group.key == '引擎与高级'
                          ? AppGlyphs.wrench
                          : AppGlyphs.sliders,
                    ),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            group.key,
                            style: AppTextStyle.headline.of(context),
                          ),
                          const SizedBox(height: 4),
                          Text(
                            group.value.take(3).map((s) => s.title).join(' · '),
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: AppTextStyle.caption1.of(context),
                          ),
                        ],
                      ),
                    ),
                    const GlyphIcon(AppGlyphs.chevronForward),
                  ],
                ),
              ),
            )
          else ...[
            for (final group in settingGroups.entries)
              for (final spec in group.value)
                if (spec.title.toLowerCase().contains(query.toLowerCase()) ||
                    group.key.contains(query))
                  SurfaceCard(
                    onTap: () => BaseNavigator.push(
                      context,
                      SettingsGroupPage(
                        api: widget.api,
                        group: group.key,
                        focusKey: spec.key,
                      ),
                    ),
                    child: ListTile(
                      contentPadding: EdgeInsets.zero,
                      title: Text(spec.title),
                      subtitle: Text(group.key),
                      trailing: const GlyphIcon(AppGlyphs.chevronForward),
                    ),
                  ),
          ],
          SurfaceCard(
            onTap: () => BaseNavigator.push(context, const AboutPage()),
            child: const Row(
              children: [
                Expanded(child: Text('关于与开源')),
                Text('1.6.0'),
                SizedBox(width: 8),
                GlyphIcon(AppGlyphs.chevronForward),
              ],
            ),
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
  @override
  Widget build(BuildContext context) => ValueListenableBuilder<Data>(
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
            if (widget.group == '外观与交互')
              SurfaceCard(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text('主题预览', style: AppTextStyle.headline.of(context)),
                    const SizedBox(height: 12),
                    Row(
                      spacing: 12,
                      children: [
                        const Expanded(child: Text('颜色、材质与动效即时生效')),
                        ElasticPress(
                          child: FilledButton(
                            onPressed: () {},
                            child: const Text('主要操作'),
                          ),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
            for (final spec in settingGroups[widget.group]!)
              if ((!['proxyUrl', 'proxyType'].contains(spec.key) ||
                      config.flag('proxyEnabled')) ||
                  spec.key == widget.focusKey)
                _SettingRow(
                  key: spec.key == widget.focusKey ? target : null,
                  api: widget.api,
                  spec: spec,
                  config: config,
                ),
            if (widget.group == '存储与文件')
              SurfaceCard(
                child: Text(
                  config.flag('storagePermission')
                      ? '公共下载目录访问已授权。实际保存位置会显示在新建下载面板中。'
                      : '未授予公共目录访问时，文件会保存到应用目录。开启公共目录后可前往系统设置授权。',
                ),
              ),
            if (widget.group == '网络与登录')
              const SurfaceCard(
                child: Text('国内站点和相关 CDN 按现有规则直连；Cookie 只保存在本机。'),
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
  });
  final NativeApi api;
  final SettingSpec spec;
  final Data config;
  Future<void> open(BuildContext context) async {
    if (spec.kind == 'login') {
      await BaseNavigator.push(context, LoginPickerPage(api: api));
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
      }
    } else if (spec.kind == 'engine') {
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
        await perform(context, () => api.call<Object?>('updateEngine'));
      }
    } else if (spec.kind == 'choice') {
      final choice = await showSheet<Object>(
        context: context,
        builder: (sheetContext) => CommonScaffold(
          title: spec.title,
          body: AppList(
            children: [
              for (final item in spec.choices)
                SurfaceCard(
                  onTap: () => Navigator.pop(sheetContext, item.$1),
                  child: Row(
                    children: [
                      Expanded(child: Text(item.$2)),
                      if (config[spec.key]?.toString() == item.$1.toString())
                        const SelectionBadge(),
                    ],
                  ),
                ),
            ],
          ),
        ),
      );
      if (choice != null && context.mounted) {
        await perform(context, () => api.setSetting(spec.key, choice));
      }
    } else if (spec.kind == 'color') {
      final color = await showSheet<int>(
        context: context,
        builder: (sheetContext) => CommonScaffold(
          title: '主题颜色',
          body: AppList(
            children: [
              SurfaceCard(
                child: Wrap(
                  spacing: 16,
                  runSpacing: 16,
                  children: [
                    for (final seed in seedColors)
                      Semantics(
                        label: '主题颜色 ${seed.toRadixString(16)}',
                        button: true,
                        child: GestureDetector(
                          onTap: () => Navigator.pop(sheetContext, seed),
                          child: Container(
                            width: 48,
                            height: 48,
                            decoration: BoxDecoration(
                              shape: BoxShape.circle,
                              color: Color(seed),
                            ),
                            child: config.number('themeSeed') == seed
                                ? const Center(
                                    child: GlyphIcon(
                                      AppGlyphs.check,
                                      color: Colors.white,
                                    ),
                                  )
                                : null,
                          ),
                        ),
                      ),
                  ],
                ),
              ),
            ],
          ),
        ),
      );
      if (color != null && context.mounted) {
        await perform(context, () => api.setSetting('themeSeed', color));
      }
    } else {
      final value = await showFormSheet<String>(
        context: context,
        builder: (_) => EditValueSheet(
          title: spec.title,
          value: config.text(spec.key),
          hint: spec.hint,
          number: spec.kind == 'number',
          multiline: spec.kind == 'multiline',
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
  Widget build(BuildContext context) => SurfaceCard(
    onTap: spec.kind == 'bool'
        ? () => perform(
            context,
            () => api.setSetting(spec.key, !config.flag(spec.key)),
          )
        : () => open(context),
    child: Row(
      spacing: 12,
      children: [
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(spec.title, style: AppTextStyle.body.of(context)),
              if (spec.kind != 'bool')
                Padding(
                  padding: const EdgeInsets.only(top: 4),
                  child: Text(
                    settingValue(spec, config),
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                    style: AppTextStyle.footnote
                        .of(context)
                        .copyWith(color: context.colorScheme.onSurfaceVariant),
                  ),
                ),
            ],
          ),
        ),
        if (spec.kind == 'bool')
          CommonSwitch(
            value: config.flag(spec.key),
            semanticLabel: spec.title,
            onChanged: (v) =>
                perform(context, () => api.setSetting(spec.key, v)),
          )
        else
          const GlyphIcon(AppGlyphs.chevronForward),
      ],
    ),
  );
}

class EditValueSheet extends StatefulWidget {
  const EditValueSheet({
    super.key,
    required this.title,
    required this.value,
    this.hint = '',
    this.number = false,
    this.multiline = false,
  });
  final String title, value, hint;
  final bool number, multiline;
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
    if (widget.number && int.tryParse(controller.text.trim()) == null) {
      setState(() => error = '请输入有效整数');
      return;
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
    body: AppList(
      children: [
        SurfaceCard(
          child: TextField(
            controller: controller,
            autofocus: true,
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
  );
}

class AboutPage extends StatelessWidget {
  const AboutPage({super.key});
  @override
  Widget build(BuildContext context) => CommonScaffold(
    title: '关于与开源',
    body: AppList(
      children: [
        const SurfaceCard(
          child: Text(
            'Su Downloader 1.6.0\nAndroid Flutter 界面\n下载引擎：yt-dlp / FFmpeg',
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
                  applicationVersion: '1.6.0',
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
