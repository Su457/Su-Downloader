import '../app_widgets.dart';
import 'login_page.dart';
import 'settings_page.dart';

class HelpTopic {
  const HelpTopic(
    this.title,
    this.english,
    this.steps,
    this.instructions,
    this.group,
    this.focus,
  );
  final String title, english, steps, instructions, group, focus;
}

const shareHelp = HelpTopic(
  '如何从其他应用分享下载？',
  'How do I download from another app?',
  '在作品页面点「分享」，再点「更多」或「系统分享」。\n选择 Su Downloader。找不到时，复制链接，回到下载页点「新建下载」。\n默认面板中，点「下载并返回」使用默认偏好，或点「先预览，选择下载内容」调整画质和格式。',
  'Tap Share on the post, then More or System share.\nChoose Su Downloader. If it is missing, copy the link and paste it into New download.\nOn the default panel, choose Download and return to use your defaults, or Preview and choose content to change quality or format.',
  '下载偏好',
  'shareMode',
);

const helpSections = <(String, String), List<HelpTopic>>{
  ('快速入门', 'Getting started'): [
    HelpTopic(
      '如何下载第一个视频？',
      'How do I download my first video?',
      '复制作品链接或整段分享文字，在下载页点「新建下载」，再点「粘贴」。\n点「解析并选择」核对作品，选择内容、清晰度和格式，再点「开始下载」。也可以按默认设置直接下载。',
      'Copy a link or the full share text. Tap New download, then Paste.\nTap Parse and choose, check the post, then select content, quality and format. Tap Start download or use your defaults.',
      '下载偏好',
      'defaultContentType',
    ),
    shareHelp,
    HelpTopic(
      '如何批量下载？',
      'How do I download multiple links?',
      '在「新建下载」一次粘贴多条链接，去重后最多 20 条。\n移除不需要的链接，确认共用的下载偏好。解析失败时，可在下载页查看失败详情。',
      'Paste up to 20 unique links into New download.\nRemove unwanted links and confirm shared options. Check the Downloads tab for failures.',
      '下载偏好',
      'maxConcurrent',
    ),
    HelpTopic(
      '如何下载图片和实况照片？',
      'How do I save photos and Live Photos?',
      '先解析作品链接。多张图片可点缩略图勾选或取消。\n按作品提供的选项选择静态图片、动态内容或全部。实况效果取决于设备相册支持。',
      'Preview the post. Tap thumbnails to select or deselect items.\nChoose stills, motion or all available items. Live playback depends on your gallery app.',
      '存储与文件',
      'storageMode',
    ),
  ],
  ('下载选项', 'Download options'): [
    HelpTopic(
      '如何选择高清画质？',
      'How do I get higher quality?',
      '解析后选择清晰度。实际画质受片源、站点与登录状态限制。\n抖音极速解析通常最高 720p，可点「用高清重解析」或将默认解析改为高清优先；抖音高清画质与哔哩哔哩 1080p+/4K 通常需先在「账号与登录」登录对应站点。',
      'Choose a quality after parsing. Availability depends on the source, site and sign-in status.\nDouyin fast mode usually stops at 720p—tap Try HD or switch the default mode to HD. Higher quality on Douyin and 1080p+/4K on Bilibili usually require signing in under Accounts & Sign-in.',
      '下载偏好',
      'douyinParseMode',
    ),
    HelpTopic(
      '如何下载音频或字幕？',
      'How do I download audio or subtitles?',
      '预览时选「仅音频」并选择音频格式。需要字幕时改选「视频＋字幕」。\n在字幕设置中选择语言和是否嵌入。可用字幕取决于片源。',
      'Choose Audio only and an audio format, or Video + subtitles.\nChoose the language and embedding options in Subtitles. The source must offer captions.',
      '字幕',
      'subtitleLanguage',
    ),
    HelpTopic(
      '如何修改保存位置？',
      'How do I change the save location?',
      '在「存储与文件」选择公共、应用专属或自定义目录。自定义目录需要系统授权。\n更改仅影响新任务。卸载前请将应用专属目录中的重要文件迁移到公共目录。',
      'Choose public, app or custom storage. Grant folder access if prompted.\nThis affects new downloads. Move important files out of the app folder before uninstalling.',
      '存储与文件',
      'storageMode',
    ),
    HelpTopic(
      '如何仅用 Wi-Fi 下载？',
      'How do I download over Wi-Fi only?',
      '在下载偏好中开启「仅 Wi-Fi 下载」。\n任务等待网络时，连接 Wi-Fi 并检查「网络恢复后自动继续下载」。',
      'Enable Wi-Fi only in Download preferences.\nFor waiting tasks, connect to Wi-Fi and check automatic resume.',
      '下载偏好',
      'wifiOnly',
    ),
  ],
  ('常见问题', 'Troubleshooting'): [
    HelpTopic(
      '为什么解析失败？',
      'Why did parsing fail?',
      '确认原链接在浏览器里仍能打开，重新复制完整分享文字。\n根据错误提示检查网络或登录状态。站点变更时可检查下载引擎更新。',
      'Check that the link still works and copy the complete share text.\nCheck connectivity or sign-in as indicated. Check for engine updates if the site has changed.',
      '下载引擎',
      'engine',
    ),
    HelpTopic(
      '为什么需要登录？',
      'Why am I asked to sign in?',
      '抖音高清视频、哔哩哔哩高码率/4K 及部分受限作品需要站点登录凭证；仅在需要时登录对应站点即可。\n凭证过期时重新登录。备份不会转移登录凭证。',
      'Douyin HD videos, Bilibili 1080p+/4K and restricted posts require site credentials. Sign in only to the sites you need.\nSign in again if your session expires. Backups exclude credentials.',
      '账号与登录',
      'login',
    ),
    HelpTopic(
      '为什么锁屏后下载中断？',
      'Why do downloads stop when locked?',
      '打开应用，查看暂停原因并继续任务。系统可能限制后台时长或耗电。\n在「后台运行设置」查看本机步骤。开启通知可查看进度，仍需遵守系统后台限制。',
      'Open the app, check the pause reason and resume. The system may limit background time or power use.\nReview device-specific background settings. Notifications show progress but cannot override system limits.',
      '通知与后台',
      'romKeepAliveGuide',
    ),
    HelpTopic(
      '下载完成的文件在哪里？',
      'Where are my downloads?',
      '点已完成任务打开文件。开启历史记录时，也可从「历史」查找。\n公共目录中的图片和视频可在相册查看，音频在音乐目录。其他文件请查看所选目录。',
      'Open the completed task or check History if recording is on.\nPublic photos and videos appear in the gallery and audio in Music. Otherwise check the selected folder.',
      '存储与文件',
      'storageMode',
    ),
  ],
  ('数据管理', 'Data management'): [
    HelpTopic(
      '如何备份和恢复？',
      'How do I back up and restore?',
      '在「隐私与备份」导出设置和历史。备份不含媒体文件、登录凭证或代理密码。\n仅恢复可信备份。对应设置会被覆盖，历史去重合并。自定义目录需要重新授权。',
      'Export settings and history in Privacy & Backup. Media, credentials and proxy passwords are excluded.\nRestore only trusted backups. Matching settings are overwritten and history merged. Select custom folders again.',
      '隐私与备份',
      'exportBackup',
    ),
    HelpTopic(
      '如何迁移旧版或预览版数据？',
      'How do I migrate from another edition?',
      '在原应用中导出备份，再在此应用中选择「从备份恢复」。\n核对历史和保存位置。卸载原应用前，先迁出其应用专属目录中的文件。',
      'Export a backup in the original app, then choose Restore from backup here.\nCheck history and storage. Move files out of the old app folder before uninstalling it.',
      '隐私与备份',
      'importBackup',
    ),
    HelpTopic(
      '如何清理缓存？',
      'How do I clear the cache?',
      '在「存储与文件」查看空间占用。\n点「清理临时文件与缓存」，核对提示后确认。清理缓存和删除历史是独立操作。',
      'Review storage use in Storage & files.\nChoose Clear temporary files and cache and review the prompt. Clearing history is separate.',
      '存储与文件',
      'cleanTempFiles',
    ),
  ],
};

class HelpPage extends StatelessWidget {
  const HelpPage({super.key, required this.api});
  final NativeApi api;
  @override
  Widget build(BuildContext context) => CommonScaffold(
    title: localizedLabel(context, '使用帮助'),
    body: AppList(
      children: [
        for (final section in helpSections.entries)
          generateSection(
            title: context.tr(section.key.$1, section.key.$2),
            items: [
              for (final topic in section.value)
                ListItem.open(
                  title: Text(context.tr(topic.title, topic.english)),
                  widget: HelpArticle(api: api, topic: topic),
                ),
            ],
          ),
      ],
    ),
  );
}

class HelpArticle extends StatelessWidget {
  const HelpArticle({super.key, required this.api, required this.topic});
  final NativeApi api;
  final HelpTopic topic;
  @override
  Widget build(BuildContext context) {
    final steps = context.tr(topic.steps, topic.instructions).split('\n');
    return CommonScaffold(
      title: localizedLabel(context, '使用帮助'),
      body: AppList(
        children: [
          Text(
            context.tr(topic.title, topic.english),
            style: AppTextStyle.title2.of(context),
          ),
          SurfaceCard(
            child: Column(
              spacing: 18,
              children: [
                for (final (i, step) in steps.indexed)
                  Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    spacing: 12,
                    children: [
                      Text(
                        '${i + 1}',
                        style: AppTextStyle.headline
                            .of(context)
                            .copyWith(color: context.colorScheme.primary),
                      ),
                      Expanded(child: Text(step)),
                    ],
                  ),
              ],
            ),
          ),
          generateSection(
            title: context.tr('相关设置', 'Related settings'),
            items: [
              ListItem.open(
                title: Text(localizedLabel(context, topic.group)),
                widget: topic.group == '账号与登录'
                    ? LoginPickerPage(api: api)
                    : SettingsGroupPage(
                        api: api,
                        group: topic.group,
                        focusKey: topic.focus,
                      ),
              ),
            ],
          ),
        ],
      ),
    );
  }
}
