import 'package:flutter/widgets.dart';

import 'media_options.dart';
import 'native_api.dart';

Locale resolveAppLocale(Data settings, Locale platformLocale) {
  // Snapshots from older hosts omitted the preference and always used Chinese.
  final pref = settings.text('appLanguage', 'zh');
  return switch (pref) {
    'zh' => const Locale('zh'),
    'en' => const Locale('en'),
    'system' => platformLocale.languageCode.toLowerCase() == 'zh'
        ? const Locale('zh')
        : const Locale('en'),
    _ => const Locale('zh'),
  };
}

bool isEnglish(BuildContext context) =>
    Localizations.localeOf(context).languageCode == 'en';

extension AppL10n on BuildContext {
  bool get isEn => isEnglish(this);
  String tr(String zh, String en) => isEn ? en : zh;
}

const _statuses = {
  'queued': ('等待中', 'Queued'),
  'starting': ('准备中', 'Starting'),
  'downloading': ('下载中', 'Downloading'),
  'paused': ('已暂停', 'Paused'),
  'processing': ('处理中', 'Processing'),
  'cancelling': ('正在取消', 'Cancelling'),
  'cancelled': ('已取消', 'Cancelled'),
  'completed': ('已完成', 'Completed'),
  'failed': ('失败', 'Failed'),
};

String statusLabel(String status) => _statuses[status]?.$1 ?? status;

String statusLabelFor(BuildContext context, String status) =>
    context.isEn ? _statuses[status]?.$2 ?? status : statusLabel(status);

String siteLabel(BuildContext context, String site) => switch (site) {
  '抖音' => context.tr(site, 'Douyin'),
  '小红书' => context.tr(site, 'Xiaohongshu'),
  '哔哩哔哩' => context.tr(site, 'Bilibili'),
  _ => site,
};

// The existing bridge includes formatted sizes, speeds and times in detail.
// Keep those values and the original technical error in the details sheet.
String taskDetailFor(BuildContext context, Data task) {
  if (task.flag('pausedBySystem') && task.text('status') == 'paused') {
    return context.tr('系统限制了后台下载，点继续恢复任务。', 'Background download paused by the system. Tap resume to continue.');
  }
  final detail = task.text('detail', task.text('error'));
  if (!context.isEn) return detail;
  final status = task.text('status');
  if (status == 'failed') {
    final kind = dataOf(task['diagnosis']).text('kind');
    if (kind == 'partial') return 'Some items failed to download';
    if (kind.isNotEmpty && kind != 'unknown') {
      return parseDiagnosisFor(context, kind).$1;
    }
    return detail == '下载失败' ? 'Download failed' : detail;
  }
  if (status == 'processing') {
    return detail.contains('保存文件') ? 'Saving files…' : 'Processing media…';
  }
  return switch (detail) {
    '等待空闲下载槽位' => 'Waiting for a download slot',
    '正在准备下载…' => 'Preparing download…',
    '正在停止并释放文件…' => 'Stopping and closing files…',
    '无网络连接，等待恢复' => 'Waiting for a connection',
    '等待 Wi-Fi 连接' => 'Waiting for Wi-Fi',
    '网络已恢复，点击继续下载' => 'Back online. Tap to resume.',
    _ => detail
        .replaceFirst('任务已取消 · 已下载 ', 'Cancelled · Downloaded ')
        .replaceFirst('已暂停 · ', 'Paused · ')
        .replaceFirst('下载完成 · ', 'Completed · ')
        .replaceFirst('文件大小 ', 'File size ')
        .replaceFirst(' 个文件', ' files')
        .replaceFirst(' 项失败', ' failed')
        .replaceFirst(' 项 ', ' items ')
        .replaceFirst('剩余 ', 'Time left '),
  };
}

String taskActionLabel(BuildContext context, String action) => switch (action) {
  'pause' => context.tr('暂停', 'Pause'),
  'resume' => context.tr('继续', 'Resume'),
  'retry' => context.tr('重新下载', 'Download again'),
  'retryFailedItems' => context.tr('仅重试失败项', 'Retry failed items'),
  'reparse' => context.tr('重新解析', 'Parse again'),
  'cancel' => context.tr('取消任务', 'Cancel download'),
  'open' => context.tr('播放 / 打开', 'Play / Open'),
  'share' => context.tr('分享', 'Share'),
  'saveToGallery' => context.tr('存入相册', 'Save to gallery'),
  'folder' => context.tr('打开所在文件夹', 'Open containing folder'),
  'remove' => context.tr('从队列移除', 'Remove from queue'),
  _ => action,
};

String counted(int count, String noun) => '$count $noun${count == 1 ? '' : 's'}';

String mediaSummaryFor(BuildContext context, Data info) {
  if (!context.isEn) return mediaSummary(info);
  final parts = [
    for (final (key, noun) in const [
      ('imageCount', 'image'),
      ('videoCount', 'video'),
      ('motionCount', 'Live Photo'),
      ('gifCount', 'GIF'),
    ])
      if (info.number(key) > 0) counted(info.number(key), noun),
  ];
  if (parts.isNotEmpty) return parts.join(' · ');
  return info.text('mediaKind') == 'ANIMATED_GIF' ? 'Animated GIF' : 'Video';
}

String downloadLabelFor(BuildContext context, Data info, String selection) {
  if (!context.isEn) return downloadLabel(info, selection);
  final images = info.number('imageCount');
  final videos = info.number('videoCount');
  final gifs = twitterGifs(info);
  final motion = info.number('motionCount');
  return switch (selection) {
    'SMART' => info.text('mediaKind') == 'LIVE_PHOTO'
        ? 'Download ${counted(motion, 'Live Photo')}'
        : 'Smart download ($images)',
    'STATIC_ONLY' => 'Download ${counted(images, 'image')}',
    'GIF_ONLY' => 'Download ${counted(gifs, 'GIF')}',
    'MOTION_ONLY' => 'Download ${counted(videos > 0 ? videos : motion, 'video')}',
    _ => 'Download all (${images + videos + gifs})',
  };
}

const languageChoices = [
  ('system', '跟随系统'),
  ('zh', '简体中文'),
  ('en', 'English'),
];

// Keep section, group and choice keys stable for routing and bridge calls.
const _englishLabels = {
  '下载': 'Downloads',
  '通用': 'General',
  '账号与登录': 'Accounts & Sign-in',
  '关于与反馈': 'About & Feedback',
  '系统通知权限': 'System notification permission',
  '使用帮助': 'Help',
  '站点登录与 Cookie': 'Site sign-in and cookies',
  '默认下载选项': 'Download defaults',
  '下载任务': 'Download tasks',
  '网络与流量': 'Network & data',
  '分享下载': 'Shared links',
  '通知': 'Notifications',
  '后台运行': 'Background activity',
  '隐私': 'Privacy',
  '备份与恢复': 'Backup & restore',
  '高级设置': 'Advanced settings',
  '不限速': 'Unlimited',
  '存储空间': 'Storage space',
  '迁移下载文件至公共目录': 'Move downloads to public storage',
  '清理临时文件与缓存': 'Clear temporary files and cache',
  '应用更新': 'App updates',
  '问题反馈': 'Report an issue',
  '开源与声明': 'Open source & notices',
  '网络与账号': 'Network & Account',
  '数据与维护': 'Data & Maintenance',
  '关于': 'About',
  '外观与交互': 'Appearance & Interaction',
  '下载偏好': 'Download preferences',
  '存储与文件': 'Storage & Files',
  '字幕': 'Subtitles',
  '网络代理': 'Network proxy',
  '通知与后台': 'Notifications & Background',
  '下载引擎': 'Download engine',
  '隐私与备份': 'Privacy & Backup',
  '语言': 'Language',
  '主题模式': 'Theme mode',
  '跟随系统': 'Follow system',
  '浅色': 'Light',
  '深色': 'Dark',
  '主题颜色': 'Theme color',
  '使用系统动态取色': 'Use dynamic system colors',
  '配色风格': 'Color style',
  '鲜明': 'Vivid',
  '染色': 'Tinted',
  '柔和': 'Soft',
  '单色': 'Monochrome',
  '玻璃效果': 'Glass effect',
  '关闭': 'Off',
  '标准': 'Standard',
  '完整': 'Full',
  '纯黑背景': 'Pure black background',
  '页面切换动画': 'Tab transitions',
  '恢复默认颜色': 'Reset colors',
  '纯黑模式': 'Pure black mode',
  '跟随系统取色': 'Use system colors',
  '淡入淡出': 'Fade',
  '滑动': 'Slide',
  '文字大小': 'Text size',
  '较小': 'Small',
  '较大': 'Large',
  '更大': 'Extra large',
  '默认下载内容': 'Default content',
  '仅视频': 'Video only',
  '视频＋字幕': 'Video + subtitles',
  '仅音频': 'Audio only',
  '默认清晰度': 'Default quality',
  '自动最佳': 'Best available',
  '默认格式': 'Default format',
  '同时下载数量': 'Simultaneous downloads',
  '失败重试次数': 'Retries on failure',
  '下载限速': 'Download speed limit',
  '留空不限速，例如 2M': 'For example, 2M. Leave blank for unlimited.',
  '保存位置': 'Save location',
  '公共媒体目录（推荐，相册可见）': 'Public media folder (recommended, visible in gallery)',
  '应用专属目录': 'App folder',
  '自定义目录': 'Custom folder',
  '按站点分类建文件夹': 'Create a folder for each site',
  '应用内保存目录': 'Folder within the app',
  '填写相对路径': 'Enter a relative path',
  '同名文件处理': 'If a file already exists',
  '自动重命名': 'Rename automatically',
  '覆盖': 'Overwrite',
  '跳过': 'Skip',
  '同时保留独立字幕文件': 'Keep a separate subtitle file',
  '将字幕嵌入视频': 'Embed subtitles in video',
  '字幕语言': 'Subtitle languages',
  '仅 Wi-Fi 下载': 'Download over Wi-Fi only',
  '计费网络大文件提醒': 'Large download warning on metered networks',
  '达到 50 MB': '50 MB or more',
  '达到 100 MB': '100 MB or more',
  '达到 200 MB': '200 MB or more',
  '达到 500 MB': '500 MB or more',
  '网络恢复后自动继续下载': 'Resume downloads when reconnected',
  '使用代理': 'Use proxy',
  '代理协议': 'Proxy protocol',
  '代理地址': 'Proxy address',
  '登录账号与 Cookie': 'Accounts and cookies',
  '清除所有登录凭证': 'Clear all sign-in credentials',
  '接收分享时的操作': 'When sharing to Su Downloader',
  '快捷确认面板': 'Quick confirmation',
  '自动解析预览': 'Preview automatically',
  '极速后台直下': 'Download in background',
  '下载结果通知': 'Download result notifications',
  '在通知中显示下载进度': 'Show download progress in notifications',
  '后台运行设置': 'Keep downloads running in the background',
  '抖音视频解析': 'Douyin video parsing',
  '高清优先': 'Prefer high quality',
  '极速优先（720p）': 'Prefer speed (720p)',
  '启动时自动更新 yt-dlp': 'Update yt-dlp on startup',
  'yt-dlp 版本与更新': 'yt-dlp version and updates',
  'yt-dlp 高级参数': 'Advanced yt-dlp arguments',
  '自动识别剪贴板链接': 'Detect clipboard links when starting a download',
  '记录下载历史': 'Save download history',
  '导出备份': 'Back up settings and history',
  '从备份恢复': 'Restore settings and history',
  '复制脱敏诊断信息': 'Copy redacted diagnostics',
  '已开启': 'On',
  '已关闭': 'Off',
  '自定义与预设颜色': 'Custom and preset colors',
  '管理本机登录凭证': 'Manage credentials on this device',
  '查看版本、检查更新': 'View version and check for updates',
  '所有站点': 'All sites',
  '保存为 JSON 文件': 'Save as a JSON file',
  '更新设置，合并历史并跳过重复记录': 'Update settings and merge history, skipping duplicates',
  '包含设备型号、版本、可用空间、登录状态数量和近期错误类型':
      'Includes device model, version, free space, sign-in counts and recent error types',
  '未设置': 'Not set',
  '视频': 'Video',
  '音频': 'Audio',
  '全部 GIF': 'All GIFs',
  '全部内容': 'All media',
  '仅图片': 'Images only',
  '仅 GIF': 'GIFs only',
  '实况照片（推荐）': 'Live Photos (recommended)',
  '智能下载（推荐）': 'Smart download (recommended)',
  '全部图片和视频': 'All images and videos',
  '全部原始内容': 'All originals',
  '全部视频': 'All videos',
  '全部图片': 'All images',
  '仅原图': 'Original images only',
  '仅动态视频': 'Motion videos only',
  '公共相册': 'Public gallery',
  '公共音乐': 'Public music',
  '公共媒体目录': 'Public media folder',
  '按媒体类型保存到 Su Downloader': 'Grouped by media type in Su Downloader',
};

String localizedLabel(BuildContext context, String label) =>
    context.isEn ? _englishLabels[label] ?? label : label;

bool matchesSetting(String query, String group, String title, {String? keywords}) {
  String normalize(String value) => value.toLowerCase().replaceAll(RegExp(r'[\s‐‑-]'), '');
  final needle = normalize(query);
  return needle.isNotEmpty &&
      [group, title, _englishLabels[group], _englishLabels[title], keywords]
          .any((label) => label != null && normalize(label).contains(needle));
}

String shareDirectoryLabel(BuildContext context, String directory) {
  if (!context.isEn) return directory;
  final parts = directory.split(' · ');
  if (parts.first == '公共媒体目录') {
    return parts.map((part) => localizedLabel(context, part)).join(' · ');
  }
  parts[0] = localizedLabel(context, parts.first);
  return parts.join(' · ');
}

(String, String) parseDiagnosisFor(BuildContext context, String kind) =>
    switch (kind) {
      'expired' => (
        context.tr('登录凭证可能已失效', 'Credentials may have expired'),
        context.tr(
          '请重新登录并保存凭证，然后重试解析。',
          'Sign in again, save your credentials and retry.',
        ),
      ),
      'login' => (
        context.tr('需要登录', 'Sign-in required'),
        context.tr(
          '登录对应站点并保存凭证后，再试一次。',
          'Sign in to the site and save your credentials before trying again.',
        ),
      ),
      'restricted' => (
        context.tr('内容有访问限制', 'Restricted content'),
        context.tr(
          '请确认当前账号有权查看该作品。',
          'Check that your account can access this post.',
        ),
      ),
      'network' => (
        context.tr('网络连接失败', 'Network connection failed'),
        context.tr(
          '请检查网络连接和代理设置，稍后重试。',
          'Check your connection and proxy settings, then try again.',
        ),
      ),
      'proxy' => (
        context.tr('代理连接失败', 'Proxy connection failed'),
        context.tr(
          '请检查代理地址、端口和协议，或关闭代理后重试。',
          'Check the proxy address, port and protocol, or turn off the proxy and retry.',
        ),
      ),
      'storage' => (
        context.tr('无法写入文件', 'Cannot write files'),
        context.tr(
          '请检查保存目录和存储权限。',
          'Check the save folder and storage permissions.',
        ),
      ),
      'space' => (
        context.tr('存储空间不足', 'Not enough storage'),
        context.tr(
          '请清理设备空间或更换保存目录。',
          'Free up space or choose another folder.',
        ),
      ),
      'removed' => (
        context.tr('找不到作品', 'Post not found'),
        context.tr(
          '链接可能已失效，或作品已被删除。',
          'The link may have expired or the post may have been deleted.',
        ),
      ),
      'rateLimit' => (
        context.tr('请求过于频繁', 'Too many requests'),
        context.tr(
          '请稍等一段时间再重试。',
          'Wait a while before trying again.',
        ),
      ),
      'forbidden' => (
        context.tr('站点拒绝访问', 'Access denied'),
        context.tr(
          '请在原网页确认访问权限，必要时重新登录。',
          'Check your access on the original site and sign in again if needed.',
        ),
      ),
      'unsupported' => (
        context.tr('无法识别链接', 'Unrecognized link'),
        context.tr(
          '请检查作品链接是否完整，或尝试更新下载引擎。',
          'Check that the link is complete or try updating the download engine.',
        ),
      ),
      'engine' => (
        context.tr('无法提取作品信息', 'Could not read media information'),
        context.tr(
          '站点可能已更新，请检查下载引擎版本。',
          'The site may have changed. Check for a download engine update.',
        ),
      ),
      _ => (
        context.tr('解析失败', 'Parsing failed'),
        context.tr(
          '请检查链接、网络和登录状态，或更新下载引擎后重试。',
          'Check the link, connection and sign-in status, or update the download engine and retry.',
        ),
      ),
    };

typedef BackgroundGuide = ({String title, List<String> steps, String note});

BackgroundGuide backgroundGuideFor(BuildContext context, Data data) {
  if (!context.isEn) {
    return (
      title: data.text('vendorTitle'),
      steps: (data['steps'] as List?)?.whereType<String>().toList() ??
          const <String>[],
      note: data.text('note'),
    );
  }
  return switch (data.text('vendorKey')) {
    'vivo' => (
      title: 'vivo / iQOO (OriginOS)',
      steps: const [
        'Under Battery → Background power consumption, allow high background usage for Su Downloader.',
        'Enable auto-start in Apps → Permissions → Auto-start.',
        'Open Recents, pull down the app card and lock it.',
      ],
      note: 'On some models, auto-start is in i Manager.',
    ),
    'xiaomi' => (
      title: 'Xiaomi / Redmi (HyperOS / MIUI)',
      steps: const [
        'Open App info and set Battery saver to No restrictions.',
        'Allow background auto-start under Permissions.',
        'In Recents, press and hold the app card and tap the lock.',
      ],
      note: 'Some versions also offer app locking in Security → Boost speed.',
    ),
    'oppo' => (
      title: 'OPPO / OnePlus / realme (ColorOS)',
      steps: const [
        'In App info → Battery usage, allow full background activity.',
        'Allow Su Downloader in Auto-launch.',
        'Turn off app sleep for this app in Battery settings.',
      ],
      note: 'Some versions list these permissions under App battery management.',
    ),
    'huawei' => (
      title: 'Huawei / Honor (HarmonyOS / MagicOS)',
      steps: const [
        'Find Su Downloader under Battery → App launch.',
        'Turn off automatic management and choose manual management.',
        'Allow auto-launch, secondary launch and background activity.',
      ],
      note: 'Search system settings for App launch if necessary.',
    ),
    'samsung' => (
      title: 'Samsung (One UI)',
      steps: const [
        'In App info, set Battery to Unrestricted.',
        'Under Battery → Background usage limits, remove Su Downloader from Deep sleeping apps.',
      ],
      note: 'You can also add the app to Never sleeping apps.',
    ),
    _ => (
      title: 'Android',
      steps: const [
        'Find Su Downloader in Battery settings and select Unrestricted.',
        'In App info → Battery, allow background activity.',
      ],
      note: 'Menu names vary. Try searching settings for battery optimization.',
    ),
  };
}
