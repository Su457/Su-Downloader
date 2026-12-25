import 'dart:async';

import '../app_widgets.dart';
import '../media_options.dart';
import 'login_page.dart';
import 'settings_page.dart';

class NewTaskSheet extends StatefulWidget {
  const NewTaskSheet({super.key, required this.api, this.sharedUrl});
  final NativeApi api;
  final String? sharedUrl;
  @override
  State<NewTaskSheet> createState() => _NewTaskSheetState();
}

class _NewTaskSheetState extends State<NewTaskSheet> {
  late final TextEditingController link;
  late final Data options = widget.api.draftOptions;
  bool submitting = false;
  bool wasAutomatic = false;
  String? submittedText;
  Timer? clipboardTimer;
  String? clipboardLink;
  @override
  void initState() {
    super.initState();
    link = TextEditingController(
      text: widget.sharedUrl ?? widget.api.parsing.value.text('url'),
    );
    widget.api.parsing.addListener(onParseChanged);
    onParseChanged();
    if (widget.sharedUrl == null &&
        link.text.trim().isEmpty &&
        widget.api.settings.value.flag('clipboardAutoDetect', true)) {
      clipboardTimer = Timer(
        const Duration(milliseconds: 500),
        detectClipboardLink,
      );
    }
  }

  Future<void> detectClipboardLink() async {
    if (!widget.api.settings.value.flag('clipboardAutoDetect', true) ||
        link.text.trim().isNotEmpty ||
        ModalRoute.of(context)?.isCurrent == false) {
      return;
    }
    final String? url;
    try {
      url = await widget.api.call<String>('clipboard', {'linkOnly': true});
    } catch (_) {
      // Clipboard suggestions are optional when the system clipboard is unavailable.
      return;
    }
    if (!mounted || url == null || link.text.trim().isNotEmpty) return;
    final host = Uri.tryParse(url)?.host;
    if (host == null || host.isEmpty) return;
    setState(() => clipboardLink = url);
  }

  Future<void> replaceUrl(String url) async {
    submittedText = null;
    await perform(
      context,
      () => widget.api.call<Object?>('replaceUrl', {'url': url}),
    );
  }

  Future<void> fillLink(String url) {
    link.value = TextEditingValue(
      text: url,
      selection: TextSelection.collapsed(offset: url.length),
    );
    return replaceUrl(url);
  }

  Future<void> pasteLink() async {
    final text = await perform(
      context,
      () => widget.api.call<String>('clipboard'),
    );
    if (mounted && text != null) await fillLink(text.trim());
  }

  void onParseChanged() {
    final state = widget.api.parsing.value;
    if (submittedText != null &&
        (state.flag('parsing') || state['parsed'] != null)) {
      if (link.text == submittedText && state.text('url').isNotEmpty) {
        final url = state.text('url');
        link.value = TextEditingValue(
          text: url,
          selection: TextSelection.collapsed(offset: url.length),
        );
      }
      submittedText = null;
    }
    final info = dataOf(state['parsed']);
    if (isCollection(info)) {
      final choices = galleryChoices(info);
      if (!choices.any((v) => v.$1 == options['gallerySelection'])) {
        options['gallerySelection'] = defaultGallerySelection(info);
      }
    }
    if (state.flag('autoDownload')) wasAutomatic = true;
    if (wasAutomatic &&
        !state.flag('parsing') &&
        state.text('url').isEmpty &&
        state['error'] == null &&
        mounted) {
      wasAutomatic = false;
      Navigator.of(context).pop();
    }
  }

  @override
  void dispose() {
    clipboardTimer?.cancel();
    widget.api.parsing.removeListener(onParseChanged);
    link.dispose();
    super.dispose();
  }

  Future<void> parse(
    bool auto, {
    bool forceDouyinHd = false,
    String? urlOverride,
  }) async {
    FocusManager.instance.primaryFocus?.unfocus();
    wasAutomatic = auto;
    final override = urlOverride?.trim() ?? '';
    final targetUrl = override.isNotEmpty
        ? override
        : (link.text.trim().isNotEmpty
              ? link.text
              : widget.api.parsing.value.text('url'));
    submittedText = targetUrl;
    await perform(
      context,
      () => widget.api.call<Object?>('parse', {
        'url': targetUrl,
        'autoDownload': auto,
        if (forceDouyinHd) 'forceDouyinHd': true,
      }),
    );
  }

  Future<void> enqueue() async {
    if (submitting) return;
    setState(() => submitting = true);
    final result = await perform(
      context,
      () => widget.api.call<String>('enqueue', {
        'generation': widget.api.parsing.value.number('generation'),
        'options': options,
      }),
    );
    if (!mounted) return;
    setState(() => submitting = false);
    if (result != null) {
      if (widget.sharedUrl != null) {
        Navigator.of(context).pop(true);
      } else {
        Navigator.of(context).pop();
      }
    }
  }

  String option(String key, String fallback) =>
      options[key]?.toString() ?? fallback;
  Widget choice(
    String title,
    String key,
    List<(String, String)> values,
    String fallback,
  ) {
    var selected = option(key, fallback);
    if (key == 'contentType' && selected == 'MP3') selected = 'AUDIO';
    void change(String value) => setState(() {
      options[key] = value;
      if (key == 'contentType') {
        final audio = value == 'AUDIO';
        final current = option(
          'format',
          widget.api.settings.value.text('defaultFormat', 'mp4'),
        );
        if (audio && !['mp3', 'flac'].contains(current)) {
          options['format'] = 'mp3';
        }
        if (!audio && !['mp4', 'mkv', 'webm'].contains(current)) {
          options['format'] = 'mp4';
        }
      }
    });
    return ListItem<String>.options(
      title: Text(title),
      padding: EdgeInsets.zero,
      options: values.map((v) => v.$1).toList(),
      value: selected,
      textBuilder: (value) => values
          .firstWhere((v) => v.$1 == value, orElse: () => values.first)
          .$2,
      onChanged: change,
    );
  }

  Future<void> advanced(Data info) async {
    final draft = Map<String, dynamic>.of(options);
    final saved = await showSheet<bool>(
      context: context,
      builder: (_) => _TaskAdvanced(
        options: draft,
        config: widget.api.settings.value,
        info: info,
      ),
    );
    if (mounted && saved == true) {
      setState(() {
        options
          ..clear()
          ..addAll(draft);
      });
    }
  }

  @override
  Widget build(BuildContext context) => ValueListenableBuilder<Data>(
    valueListenable: widget.api.parsing,
    builder: (context, state, _) {
      final info = dataOf(state['parsed']);
      final config = widget.api.settings.value;
      final parsing = state.flag('parsing');
      final hasResult = info.isNotEmpty;
      final kind = info.text('mediaKind');
      final collection = isCollection(info);
      final twitterVideo =
          info.text('downloadBackend') == 'TWITTER_MEDIA' &&
          info.number('videoCount') > 0 &&
          ['ALL', 'MOTION_ONLY'].contains(option('gallerySelection', 'ALL'));
      final audio = ['AUDIO', 'MP3'].contains(
        option('contentType', config.text('defaultContentType', 'VIDEO')),
      );
      final formatChoices = audio
          ? const [('mp3', 'MP3'), ('flac', 'FLAC')]
          : const [('mp4', 'MP4'), ('mkv', 'MKV'), ('webm', 'WEBM')];
      var format = option('format', config.text('defaultFormat', 'mp4'));
      if (!formatChoices.any((v) => v.$1 == format)) {
        format = audio ? 'mp3' : 'mp4';
      }
      final privatePath = option(
        'directory',
        config.text('defaultDirectory', 'Download/Su Downloader'),
      );
      final custom = Uri.tryParse(config.text('customTreeUri'))?.pathSegments;
      final directory = switch (config.text('storageMode', 'public')) {
        'private' => '应用专属目录 · $privatePath',
        'custom' => custom == null || custom.isEmpty
            ? '自定义目录'
            : '自定义目录 · ${custom.last}',
        _ when ['LIVE_PHOTO', 'MIXED_GALLERY', 'MIXED_MEDIA'].contains(kind) =>
          '公共相册 · DCIM/Su Downloader',
        _ when ['GALLERY', 'GIF', 'ANIMATED_GIF'].contains(kind) =>
          '公共相册 · Pictures/Su Downloader',
        _ when audio && !collection => '公共音乐 · Music/Su Downloader',
        _ when !hasResult => '公共媒体目录 · 按媒体类型分类',
        _ => '公共相册 · Movies/Su Downloader',
      };
      return CommonScaffold(
        title: hasResult ? '选择下载内容' : '新建下载',
        body: Builder(
          builder: (bodyContext) => Padding(
            padding: EdgeInsets.only(top: bodyContext.contentTopPadding),
            child: Column(
              children: [
                Expanded(
                  child: AppList(
                    topPadding: 8,
                    bottomPadding: 12,
                    children: [
                      if (widget.sharedUrl == null || parsing)
                      SurfaceCard(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            if (clipboardLink case final url?)
                              ValueListenableBuilder<TextEditingValue>(
                                valueListenable: link,
                                builder: (_, value, child) =>
                                    value.text.trim().isEmpty
                                    ? child!
                                    : const SizedBox.shrink(),
                                child: Padding(
                                  padding: const EdgeInsets.only(bottom: 8),
                                  child: Row(
                                    spacing: 8,
                                    children: [
                                      GlyphIcon(
                                        AppGlyphs.link,
                                        color: context.colorScheme.primary,
                                      ),
                                      Expanded(
                                        child: Column(
                                          crossAxisAlignment:
                                              CrossAxisAlignment.start,
                                          children: [
                                            const Text('检测到剪贴板链接'),
                                            Text(
                                              Uri.parse(url).host,
                                              maxLines: 1,
                                              overflow: TextOverflow.ellipsis,
                                              style: AppTextStyle.footnote.of(
                                                context,
                                              ),
                                            ),
                                          ],
                                        ),
                                      ),
                                      TextButton(
                                        onPressed: () {
                                          setState(() => clipboardLink = null);
                                          fillLink(url);
                                        },
                                        child: const Text('填入'),
                                      ),
                                    ],
                                  ),
                                ),
                              ),
                            if (widget.sharedUrl == null)
                            TextField(
                              controller: link,
                              decoration: InputDecoration(
                                labelText: '作品链接',
                                hintText: '粘贴图片、实况或视频作品链接',
                                prefixIcon: const GlyphIcon(AppGlyphs.link),
                                suffixIcon: TextButton(
                                  onPressed: pasteLink,
                                  child: const Text('粘贴'),
                                ),
                              ),
                              onChanged: replaceUrl,
                            ),

                            if (parsing)
                              Padding(
                                padding: const EdgeInsets.only(top: 8),
                                child: Row(
                                  spacing: 12,
                                  children: [
                                    const SizedBox(
                                      width: 18,
                                      height: 18,
                                      child: CircularProgressIndicator(
                                        strokeWidth: 2,
                                      ),
                                    ),
                                    const Expanded(child: Text('正在解析，收起后继续')),
                                    IconButton(
                                      tooltip: '停止解析',
                                      icon: const GlyphIcon(AppGlyphs.block),
                                      onPressed: () => perform(
                                        context,
                                        () => widget.api.call<Object?>(
                                          'cancelParse',
                                        ),
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                          ],
                        ),
                      ),
                      if (state.text('error').isNotEmpty)
                        _ParseFailureCard(
                          key: ValueKey(state.number('generation')),
                          api: widget.api,
                          state: state,
                        ),
                      if (hasResult) ...[
                        SurfaceCard(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Row(
                                spacing: 12,
                                children: [
                                  NativeThumbnail(
                                    api: widget.api,
                                    url: info.text('thumbnail'),
                                  ),
                                  Expanded(
                                    child: Column(
                                      crossAxisAlignment:
                                          CrossAxisAlignment.start,
                                      children: [
                                        Text(
                                          info.text('title'),
                                          maxLines: 2,
                                          overflow: TextOverflow.ellipsis,
                                          style: AppTextStyle.headline.of(
                                            context,
                                          ),
                                        ),
                                        const SizedBox(height: 8),
                                        Text(
                                          '${info.text('site')} · ${info.text('uploader')}',
                                        ),
                                        Text(
                                          '${mediaSummary(info)}${info.number('estimatedSize') > 0 ? ' · 预估 ${bytes(info.number('estimatedSize'))}' : ''}',
                                          style: AppTextStyle.footnote.of(
                                            context,
                                          ),
                                        ),
                                      ],
                                    ),
                                  ),
                                ],
                              ),
                              if (!collection && info.flag('douyinFastResult'))
                                Padding(
                                  padding: const EdgeInsets.only(top: 10),
                                  child: Row(
                                    spacing: 8,
                                    children: [
                                      Expanded(
                                        child: Text(
                                          '当前为极速解析，通常最高 720p',
                                          style: AppTextStyle.footnote.of(
                                            context,
                                          ),
                                        ),
                                      ),
                                      TextButton(
                                        onPressed: submitting || parsing
                                            ? null
                                            : () => parse(
                                                false,
                                                forceDouyinHd: true,
                                                urlOverride: info.text('url'),
                                              ),
                                        child: const Text('用高清重解析'),
                                      ),
                                    ],
                                  ),
                                ),
                            ],
                          ),
                        ),
                        SurfaceCard(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            spacing: 16,
                            children: [
                              if (collection)
                                choice(
                                  '下载内容',
                                  'gallerySelection',
                                  galleryChoices(info),
                                  defaultGallerySelection(info),
                                )
                              else if (kind == 'ANIMATED_GIF')
                                const Text('保存为标准 GIF 动图')
                              else
                                choice('下载内容', 'contentType', const [
                                  ('VIDEO', '视频'),
                                  ('VIDEO_SUBS', '视频＋字幕'),
                                  ('AUDIO', '音频'),
                                ], config.text('defaultContentType', 'VIDEO')),
                              if (twitterVideo ||
                                  (!collection &&
                                      kind != 'ANIMATED_GIF' &&
                                      !audio))
                                choice('清晰度', 'quality', const [
                                  ('best', '自动最佳'),
                                  ('2160', '4K'),
                                  ('1440', '2K'),
                                  ('1080', '1080p'),
                                  ('720', '720p'),
                                  ('480', '480p'),
                                ], config.text('defaultQuality', 'best')),
                              if (!collection && kind != 'ANIMATED_GIF')
                                choice('格式', 'format', formatChoices, format),
                            ],
                          ),
                        ),
                        SurfaceCard(
                          onTap: () => advanced(info),
                          child: const Row(
                            children: [
                              Expanded(child: Text('更多选项')),
                              GlyphIcon(AppGlyphs.chevronForward),
                            ],
                          ),
                        ),
                      ],
                    ],
                  ),
                ),
                Padding(
                  padding: const EdgeInsets.fromLTRB(16, 8, 16, 12),
                  child: SafeArea(
                    top: false,
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Text(
                          '保存到 $directory',
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: AppTextStyle.caption1.of(context),
                        ),
                        const SizedBox(height: 10),
                        SizedBox(
                          width: double.infinity,
                          child: ElasticPress(
                            child: FilledButton(
                              onPressed: submitting || parsing
                                  ? null
                                  : hasResult
                                  ? enqueue
                                  : () => parse(false),
                              child: Padding(
                                padding: const EdgeInsets.symmetric(
                                  vertical: 13,
                                ),
                                child: Text(
                                  submitting
                                      ? '正在加入队列…'
                                      : parsing
                                      ? '正在解析…'
                                      : hasResult
                                      ? collection
                                            ? downloadLabel(
                                                info,
                                                option(
                                                  'gallerySelection',
                                                  defaultGallerySelection(info),
                                                ),
                                              )
                                            : kind == 'ANIMATED_GIF'
                                            ? '下载 GIF 动图'
                                            : '开始下载'
                                      : state.text('error').isNotEmpty
                                      ? '重试解析'
                                      : '解析并选择',
                                ),
                              ),
                            ),
                          ),
                        ),
                        if (!hasResult && !parsing && widget.sharedUrl == null)
                          TextButton(
                            onPressed: () => parse(true),
                            child: const Text('按默认设置直接下载'),
                          ),
                      ],
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
      );
    },
  );
}

class _ParseFailureCard extends StatefulWidget {
  const _ParseFailureCard({super.key, required this.api, required this.state});
  final NativeApi api;
  final Data state;

  @override
  State<_ParseFailureCard> createState() => _ParseFailureCardState();
}

class _ParseFailureCardState extends State<_ParseFailureCard> {
  bool details = false;
  bool updating = false;

  Future<void> update() async {
    setState(() => updating = true);
    try {
      await checkEngineUpdate(context, widget.api);
    } finally {
      if (mounted) setState(() => updating = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final diagnosis = dataOf(widget.state['diagnosis']);
    final kind = diagnosis.text('kind');
    final site = diagnosis.text('site');
    final (title, hint) = switch (kind) {
      'expired' => ('登录凭证可能已失效', '请重新登录并保存凭证，然后重试解析。'),
      'login' => ('需要登录', '登录对应站点并保存凭证后，再试一次。'),
      'restricted' => ('内容有访问限制', '请确认当前账号有权查看该作品。'),
      'network' => ('网络连接失败', '请检查网络连接和代理设置，稍后重试。'),
      'proxy' => ('代理连接失败', '请检查代理地址、端口和协议，或关闭代理后重试。'),
      'storage' => ('无法写入文件', '请检查保存目录和存储权限。'),
      'space' => ('存储空间不足', '请清理设备空间或更换保存目录。'),
      'removed' => ('找不到作品', '链接可能已失效，或作品已被删除。'),
      'rateLimit' => ('请求过于频繁', '请稍等一段时间再重试。'),
      'forbidden' => ('站点拒绝访问', '请在原网页确认访问权限，必要时重新登录。'),
      'unsupported' => ('无法识别链接', '请检查作品链接是否完整，或尝试更新下载引擎。'),
      'engine' => ('无法提取作品信息', '站点可能已更新，请检查下载引擎版本。'),
      _ => ('解析失败', '请检查链接、网络和登录状态，或更新下载引擎后重试。'),
    };
    void settings(String group, String key) => BaseNavigator.push(
      context,
      SettingsGroupPage(api: widget.api, group: group, focusKey: key),
    );
    return SurfaceCard(
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        spacing: 8,
        children: [
          Text(
            site.isEmpty ? title : '$site · $title',
            style: AppTextStyle.headline
                .of(context)
                .copyWith(color: context.colorScheme.error),
          ),
          SizedBox(
            width: double.infinity,
            child: Text(
              hint,
              style: AppTextStyle.footnote
                  .of(context)
                  .copyWith(color: context.colorScheme.onSurfaceVariant),
            ),
          ),
          Wrap(
            spacing: 8,
            children: [
              if ([
                'expired',
                'login',
                'restricted',
                'forbidden',
              ].contains(kind))
                TextButton(
                  onPressed: () => BaseNavigator.push(
                    context,
                    site.isEmpty
                        ? LoginPickerPage(api: widget.api)
                        : LoginPage(site: {'name': site}),
                  ),
                  child: Text(
                    site.isEmpty
                        ? '选择登录站点'
                        : kind == 'login'
                        ? '登录 $site'
                        : '重新登录 $site',
                  ),
                ),
              if (['network', 'proxy', 'unknown', ''].contains(kind))
                TextButton(
                  onPressed: () => settings('网络与登录', 'proxyEnabled'),
                  child: Text(kind == 'proxy' ? '检查代理' : '网络与登录'),
                ),
              if (kind == 'storage' || kind == 'space')
                TextButton(
                  onPressed: () => settings(
                    '存储与文件',
                    'storageMode',
                  ),
                  child: const Text('存储设置'),
                ),
              if (['engine', 'unsupported', 'unknown', ''].contains(kind))
                TextButton(
                  onPressed: updating ? null : update,
                  child: Text(updating ? '检查中…' : '检查引擎更新'),
                ),
              if (diagnosis.flag('canOpen') &&
                  [
                    'removed',
                    'restricted',
                    'forbidden',
                    'unsupported',
                  ].contains(kind))
                TextButton(
                  onPressed: () => perform(
                    context,
                    () => widget.api.call<Object?>('openOriginal', {
                      'url': widget.state.text('url'),
                    }),
                  ),
                  child: const Text('打开原链接'),
                ),
              TextButton(
                onPressed: () => setState(() => details = !details),
                child: Text(details ? '收起详情' : '技术详情'),
              ),
            ],
          ),
          if (details)
            SelectableText(
              widget.state.text('error'),
              style: AppTextStyle.footnote
                  .of(context)
                  .copyWith(color: context.colorScheme.onSurface),
            ),
        ],
      ),
    );
  }
}

class _TaskAdvanced extends StatefulWidget {
  const _TaskAdvanced({
    required this.options,
    required this.config,
    required this.info,
  });
  final Data options, config, info;
  @override
  State<_TaskAdvanced> createState() => _TaskAdvancedState();
}

class _TaskAdvancedState extends State<_TaskAdvanced> {
  late final filename = TextEditingController(
    text: widget.options.text('filename'),
  );
  late final directory = TextEditingController(
    text: widget.options.text(
      'directory',
      widget.config.text('defaultDirectory'),
    ),
  );
  late final languages = TextEditingController(
    text: widget.options.text(
      'subtitleLanguages',
      widget.config.text('subtitleLanguage'),
    ),
  );
  late final gifMb = TextEditingController(
    text: widget.options.text('gifTargetMb', '10'),
  );
  @override
  void dispose() {
    filename.dispose();
    directory.dispose();
    languages.dispose();
    gifMb.dispose();
    super.dispose();
  }

  void save() {
    widget.options.addAll({
      'filename': filename.text,
      'directory': directory.text,
      'subtitleLanguages': languages.text,
      'gifTargetMb': gifMb.text,
    });
    Navigator.of(context).pop(true);
  }

  @override
  Widget build(BuildContext context) => CommonScaffold(
    title: '更多选项',
    confirmationAction: IconButtonData(
      glyph: AppGlyphs.check,
      tooltip: '完成',
      onPressed: save,
    ),
    body: AppList(
      children: [
        SurfaceCard(
          child: Column(
            spacing: 12,
            children: [
              TextField(
                controller: filename,
                decoration: const InputDecoration(
                  labelText: '文件名或模板',
                  hintText: '留空使用原始标题',
                ),
              ),
              if (widget.config.text('storageMode') == 'private')
                TextField(
                  controller: directory,
                  decoration: const InputDecoration(labelText: '应用内保存目录'),
                ),
            ],
          ),
        ),
        if ((widget.info.text('mediaKind') == 'ANIMATED_GIF' &&
                widget.info.text('sourceExtension').toLowerCase() != 'gif') ||
            (twitterGifs(widget.info) > 0 &&
                [
                  'ALL',
                  'GIF_ONLY',
                ].contains(widget.options.text('gallerySelection', 'ALL'))))
          SurfaceCard(
            child: Column(
              children: [
                ListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('按目标大小压缩 GIF'),
                  trailing: CommonSwitch(
                    value: widget.options.flag('gifCompression'),
                    onChanged: (v) =>
                        setState(() => widget.options['gifCompression'] = v),
                  ),
                ),
                if (widget.options.flag('gifCompression'))
                  TextField(
                    controller: gifMb,
                    keyboardType: const TextInputType.numberWithOptions(
                      decimal: true,
                    ),
                    decoration: const InputDecoration(
                      labelText: '单个 GIF 目标大小（MB）',
                      helperText: '支持 5 / 10 / 20 MB 或自定义大小',
                    ),
                  ),
              ],
            ),
          ),
        SurfaceCard(
          child: Column(
            children: [
              TextField(
                controller: languages,
                decoration: const InputDecoration(
                  labelText: '字幕语言',
                  helperText: '以逗号分隔，例如 zh-Hans,en',
                ),
              ),
              ListTile(
                contentPadding: EdgeInsets.zero,
                title: const Text('自动下载字幕'),
                trailing: CommonSwitch(
                  value: widget.options.flag(
                    'subtitleDownload',
                    widget.config.flag('subtitleDownload'),
                  ),
                  onChanged: (v) =>
                      setState(() => widget.options['subtitleDownload'] = v),
                ),
              ),
              ListTile(
                contentPadding: EdgeInsets.zero,
                title: const Text('字幕嵌入视频'),
                trailing: CommonSwitch(
                  value: widget.options.flag(
                    'subtitleEmbed',
                    widget.config.flag('subtitleEmbed', true),
                  ),
                  onChanged: (v) =>
                      setState(() => widget.options['subtitleEmbed'] = v),
                ),
              ),
            ],
          ),
        ),
      ],
    ),
  );
}
