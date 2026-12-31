import '../media_options.dart';
import 'appearance_page.dart';
import '../app_widgets.dart';
import 'login_page.dart';
import 'package_migration.dart';
import 'help_page.dart';
import 'onboarding_page.dart';

class SettingSpec {
  const SettingSpec(
    this.key,
    this.title,
    this.kind, {
    this.choices = const [],
    this.hint = '',
    this.section,
  });
  final String key, title, kind, hint;
  final String? section;
  final List<(Object, String)> choices;

  bool enabled(Data config) => config.flag(
    key,
    const [
      'autoClassify',
      'subtitleEmbed',
      'notifyOnComplete',
      'persistentProgress',
      'clipboardAutoDetect',
      'saveHistory',
      'autoResumeOnNetwork',
    ].contains(key),
  );
}

const _sections = {
  '下载': ['下载偏好', '存储与文件', '字幕'],
  '通用': ['外观与交互', '通知与后台'],
  '网络与账号': ['网络代理', '账号与登录'],
  '数据与维护': ['隐私与备份', '下载引擎'],
  '关于': ['使用帮助', '关于与反馈'],
};

const settingGroups = <String, List<SettingSpec>>{
  '外观与交互': [
    SettingSpec('appLanguage', '语言', 'choice', choices: languageChoices),
    SettingSpec(
      'themeMode',
      '主题模式',
      'choice',
      choices: [('system', '跟随系统'), ('light', '浅色'), ('dark', '深色')],
    ),
    SettingSpec('themeSeed', '主题颜色', 'color'),
    SettingSpec('dynamicColor', '跟随系统取色', 'bool'),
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
    SettingSpec('pureBlack', '纯黑模式', 'bool'),
    SettingSpec(
      'tabAnimation',
      '页面切换动画',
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
      section: '默认下载选项',
      choices: [('VIDEO', '仅视频'), ('VIDEO_SUBS', '视频＋字幕'), ('AUDIO', '仅音频')],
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
      choices: [...videoFormats, ...audioFormats],
    ),
    SettingSpec(
      'douyinParseMode',
      '抖音视频解析',
      'choice',
      choices: [('fast', '极速优先（720p）'), ('hd', '高清优先')],
    ),
    SettingSpec(
      'maxConcurrent',
      '同时下载数量',
      'number',
      section: '下载任务',
      hint: '1–10',
    ),
    SettingSpec('retries', '失败重试次数', 'number', hint: '0–20'),
    SettingSpec('rateLimit', '下载限速', 'input', hint: '留空不限速，例如 2M'),
    SettingSpec('wifiOnly', '仅 Wi-Fi 下载', 'bool', section: '网络与流量'),
    SettingSpec(
      'mobileDataWarnMb',
      '计费网络大文件提醒',
      'choice',
      choices: [
        (0, '关闭'),
        (50, '达到 50 MB'),
        (100, '达到 100 MB'),
        (200, '达到 200 MB'),
        (500, '达到 500 MB'),
      ],
    ),
    SettingSpec('autoResumeOnNetwork', '网络恢复后自动继续下载', 'bool'),
    SettingSpec(
      'shareMode',
      '接收分享时的操作',
      'choice',
      section: '分享下载',
      choices: [
        ('sheet', '快捷确认面板'),
        ('preview', '自动解析预览'),
        ('quick', '极速后台直下'),
      ],
    ),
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
    SettingSpec('subtitleLanguage', '字幕语言', 'input', hint: 'zh-Hans,en'),
    SettingSpec('subtitleEmbed', '将字幕嵌入视频', 'bool'),
    SettingSpec('subtitleDownload', '同时保留独立字幕文件', 'bool'),
  ],
  '网络代理': [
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
  ],
  '账号与登录': [
    SettingSpec('login', '站点登录与 Cookie', 'login'),
    SettingSpec('clearCookies', '清除所有登录凭证', 'action'),
  ],
  '通知与后台': [
    SettingSpec('notificationAccess', '系统通知权限', 'permission', section: '通知'),
    SettingSpec('notifyOnComplete', '下载结果通知', 'bool'),
    SettingSpec('persistentProgress', '在通知中显示下载进度', 'bool'),
    SettingSpec('romKeepAliveGuide', '后台运行设置', 'guide', section: '后台运行'),
  ],
  '下载引擎': [
    SettingSpec('engine', 'yt-dlp 版本与更新', 'engine', section: 'yt-dlp'),
    SettingSpec('autoUpdateYtdlp', '启动时自动更新 yt-dlp', 'bool'),
    SettingSpec('ytDlpArgs', 'yt-dlp 高级参数', 'multiline', section: '高级设置'),
  ],
  '隐私与备份': [
    SettingSpec('clipboardAutoDetect', '自动识别剪贴板链接', 'bool', section: '隐私'),
    SettingSpec('saveHistory', '记录下载历史', 'bool'),
    SettingSpec('exportBackup', '导出备份', 'backup', section: '备份与恢复'),
    SettingSpec('importBackup', '从备份恢复', 'backup'),
  ],
  '使用帮助': [],
  '关于与反馈': [
    SettingSpec('appUpdate', '应用更新', 'action'),
    SettingSpec('feedback', '问题反馈', 'action'),
    SettingSpec('licenses', '开源与声明', 'action'),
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
Object? settingSelection(SettingSpec spec, Data config) => switch (spec.key) {
  'mobileDataWarnMb' => config.number(spec.key, 100),
  'defaultContentType' =>
    config.text(spec.key, 'VIDEO') == 'MP3'
        ? 'AUDIO'
        : config.text(spec.key, 'VIDEO'),
  'defaultFormat' => compatibleFormat(
    isAudioContent(config.text('defaultContentType')),
    config.text(spec.key),
  ),
  'defaultQuality' => config.text(spec.key, 'best'),
  _ => config[spec.key],
};

String settingValue(SettingSpec spec, Data config) {
  if (spec.kind == 'bool') return spec.enabled(config) ? '已开启' : '已关闭';
  final value = spec.key == 'storageMode'
      ? config.text('storageMode', 'public')
      : spec.key == 'appLanguage'
      ? config.text('appLanguage', 'system')
      : settingSelection(spec, config);
  for (final choice in spec.choices) {
    if (choice.$1.toString() == value?.toString()) return choice.$2;
  }
  if (spec.key == 'mobileDataWarnMb' && value is int) return '$value MB';
  if (spec.kind == 'color') return '自定义与预设颜色';
  if (spec.kind == 'backup') {
    return spec.key == 'exportBackup' ? '保存为 JSON 文件' : '更新设置，合并历史并跳过重复记录';
  }
  if (spec.kind == 'diagnostics') return '包含设备型号、版本、可用空间、登录状态数量和近期错误类型';
  if (spec.key == 'rateLimit' && (value == null || value == '' || value == '0')) {
    return '不限速';
  }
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
  Widget destination(String group, Data config, [String? focus]) =>
      switch (group) {
        '账号与登录' => LoginPickerPage(
          api: widget.api,
          focusClear: focus == 'clearCookies',
        ),
        '使用帮助' => HelpPage(api: widget.api),
        '关于与反馈' => AboutPage(
          api: widget.api,
          version: config.text('appVersion', '2.0.0'),
          focusKey: focus,
        ),
        _ => SettingsGroupPage(api: widget.api, group: group, focusKey: focus),
      };

  Widget homeRow(BuildContext context, String group, Data config) =>
      ListItem.open(
        minTileHeight: 48,
        leading: GlyphIcon(switch (group) {
          '下载偏好' => AppGlyphs.cloudDownload,
          '存储与文件' => _folder,
          '字幕' => _captions,
          '外观与交互' => AppGlyphs.palette,
          '通知与后台' => _bell,
          '网络代理' => AppGlyphs.proxies,
          '账号与登录' => AppGlyphs.account,
          '隐私与备份' => AppGlyphs.lock,
          '下载引擎' => AppGlyphs.wrench,
          '使用帮助' => AppGlyphs.textShort,
          _ => AppGlyphs.info,
        }),
        title: Text(localizedLabel(context, group)),
        trailing: group == '关于与反馈'
            ? Row(
                mainAxisSize: MainAxisSize.min,
                spacing: 4,
                children: [
                  Text(
                    config.text('appVersion', '2.0.0'),
                    style: AppTextStyle.footnote
                        .of(context)
                        .copyWith(color: context.colorScheme.onSurfaceVariant),
                  ),
                  const GlyphIcon(AppGlyphs.chevronForward),
                ],
              )
            : null,
        widget: destination(group, config),
      );

  @override
  Widget build(BuildContext context) => ValueListenableBuilder<Data>(
    valueListenable: widget.api.settings,
    builder: (context, config, _) {
      final results = [
        if (query.isNotEmpty)
          for (final group in _sections.values.expand((groups) => groups))
            for (final spec in [
              ...settingGroups[group]!,
              ...?_extraSearch[group],
            ])
              if (matchesSetting(
                query,
                group,
                spec.title,
                keywords: _aliases[spec.key],
              ))
                ListItem.open(
                  title: Text(localizedLabel(context, spec.title)),
                  subtitle: Text(localizedLabel(context, group)),
                  widget: destination(group, config, spec.key),
                ),
        if (query.isNotEmpty)
          for (final topic in helpSections.values.expand((items) => items))
            if (matchesSetting(query, '使用帮助', topic.title, keywords: topic.english))
              ListItem.open(
                title: Text(context.tr(topic.title, topic.english)),
                subtitle: Text(localizedLabel(context, '使用帮助')),
                widget: HelpArticle(api: widget.api, topic: topic),
              ),
      ];
      return CommonScaffold(
        key: widget.scaffoldKey,
        title: context.tr('设置', 'Settings'),
        searchInBar: true,
        searchState: AppBarSearchState(
          onSearch: (v) => setState(() => query = v.trim()),
        ),
        body: _SettingsList(
          key: PageStorageKey(query.isEmpty ? 'settings' : 'settings-search'),
          children: [
            if (query.isEmpty)
              for (final section in _sections.entries)
                Column(
                  children: [
                    ListHeader(
                      title: localizedLabel(context, section.key),
                      padding: const EdgeInsets.symmetric(horizontal: 16),
                    ),
                    generateGroup([
                      for (final group in section.value)
                        homeRow(context, group, config),
                    ]),
                  ],
                )
            else if (results.isNotEmpty)
              generateSection(items: results)
            else
              Center(
                child: Text(context.tr('没有匹配的设置', 'No matching settings')),
              ),
          ],
        ),
      );
    },
  );
}

const _folder = Glyph([
  GlyphPolyline([
    GlyphVertex(3, 5, 1.5),
    GlyphVertex(10, 5, 1),
    GlyphVertex(12, 7, 1),
    GlyphVertex(21, 7, 1.5),
    GlyphVertex(21, 19, 1.5),
    GlyphVertex(3, 19, 1.5),
  ], closed: true),
  GlyphPolyline([
    GlyphVertex(3, 10),
    GlyphVertex(21, 10),
  ], role: GlyphRole.detail),
]);
const _captions = Glyph([
  GlyphBox(2.5, 5, 21.5, 19, 3),
  GlyphPolyline([GlyphVertex(6, 12), GlyphVertex(9, 12)]),
  GlyphPolyline([GlyphVertex(12, 12), GlyphVertex(18, 12)]),
  GlyphPolyline([GlyphVertex(6, 15), GlyphVertex(13, 15)]),
  GlyphPolyline([GlyphVertex(16, 15), GlyphVertex(18, 15)]),
]);
const _bell = Glyph([
  GlyphPolyline([GlyphVertex(12, 3), GlyphVertex(12, 4.5)]),
  GlyphPolyline([
    GlyphVertex(4, 17, 1),
    GlyphVertex(6, 14, 1),
    GlyphVertex(6.5, 4.5, 5.5),
    GlyphVertex(17.5, 4.5, 5.5),
    GlyphVertex(18, 14, 1),
    GlyphVertex(20, 17, 1),
  ], closed: true),
  GlyphPolyline([
    GlyphVertex(10, 20),
    GlyphVertex(12, 21, 2),
    GlyphVertex(14, 20),
  ]),
]);

const _extraSearch = {
  '外观与交互': [SettingSpec('resetColors', '恢复默认颜色', 'action')],
  '存储与文件': [
    SettingSpec('storageStats', '存储空间', 'action'),
    SettingSpec('exportPrivateDownloads', '迁移下载文件至公共目录', 'action'),
    SettingSpec('cleanTempFiles', '清理临时文件与缓存', 'action'),
  ],
};

const _aliases = {
  'wifiOnly': '流量 移动数据 网络限制 无线网络 wlan',
  'mobileDataWarnMb': '流量 移动数据 移动网络大文件提醒 mobile data',
  'maxConcurrent': '并发 线程 任务数量 parallel concurrency',
  'rateLimit': '带宽 bandwidth',
  'shareMode': '系统分享方式 直下 接收链接 快捷确认 自动解析 share',
  'romKeepAliveGuide': '防杀 省电 电池 自启动 battery',
  'persistentProgress': '常驻进度通知 persistent',
  'notifyOnComplete': '下载完成通知 失败 取消',
  'subtitleDownload': '自动下载字幕 外挂字幕 sidecar',
  'defaultFormat': 'mp3 mp4 flac webm mkv',
  'defaultContentType': '视频 音频 字幕 audio video',
  'appLanguage': '应用语言',
  'clearCookies': 'cookie 退出登录 sign out',
  'exportDiagnostics': '日志 反馈 logs',
  'appUpdate': '应用版本 更新通道 稳定版 测试版 version channel',
  'licenses': '许可证 免责声明 致谢 license disclaimer',
  'feedback': 'github 仓库 issues',
  'storageMode': '路径 文件夹 相册 目录 folder path',
  'cleanTempFiles': '释放空间 cache',
  'exportBackup': '历史 隐私与安全',
  'importBackup': '历史 数据迁移 migration',
  'dynamicColor': '使用系统动态取色',
  'pureBlack': '纯黑背景',
};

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
  late bool advancedExpanded = widget.focusKey == 'ytDlpArgs';
  bool revealed = false;
  Data? stats;
  Data? sibling;
  String? engineVersion;
  bool? batteryUnrestricted;

  Future<void> refreshStatus() async {
    if (widget.group == '下载引擎') {
      final version = await perform(context, () => widget.api.call<String>('engineVersion'));
      if (mounted) setState(() => engineVersion = version);
    } else if (widget.group == '通知与后台') {
      final data = await perform(context, () => widget.api.call<Object?>('romKeepAliveGuide'));
      final unrestricted = dataOf(data)['ignoringBatteryOptimizations'];
      if (mounted && unrestricted is bool) {
        setState(() => batteryUnrestricted = unrestricted);
      }
    }
  }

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
    if (exportFiles && stats != null && stats!.number('privateCount') == 0) {
      showAppNotice(
        context,
        context.tr('应用目录中没有需要迁移的文件', 'No files in the app folder to move'),
        glyph: AppGlyphs.info,
      );
      return;
    }
    final accepted = await confirm(
      context,
      exportFiles
          ? context.tr('迁移下载文件？', 'Move downloads?')
          : context.tr('清理临时文件与缓存？', 'Clear temporary files and cache?'),
      exportFiles
          ? context.tr(
              '将应用目录中的媒体移到公共目录。同名文件会自动重命名，迁移成功后删除应用内副本。',
              'Move media from the app folder to public storage. Conflicting names will be renamed automatically. App copies are deleted after a successful move.',
            )
          : context.tr(
              '清除缩略图和已移出队列的临时文件。下载中和已暂停的任务会保留。',
              'Clear thumbnails and temporary files for tasks removed from the queue. Active and paused downloads will be kept.',
            ),
      accept: exportFiles
          ? context.tr('迁移', 'Move')
          : context.tr('清理', 'Clear'),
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
          ? context.tr(
              '已迁移 ${data.number('count')} 个文件，共 $size'
                  '${retained > 0 ? '，另有 $retained 个副本未能删除' : ''}',
              'Moved ${counted(data.number('count'), 'file')} ($size)'
                  '${retained > 0 ? ' · Could not delete $retained original copies' : ''}',
            )
          : context.tr('已释放 $size', 'Freed $size');
      if (!exportFiles) widget.api.clearThumbnailCache();
      showAppNotice(context, message);
    }
    await refreshStorage();
  }

  List<Widget> storageSections(Data config) {
    final spec = settingGroups['存储与文件']!.first;
    final selected = config.text('storageMode', 'public');
    final scheme = context.colorScheme;
    final data = stats;
    final free = data?.number('freeBytes') ?? 0;
    final total = data?.number('totalBytes') ?? 0;
    final usedRatio = total > 0 ? (1 - free / total).clamp(0.0, 1.0) : 0.0;
    return [
      KeyedSubtree(
        key: widget.focusKey == 'storageMode' ? target : null,
        child: generateSection(
          title: localizedLabel(context, '保存位置'),
          items: [
            for (final choice in spec.choices)
              ListItem(
                title: Text(localizedLabel(context, choice.$2)),
                subtitle: Text(
                  storageHint(context, config, choice.$1 as String),
                  maxLines: 4,
                  overflow: TextOverflow.ellipsis,
                ),
                trailing: selected == choice.$1
                    ? GlyphIcon(AppGlyphs.check, color: scheme.primary)
                    : null,
                onTap: () => perform(context, () async {
                  if (choice.$1 == 'custom') {
                    await widget.api.call<Object?>('pickCustomDirectory');
                  } else {
                    await widget.api.setSetting(spec.key, choice.$1);
                  }
                }),
              ),
          ],
        ),
      ),
      generateSection(
        title: context.tr('文件管理', 'File management'),
        items: [
          for (final item in settingGroups['存储与文件']!.skip(1))
            if (item.key != 'defaultDirectory' ||
                selected == 'private' ||
                item.key == widget.focusKey)
              _SettingRow(
                key: item.key == widget.focusKey ? target : null,
                api: widget.api,
                spec: item,
                config: config,
              ),
        ],
      ),
      SurfaceCard(
        key: widget.focusKey == 'storageStats' ? target : null,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(
              context.tr('存储空间', 'Storage'),
              style: AppTextStyle.headline.of(context),
            ),
            const SizedBox(height: 10),
            if (data == null || working) const AppProgressBar(),
            if (data != null && total > 0) ...[
              Text(
                context.tr(
                  '可用 ${bytes(free)} / 共 ${bytes(total)}',
                  '${bytes(free)} free of ${bytes(total)}',
                ),
                style: AppTextStyle.footnote
                    .of(context)
                    .copyWith(color: scheme.onSurfaceVariant),
              ),
              const SizedBox(height: 8),
              AppProgressBar(value: usedRatio),
              const SizedBox(height: 12),
              Text(
                context.tr(
                  '应用目录 · ${data.number('privateCount')} 个文件 · ${bytes(data.number('privateBytes'))}',
                  'App folder · ${counted(data.number('privateCount'), 'file')} · ${bytes(data.number('privateBytes'))}',
                ),
                style: AppTextStyle.footnote
                    .of(context)
                    .copyWith(color: scheme.onSurfaceVariant),
              ),
              const SizedBox(height: 4),
              Text(
                context.tr(
                  '临时文件与缓存 · ${bytes(data.number('tempBytes'))}',
                  'Temporary files and cache · ${bytes(data.number('tempBytes'))}',
                ),
                style: AppTextStyle.footnote
                    .of(context)
                    .copyWith(color: scheme.onSurfaceVariant),
              ),
            ] else if (data != null)
              Align(
                alignment: AlignmentDirectional.centerStart,
                child: AppActionChip(
                  label: context.tr('重新读取空间信息', 'Refresh storage info'),
                  glyph: AppGlyphs.refresh,
                  onPressed: refreshStorage,
                ),
              ),
          ],
        ),
      ),
      generateSection(
        items: [
          ListItem(
            key: widget.focusKey == 'exportPrivateDownloads' ? target : null,
            leading: const GlyphIcon(AppGlyphs.export),
            title: Text(
              context.tr('迁移下载文件至公共目录', 'Move downloads to public storage'),
            ),
            trailing: const GlyphIcon(AppGlyphs.chevronForward),
            onTap: working ? null : () => manageStorage(true),
          ),
          ListItem(
            key: widget.focusKey == 'cleanTempFiles' ? target : null,
            leading: const GlyphIcon(AppGlyphs.delete),
            title: Text(
              context.tr('清理临时文件与缓存', 'Clear temporary files and cache'),
            ),
            trailing: const GlyphIcon(AppGlyphs.chevronForward),
            onTap: working ? null : () => manageStorage(false),
          ),
        ],
      ),
    ];
  }

  @override
  void initState() {
    super.initState();
    refreshStatus();
    if (widget.group == '存储与文件') refreshStorage();
    if (widget.group == '隐私与备份') {
      inspectSibling(widget.api).then((info) {
        if (mounted && info != null) setState(() => sibling = info);
      });
    }
  }

  List<Widget> sections(BuildContext context, Data config) {
    final groups = <String?, List<Widget>>{};
    String? heading;
    for (final spec in settingGroups[widget.group]!) {
      heading = spec.section ?? heading;
      final items = groups.putIfAbsent(heading, () => []);
      if (spec.key == 'importBackup' && sibling != null) continue;
      if (['proxyUrl', 'proxyType'].contains(spec.key) &&
          !config.flag('proxyEnabled') &&
          spec.key != widget.focusKey) {
        continue;
      }
      if (spec.kind == 'permission') {
        items.add(NotificationAccess(
          key: widget.focusKey == spec.key ? target : null,
          api: widget.api,
        ));
        continue;
      }
      if (spec.kind == 'engine') {
        final version = engineVersion;
        items.add(ListItem(
          key: widget.focusKey == spec.key ? target : null,
          title: Text(localizedLabel(context, spec.title)),
          subtitle: Text(version == null || version == '未知' || version.isEmpty
              ? localizedLabel(context, '查看版本、检查更新')
              : context.tr('当前版本 $version', 'Current version $version')),
          trailing: const GlyphIcon(AppGlyphs.chevronForward),
          onTap: () async {
            await checkEngineUpdate(context, widget.api);
            if (mounted) await refreshStatus();
          },
        ));
        continue;
      }
      if (spec.kind == 'guide') {
        items.add(ListItem.open(
          key: widget.focusKey == spec.key ? target : null,
          title: Text(localizedLabel(context, spec.title)),
          subtitle: Text(switch (batteryUnrestricted) {
            true => context.tr('已不受电池优化限制', 'Battery optimization is off for this app'),
            false => context.tr('可能受系统省电限制', 'Battery saver may restrict this app'),
            null => context.tr('查看电池优化状态和本机后台设置步骤', 'Check battery optimization and background settings for this device'),
          }),
          widget: _KeepAlivePage(api: widget.api),
          onChanged: (_) {
            if (mounted) refreshStatus();
          },
        ));
        continue;
      }
      if (spec.key == 'ytDlpArgs') {
        items.add(
          Semantics(
            expanded: advancedExpanded,
            child: ListItem(
              title: Text(context.tr('高级参数', 'Advanced arguments')),
              trailing: AnimatedRotation(
                turns: advancedExpanded ? .25 : 0,
                duration: context.motionDuration(
                  const Duration(milliseconds: 180),
                ),
                child: const GlyphIcon(AppGlyphs.chevronForward),
              ),
              onTap: () => setState(() => advancedExpanded = !advancedExpanded),
            ),
          ),
        );
        if (!advancedExpanded) continue;
      }
      items.add(
        _SettingRow(
          key: spec.key == widget.focusKey ? target : null,
          api: widget.api,
          spec: spec,
          config: config,
        ),
      );
    }
    return [
      for (final group in groups.entries)
        generateSection(
          title: group.key == null ? null : localizedLabel(context, group.key!),
          items: group.value,
          footer: switch (group.key ?? widget.group) {
            '默认下载选项' => context.tr(
              '抖音高清优先最高可达 4K（通常需先在「账号与登录」中登录抖音）。极速优先通常最高 720p，可在新建任务时单次切换高清解析。图集与实况图不受影响。',
              'Douyin HD mode supports up to 4K (usually requires signing in under Accounts & Sign-in). Fast mode usually tops out at 720p, with per-video HD retry. Galleries and Live Photos are unaffected.',
            ),
            '备份与恢复' => backupNoticeFor(context),
            '隐私' => context.tr(
              '关闭历史记录仅影响新任务，已有记录与文件会保留。',
              'Turning history off keeps existing records and files.',
            ),
            '网络代理' => context.tr(
              '国内站点和相关 CDN 按现有规则直连。',
              'Chinese sites and their CDNs connect directly under the current rules.',
            ),
            '字幕' => context.tr(
              '选择「视频＋字幕」时生效。不嵌入时，字幕将单独保存。',
              'Applies to Video + subtitles. Without embedding, subtitles are saved separately.',
            ),
            _ => null,
          },
        ),
      if (widget.group == '字幕')
        generateSection(
          items: [
            ListItem.open(
              title: Text(localizedLabel(context, '默认下载内容')),
              subtitle: Text(
                localizedLabel(
                  context,
                  settingValue(settingGroups['下载偏好']!.first, config),
                ),
              ),
              widget: SettingsGroupPage(
                api: widget.api,
                group: '下载偏好',
                focusKey: 'defaultContentType',
              ),
            ),
          ],
        ),
    ];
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
              title: localizedLabel(context, widget.group),
              body: _SettingsList(
                children: [
                  if (sibling case final info?)
                    PackageMigrationCard(
                      key: widget.focusKey == 'importBackup' ? target : null,
                      api: widget.api,
                      info: info,
                      actionLabel: localizedLabel(context, '从备份恢复'),
                    ),
                  ...(widget.group == '存储与文件'
                      ? storageSections(config)
                      : sections(context, config)),
                ],
              ),
            );
          },
        );
}

// Search targets must exist on the first frame, even when below the viewport.
class _SettingsList extends StatelessWidget {
  const _SettingsList({super.key, required this.children});
  final List<Widget> children;
  @override
  Widget build(BuildContext context) => AppList(
    children: [
      Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        spacing: 10,
        children: children,
      ),
    ],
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
    if (spec.kind == 'backup') {
      if (spec.key == 'importBackup') return restoreBackup(context, api);
      final result = await perform(context, () => api.call<Object?>(spec.key));
      if (!context.mounted || result == null) return;
      final data = dataOf(result);
      final message = context.tr(
        '已导出设置与 ${data.number('historyCount')} 条历史记录',
        'Exported settings and history (${data.number('historyCount')})',
      );
      showAppNotice(context, message);
    } else if (spec.kind == 'diagnostics') {
      final copied = await perform(
        context,
        () => api.call<bool>('exportDiagnostics'),
      );
      if (context.mounted && copied == true) {
        showAppNotice(
          context,
          context.tr(
            '脱敏诊断信息已复制到剪贴板',
            'Redacted diagnostics copied to clipboard',
          ),
        );
      }
    } else {
      final value = await showFormSheet<String>(
        context: context,
        builder: (_) => EditValueSheet(
          title: localizedLabel(context, spec.title),
          value: config.text(spec.key),
          hint: localizedLabel(context, spec.hint),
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
    final title = Text(localizedLabel(context, spec.title));
    final audio = isAudioContent(config.text('defaultContentType'));
    final reason = switch (spec.key) {
      'mobileDataWarnMb' when config.flag('wifiOnly') => context.tr(
        '仅 Wi-Fi 下载开启时不提醒',
        'Disabled while Wi-Fi only is on',
      ),
      'defaultQuality' when audio => context.tr(
        '仅下载视频时生效',
        'Applies to videos only',
      ),
      'defaultDirectory' when config.text('storageMode') != 'private' =>
        context.tr('请选择应用专属目录后设置', 'Choose App folder to edit this path'),
      'subtitleDownload' when !config.flag('subtitleEmbed', true) => context.tr(
        '未嵌入时始终单独保存',
        'Always saved separately without embedding',
      ),
      _ => null,
    };
    if (reason != null) {
      return Semantics(
        enabled: false,
        child: Opacity(
          opacity: .6,
          child: ListItem(
            title: title,
            subtitle: Text(reason),
            color: context.colorScheme.onSurfaceVariant,
            trailing: spec.kind == 'choice'
                ? Text(localizedLabel(context, settingValue(spec, config)))
                : null,
          ),
        ),
      );
    }
    if (spec.kind == 'bool') {
      final hint = switch (spec.key) {
        'clipboardAutoDetect' => context.tr(
          '打开新建下载面板时读取剪贴板中的链接',
          'Read links from the clipboard when opening a new task',
        ),
        'persistentProgress' => context.tr(
          '关闭后仍保留后台下载通知，隐藏文件名、进度和速度',
          'When off, the background notification omits filenames, progress and speed',
        ),
        'notifyOnComplete' => context.tr(
          '下载完成、失败或取消时通知',
          'Notify on completion, failure or cancellation',
        ),
        'wifiOnly' => context.tr(
          '断开 Wi-Fi 时暂停下载，计费 Wi-Fi 也可下载',
          'Pause off Wi-Fi. Metered Wi-Fi is allowed.',
        ),
        _ => null,
      };
      return ListItem.toggle(
        title: title,
        subtitle: hint == null ? null : Text(hint),
        value: spec.enabled(config),
        onChanged: (v) => perform(context, () => api.setSetting(spec.key, v)),
      );
    }
    if (spec.kind == 'choice') {
      final value = settingSelection(spec, config);
      final choices = <(Object, String)>[
        if (spec.key == 'defaultFormat')
          ...(audio ? audioFormats : videoFormats)
        else
          ...spec.choices,
        if (spec.key == 'mobileDataWarnMb' &&
            value is int &&
            value > 0 &&
            !spec.choices.any((c) => c.$1 == value))
          (value, '$value MB'),
      ];
      final index = choices.indexWhere(
        (c) => c.$1.toString() == value?.toString(),
      );
      final selected = choices[index < 0 ? 0 : index];
      return ListItem<Object>.options(
        title: title,
        value: selected.$1,
        options: choices.map((c) => c.$1).toList(),
        textBuilder: (v) =>
            localizedLabel(context, choices.firstWhere((c) => c.$1 == v).$2),
        onChanged: (v) => perform(context, () => api.setSetting(spec.key, v)),
      );
    }
    return ListItem(
      title: Text(localizedLabel(context, spec.title)),
      subtitle: Text(
        config.text(spec.key).isNotEmpty &&
                const ['input', 'multiline', 'number'].contains(spec.kind) &&
                spec.key != 'rateLimit'
            ? config.text(spec.key)
            : localizedLabel(context, settingValue(spec, config)),
        maxLines: 1,
        overflow: TextOverflow.ellipsis,
      ),
      trailing: const GlyphIcon(AppGlyphs.chevronForward),
      onTap: () => open(context),
    );
  }
}

class _KeepAlivePage extends StatefulWidget {
  const _KeepAlivePage({required this.api});
  final NativeApi api;

  @override
  State<_KeepAlivePage> createState() => _KeepAlivePageState();
}

class _KeepAlivePageState extends State<_KeepAlivePage> with WidgetsBindingObserver {
  Data? guide;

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
    if (state == AppLifecycleState.resumed) refresh();
  }

  Future<void> refresh() async {
    final result = await perform(
      context,
      () => widget.api.call<Object?>('romKeepAliveGuide'),
    );
    if (mounted) setState(() => guide = dataOf(result));
  }

  void open(String target) {
    perform(context, () => widget.api.call<Object?>('openAppSettings', {
      'target': target,
    }));
  }

  @override
  Widget build(BuildContext context) {
    final data = guide;
    final guideText = backgroundGuideFor(context, data ?? const {});
    return CommonScaffold(
      title: localizedLabel(context, '后台运行设置'),
      body: AppList(
        children: [
          if (data == null)
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 8),
              child: AppProgressBar(),
            )
          else if (data.isEmpty)
            TextButton(onPressed: refresh, child: Text(context.tr('重新读取后台设置', 'Refresh background settings')))
          else ...[
            SurfaceCard(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Text(guideText.title, style: AppTextStyle.headline.of(context)),
                  const SizedBox(height: 8),
                  Text(data.flag('ignoringBatteryOptimizations')
                      ? context.tr('已不受电池优化限制', 'Battery optimization is off for this app')
                      : context.tr('可能受系统省电限制', 'Battery saver may restrict this app')),
                  const SizedBox(height: 16),
                  FilledButton(
                    onPressed: () => open('battery'),
                    child: Text(context.tr('打开电池设置', 'Open battery settings')),
                  ),
                  const SizedBox(height: 10),
                  OutlinedButton(
                    onPressed: () => open('details'),
                    child: Text(context.tr('打开应用详情', 'Open app info')),
                  ),
                ],
              ),
            ),
            SurfaceCard(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  for (final (index, step) in guideText.steps.indexed)
                    Padding(
                      padding: const EdgeInsets.only(bottom: 12),
                      child: Row(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text('${index + 1}.  '),
                          Expanded(child: Text(step)),
                        ],
                      ),
                    ),
                  Text(guideText.note, style: AppTextStyle.footnote.of(context)),
                ],
              ),
            ),
          ],
        ],
      ),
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
        context.tr(
          'yt-dlp ${version ?? "内置版本"}',
          'yt-dlp ${version ?? "bundled version"}',
        ),
        context.tr(
          '检查并安装可用的引擎更新。',
          'Check for and install an available engine update.',
        ),
        accept: context.tr('检查更新', 'Check for updates'),
      ) &&
      context.mounted) {
    final result = await perform(
      context,
      () => api.call<String>('updateEngine'),
    );
    if (context.mounted && result != null) {
      showAppNotice(
        context,
        result == '已是最新版本'
            ? context.tr(result, 'Already up to date')
            : context.tr('已更新到 yt-dlp $result', 'Updated to yt-dlp $result'),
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
          () => error = context.tr(
            '请输入 ${widget.minNumber}–${widget.maxNumber} 之间的整数',
            'Enter a whole number from ${widget.minNumber} to ${widget.maxNumber}',
          ),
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
      tooltip: context.tr('保存', 'Save'),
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

const _repository = 'https://github.com/Su457/Su-Downloader';

Widget _projectLink(
  BuildContext context,
  NativeApi api,
  String label,
  String url,
) {
  return TextButton(
    onPressed: () => perform(
      context,
      () => api.call<Object?>('openExternalUrl', {'url': url}),
    ),
    child: Text(label),
  );
}

class _AppUpdateCard extends StatelessWidget {
  const _AppUpdateCard({required this.api, required this.version});

  final NativeApi api;
  final String version;

  Future<void> _install(BuildContext context) async {
    final result = await perform(
      context,
      () => api.call<String>('installAppUpdate'),
    );
    if (result == 'needs_permission' && context.mounted) {
      showAppNotice(
        context,
        context.tr(
          '请允许安装此来源的应用，返回后再次点按“安装更新”',
          'Allow installation from this source, then return and tap Install update again.',
        ),
        glyph: AppGlyphs.info,
      );
    }
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: Listenable.merge([api.settings, api.appUpdate]),
    builder: (context, _) {
      final channel = api.settings.value.text('updateChannel', 'stable');
      final update = api.appUpdate.value;
      final status = update.text('channel', channel) == channel
          ? update.text('status', 'idle')
          : 'idle';
      final busy = status == 'checking' || status == 'downloading';
      final size = update.number('assetSize');
      final notes = update.text('releaseNotes').trim();
      final scheme = context.colorScheme;

      void check() => perform(
        context,
        () => api.call<Object?>('checkAppUpdate', {'channel': channel}),
      );

      return SurfaceCard(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(context.tr('应用更新', 'App updates'), style: AppTextStyle.headline.of(context)),
            const SizedBox(height: 4),
            Text('Su Downloader $version'),
            const SizedBox(height: 12),
            IgnorePointer(
              ignoring: busy,
              child: ScrollingSegments<String>(
                segments: [('stable', context.tr('稳定版', 'Stable')), ('prerelease', context.tr('测试版', 'Beta'))],
                value: channel,
                onChanged: (value) => perform(
                  context,
                  () => api.setSetting('updateChannel', value),
                ),
              ),
            ),
            const SizedBox(height: 12),
            if (status == 'available') ...[
              Wrap(
                spacing: 10,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  DecoratedBox(
                    decoration: BoxDecoration(
                      color: scheme.primaryContainer,
                      borderRadius: BorderRadius.circular(12),
                    ),
                    child: Padding(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 10,
                        vertical: 4,
                      ),
                      child: Text(
                        context.tr(
                          '新版本 ${update.text('latestVersion')}',
                          'New version ${update.text('latestVersion')}',
                        ),
                        style: TextStyle(color: scheme.onPrimaryContainer),
                      ),
                    ),
                  ),
                  if (size > 0) Text('APK · ${bytes(size)}'),
                ],
              ),
              if (notes.isNotEmpty) ...[
                const SizedBox(height: 8),
                Text(notes, maxLines: 5, overflow: TextOverflow.ellipsis),
              ],
              const SizedBox(height: 12),
              FilledButton(
                onPressed: () => perform(
                  context,
                  () => api.call<Object?>('downloadAppUpdate'),
                ),
                child: Text(context.tr('下载更新', 'Download update')),
              ),
            ] else if (status == 'downloading') ...[
              AppProgressBar(
                value: size > 0
                    ? update.number('progress').clamp(0, 100) / 100
                    : null,
              ),
              const SizedBox(height: 8),
              Text(
                context.tr(
                  '${bytes(update.number('downloadedBytes'))} / ${size > 0 ? bytes(size) : '未知大小'}',
                  '${bytes(update.number('downloadedBytes'))} / ${size > 0 ? bytes(size) : 'Unknown size'}',
                ),
                textAlign: TextAlign.center,
              ),
              const SizedBox(height: 4),
              TextButton(
                onPressed: () => perform(
                  context,
                  () => api.call<Object?>('cancelAppUpdate'),
                ),
                child: Text(context.tr('取消', 'Cancel')),
              ),
            ] else if (status == 'ready') ...[
              Text(context.tr('安装包已校验通过', 'Installer verified')),
              const SizedBox(height: 8),
              FilledButton(
                onPressed: () => _install(context),
                child: Text(context.tr('安装更新', 'Install update')),
              ),
            ] else if (status == 'error') ...[
              Text(
                update.text('error', context.tr('检查更新失败，请稍后重试', 'Update check failed. Try again later.')),
                style: TextStyle(color: scheme.error),
              ),
              const SizedBox(height: 8),
              FilledButton(onPressed: check, child: Text(context.tr('重试', 'Retry'))),
            ] else ...[
              if (status == 'upToDate') ...[
                Text(context.tr('当前已是最新版本', 'You’re up to date')),
                const SizedBox(height: 8),
              ],
              FilledButton(
                onPressed: busy ? null : check,
                child: Text(busy ? context.tr('正在检查…', 'Checking…') : context.tr('检查应用更新', 'Check app updates')),
              ),
            ],
            if (status == 'available' || status == 'ready' || status == 'error') ...[
              const SizedBox(height: 6),
              Wrap(
                alignment: WrapAlignment.center,
                spacing: 8,
                children: [
                  if (status != 'error')
                    TextButton(onPressed: check, child: Text(context.tr('检查应用更新', 'Check app updates'))),
                  _projectLink(
                    context,
                    api,
                    context.tr('查看发布页', 'View release'),
                    update.text('releaseUrl', '$_repository/releases'),
                  ),
                ],
              ),
            ],
          ],
        ),
      );
    },
  );
}

class AboutPage extends StatefulWidget {
  const AboutPage({super.key, this.api, this.version = '2.0.0', this.focusKey});
  final String? focusKey;
  final NativeApi? api;
  final String version;
  @override
  State<AboutPage> createState() => _AboutPageState();
}

class _AboutPageState extends State<AboutPage> {
  final target = GlobalKey();
  @override
  void initState() {
    super.initState();
    if (widget.focusKey != null) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        final context = target.currentContext;
        if (context != null) Scrollable.ensureVisible(context, alignment: .2);
      });
    }
  }

  @override
  Widget build(BuildContext context) => CommonScaffold(
    title: localizedLabel(context, '关于与反馈'),
    body: _SettingsList(
      children: [
        if (widget.api case final native?) ...[
          _AppUpdateCard(api: native, version: widget.version),
          ListHeader(title: context.tr('帮助与反馈', 'Help & feedback')),
          KeyedSubtree(
            key: widget.focusKey == 'feedback' ? target : null,
            child: Wrap(
              spacing: 8,
              children: [
                _projectLink(
                  context,
                  native,
                  localizedLabel(context, '问题反馈'),
                  '$_repository/issues',
                ),
                _projectLink(
                  context,
                  native,
                  context.tr('GitHub 仓库', 'GitHub repository'),
                  _repository,
                ),
              ],
            ),
          ),
          generateGroup([
            _SettingRow(
              key: widget.focusKey == 'exportDiagnostics' ? target : null,
              api: native,
              spec: settingGroups['关于与反馈']!.firstWhere(
                (s) => s.key == 'exportDiagnostics',
              ),
              config: native.settings.value,
            ),
          ]),
        ] else
          SurfaceCard(child: Text('Su Downloader ${widget.version}')),
        ListHeader(
          key: widget.focusKey == 'licenses' ? target : null,
          title: localizedLabel(context, '开源与声明'),
        ),
        SurfaceCard(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                context.tr('免责声明', 'Disclaimer'),
                style: AppTextStyle.headline.of(context),
              ),
              const SizedBox(height: 8),
              SelectableText(
                context.tr(
                  '1. 本应用为开源的本地媒体下载管理工具，仅用于技术学习与个人合法内容管理，与任何第三方平台均无隶属或合作关系。\n'
                      '2. 请仅下载您拥有版权、获得合法授权或平台允许保存的内容，切勿用于侵权、绕过 DRM/付费限制或违反平台条款与当地法律的用途。\n'
                      '3. 凭据与下载记录保存在本机。解析和下载时，可能向目标站点发送该站点的 Cookie，并访问第三方服务。\n'
                      '4. 本应用按“现状”提供，不附带任何担保；使用本应用产生的后果与责任由使用者自行承担。',
                  '1. Su Downloader is an open-source tool for managing local media downloads. It is intended for technical learning and lawful personal use. It is independent of third-party platforms.\n'
                      '2. Only download content you own, have permission to download or are allowed to save by the platform. Do not infringe copyright, bypass DRM or paywalls, or violate platform terms or local laws.\n'
                      '3. Credentials and history are stored locally. Requests may send site cookies to the relevant site and contact third-party services.\n'
                      '4. This app is provided as is, without warranty. You are responsible for your use of the app and its consequences.',
                ),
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
              SelectableText(
                context.tr(
                  '通用界面组件来自 FlClash v0.9.2\n7fd417fb9a9a277c6a9339a8ac87f907df7c25f7\nhttps://github.com/chen08209/FlClash\n版权所有归上游贡献者；Su Downloader 于 2026-10-26 提取并适配。',
                  'Shared interface components from FlClash v0.9.2\n7fd417fb9a9a277c6a9339a8ac87f907df7c25f7\nhttps://github.com/chen08209/FlClash\nCopyright belongs to the upstream contributors. Extracted and adapted by Su Downloader on 2026-10-26.',
                ),
              ),
              const SizedBox(height: 12),
              Text(
                context.tr(
                  '本安卓改版按 GPL-3.0 提供。对应源码与构建脚本：',
                  'This Android adaptation is licensed under GPL-3.0. Source code and build scripts are available at',
                ),
              ),
              const SelectableText('https://github.com/Su457/Su-Downloader'),
              const SizedBox(height: 10),
              AppActionChip(
                label: context.tr('查看开源许可证', 'View open-source licenses'),
                onPressed: () => showLicensePage(
                  context: context,
                  applicationName: 'Su Downloader',
                  applicationVersion: widget.version,
                ),
              ),
              const SizedBox(height: 12),
              Text(
                context.tr('开源致谢', 'Open-source credits'),
                style: AppTextStyle.headline.of(context),
              ),
              const SizedBox(height: 8),
              Text(
                context.tr(
                  '下载与封装 · yt-dlp、FFmpeg、youtubedl-android\n'
                      '媒体处理 · AndroidX Media3、video-to-live-photo\n'
                      '界面与配色 · FlClash、dynamic_color',
                  'Downloads and muxing · yt-dlp, FFmpeg, youtubedl-android\n'
                      'Media processing · AndroidX Media3, video-to-live-photo\n'
                      'Interface and colors · FlClash, dynamic_color',
                ),
              ),
            ],
          ),
        ),
      ],
    ),
  );
}
