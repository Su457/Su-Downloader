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
  final linkFocus = FocusNode();
  List<String> batchUrls = const [];
  final Data batchOptions = {};
  bool get batching => batchUrls.length >= 2;
  Data get options => batching ? batchOptions : widget.api.draftOptions;
  bool extracting = false;
  // Only cross the channel for potential batches. Native extraction owns URL validation.
  static final invisible = RegExp(r'[\u200b-\u200d\ufeff]');
  static final linkStart = RegExp(
    r'https?://|(?<![/\w.])(?:www\.|'
    r'(?:v\.douyin\.com|xhslink\.(?:com|cn)|b23\.tv|youtu\.be|t\.co|x\.com)/)',
    caseSensitive: false,
  );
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

  Future<void> replaceUrl(String url, {List<String>? remaining}) async {
    submittedText = null;
    var urls = remaining ?? const <String>[];
    final candidates = linkStart.allMatches(url.replaceAll(invisible, ''));
    if (remaining == null && candidates.skip(1).isNotEmpty) {
      setState(() => extracting = true);
      final result = await perform(
        context,
        () => widget.api.call<List<dynamic>>('extractLinks', {'text': url}),
      );
      if (!mounted || link.text != url) return;
      urls = result?.whereType<String>().toList() ?? const [];
    }
    if (extracting || batching || urls.length >= 2) {
      setState(() {
        extracting = false;
        if (!batching && urls.length >= 2) {
          final config = widget.api.settings.value;
          batchOptions
            ..clear()
            ..addAll({
              'contentType': config.text('defaultContentType', 'VIDEO'),
              'quality': config.text('defaultQuality', 'best'),
              'format': config.text('defaultFormat', 'mp4'),
              if (config.text('defaultDirectory').isNotEmpty)
                'directory': config.text('defaultDirectory'),
            });
          final audio = isAudioContent(batchOptions.text('contentType'));
          if (audio) batchOptions['contentType'] = 'AUDIO';
          batchOptions['format'] = compatibleFormat(audio, batchOptions.text('format'));
        }
        batchUrls = urls;
      });
    }
    // A batch is local to the sheet until submission. Retire the single-link draft.
    await perform(
      context,
      () => widget.api.call<Object?>('replaceUrl', {'url': batching ? '' : url}),
    );
  }

  Future<void> fillLink(String url, {List<String>? remaining}) {
    link.value = TextEditingValue(
      text: url,
      selection: TextSelection.collapsed(offset: url.length),
    );
    return replaceUrl(url, remaining: remaining);
  }

  Future<void> pasteLink() async {
    final text = await perform(
      context,
      () => widget.api.call<String>('clipboard'),
    );
    if (mounted && text != null) await fillLink(text.trim());
  }

  void onParseChanged() {
    if (batching || extracting) return;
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
    final duplicate = dataOf(state['duplicate']);
    if (info.isNotEmpty && duplicate.flag('canUpgradeQuality')) {
      options.putIfAbsent('quality', () => 'best');
    }
    if (isCollection(info)) {
      final choices = galleryChoices(info);
      if (!choices.any((v) => v.$1 == options['gallerySelection'])) {
        options['gallerySelection'] = defaultGallerySelection(info);
      }
      final items = rowsOf(info['items']);
      if (items.length > 1) {
        options.putIfAbsent(
          'selectedIndices',
          () => matchingIndices(items, options.text('gallerySelection')),
        );
      } else {
        options.remove('selectedIndices');
      }
    } else {
      options.remove('selectedIndices');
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
    linkFocus.dispose();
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

  Future<void> submitBatch() async {
    if (submitting || extracting || !batching) return;
    linkFocus.unfocus();
    setState(() => submitting = true);
    final count = await perform(
      context,
      () => widget.api.call<int>('batchDownload', {
        'urls': batchUrls,
        'options': Map.of(batchOptions),
      }),
    );
    if (!mounted) return;
    setState(() => submitting = false);
    if (count != null && count > 0) Navigator.of(context).pop();
  }

  Future<void> enqueue() async {
    if (submitting) return;
    setState(() => submitting = true);
    final config = widget.api.settings.value;
    final parsed = widget.api.parsing.value;
    final estimatedSize = dataOf(parsed['parsed']).number('estimatedSize');
    final threshold = config.number('mobileDataWarnMb', 100);
    if (!config.flag('wifiOnly') &&
        threshold > 0 &&
        widget.api.network.value.flag('connected') &&
        widget.api.network.value.flag('metered') &&
        estimatedSize >= threshold * 1024 * 1024) {
      final accepted = await confirm(
        context,
        context.tr('使用计费网络下载？', 'Download on a metered network?'),
        context.tr(
          '当前网络按流量计费，本次预计消耗 ${bytes(estimatedSize)}，是否继续下载？',
          'This download will use about ${bytes(estimatedSize)} of metered data. Continue?',
        ),
        accept: context.tr('继续下载', 'Continue download'),
      );
      if (!mounted) return;
      if (!accepted || widget.api.parsing.value.number('generation') != parsed.number('generation')) {
        setState(() => submitting = false);
        return;
      }
    }
    final result = await perform(
      context,
      () => widget.api.call<String>('enqueue', {
        'generation': parsed.number('generation'),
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

  List<int> matchingIndices(List<Data> items, String selection) {
    return [
      for (final item in items)
        if (switch (selection) {
          'STATIC_ONLY' => item.text('kind') == 'image' ||
              (item.text('kind') == 'live' && item.text('thumbnail').isNotEmpty),
          'GIF_ONLY' => item.text('kind') == 'gif',
          'MOTION_ONLY' => ['live', 'video'].contains(item.text('kind')),
          _ => true,
        })
          item.number('index'),
    ]..sort();
  }

  void selectItems(Iterable<int> indices) => setState(() {
    options['selectedIndices'] = indices.toSet().toList()..sort();
  });

  Widget galleryGrid(List<Data> items, Set<int> selected) {
    final all = selected.length == items.length;
    return Column(
      children: [
        Row(
          children: [
            Expanded(child: Text(context.tr(
              '已选择 ${selected.length} / ${items.length} 项',
              '${selected.length} / ${items.length} selected',
            ))),
            TextButton(
              onPressed: () => selectItems(
                all ? const <int>[] : items.map((item) => item.number('index')),
              ),
              child: Text(all ? context.tr('全不选', 'Deselect all') : context.tr('全选', 'Select all')),
            ),
          ],
        ),
        GridView.builder(
          padding: EdgeInsets.zero,
          shrinkWrap: true,
          primary: false,
          physics: const NeverScrollableScrollPhysics(),
          gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
            crossAxisCount: 3,
            crossAxisSpacing: 8,
            mainAxisSpacing: 8,
          ),
          itemCount: items.length,
          itemBuilder: (context, position) {
            final item = items[position];
            final index = item.number('index');
            final checked = selected.contains(index);
            final label = switch (item.text('kind')) {
              'live' => context.tr('实况', 'Live'),
              'gif' => 'GIF',
              'video' => context.tr('视频', 'Video'),
              _ => context.tr('图片', 'Image'),
            };
            final colors = context.colorScheme;
            return Semantics(
              key: ValueKey('gallery-item-$index'),
              label: context.tr('第 ${index + 1} 项', 'Item ${index + 1}'),
              button: true,
              checked: checked,
              child: GestureDetector(
                behavior: HitTestBehavior.opaque,
                onTap: () => selectItems(
                  checked ? selected.difference({index}) : selected.union({index}),
                ),
                child: Stack(
                  fit: StackFit.expand,
                  children: [
                    NativeThumbnail(api: widget.api, url: item.text('thumbnail')),
                    Positioned(
                      top: 6,
                      right: 6,
                      child: Container(
                        width: 23,
                        height: 23,
                        alignment: Alignment.center,
                        decoration: BoxDecoration(
                          color: checked ? colors.primary : Colors.black38,
                          shape: BoxShape.circle,
                          border: Border.all(color: Colors.white, width: 1.5),
                        ),
                        child: checked
                            ? GlyphIcon(AppGlyphs.check, size: 14, color: colors.onPrimary)
                            : null,
                      ),
                    ),
                    Positioned(
                      left: 6,
                      bottom: 6,
                      child: Container(
                        padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                        decoration: BoxDecoration(
                          color: Colors.black54,
                          borderRadius: BorderRadius.circular(6),
                        ),
                        child: Text(
                          label,
                          style: const TextStyle(fontSize: 12, color: Colors.white),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            );
          },
        ),
      ],
    );
  }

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
      if (key == 'gallerySelection') {
        final info = dataOf(widget.api.parsing.value['parsed']);
        final items = rowsOf(info['items']);
        if (items.length > 1) {
          options['selectedIndices'] = matchingIndices(items, value);
        }
      }
      if (key == 'contentType') {
        final audio = isAudioContent(value);
        final current = option('format', '');
        final fallback = widget.api.settings.value.text('defaultFormat');
        final choices = audio ? audioFormats : videoFormats;
        options['format'] = compatibleFormat(
          audio, choices.any((v) => v.$1 == current) ? current : fallback,
        );
      }
    });
    return ListItem<String>.options(
      title: Text(title),
      padding: EdgeInsets.zero,
      options: values.map((v) => v.$1).toList(),
      value: selected,
      textBuilder: (value) => localizedLabel(
        context,
        values.firstWhere((v) => v.$1 == value, orElse: () => values.first).$2,
      ),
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
      final info = batching ? <String, dynamic>{} : dataOf(state['parsed']);
      final size = info.number('estimatedSize');
      final estimate = size > 0
          ? context.tr(' · 预估 ${bytes(size)}', ' · Est. ${bytes(size)}')
          : '';
      final config = widget.api.settings.value;
      final parsing = !batching && state.flag('parsing');
      final hasResult = info.isNotEmpty;
      final guiding = widget.sharedUrl == null && !config.flag('onboardingCompleted', true);
      final duplicate = dataOf(state['duplicate']);
      final kind = info.text('mediaKind');
      final collection = isCollection(info);
      final items = rowsOf(info['items']);
      final showGrid = collection && items.length > 1;
      final selected = (options['selectedIndices'] as List? ?? [])
          .cast<int>()
          .toSet();
      final twitterVideo =
          info.text('downloadBackend') == 'TWITTER_MEDIA' &&
          info.number('videoCount') > 0 &&
          (showGrid
              ? items.any((item) => item.text('kind') == 'video' && selected.contains(item.number('index')))
              : ['ALL', 'MOTION_ONLY'].contains(option('gallerySelection', 'ALL')));
      final audio = isAudioContent(
        option('contentType', config.text('defaultContentType', 'VIDEO')),
      );
      final qualityLimit = int.tryParse(option('quality', 'best'));
      final upgrading = duplicate.flag('canUpgradeQuality') &&
          !audio &&
          (qualityLimit == null || qualityLimit > duplicate.number('recordedEdge'));
      final formatChoices = audio ? audioFormats : videoFormats;
      final format = compatibleFormat(audio, option('format', config.text('defaultFormat')));
      final privatePath = option(
        'directory',
        config.text('defaultDirectory', 'Download/Su Downloader'),
      );
      final custom = Uri.tryParse(config.text('customTreeUri'))?.pathSegments;
      final directory = switch (config.text('storageMode', 'public')) {
        'private' => context.tr('应用专属目录 · $privatePath', 'App folder · $privatePath'),
        'custom' => custom == null || custom.isEmpty
            ? localizedLabel(context, '自定义目录')
            : context.tr('自定义目录 · ${custom.last}', 'Custom folder · ${custom.last}'),
        _ when ['LIVE_PHOTO', 'MIXED_GALLERY', 'MIXED_MEDIA'].contains(kind) =>
          context.tr(
            '公共相册 · DCIM/Su Downloader',
            'Public gallery · DCIM/Su Downloader',
          ),
        _ when ['GALLERY', 'GIF', 'ANIMATED_GIF'].contains(kind) =>
          context.tr(
            '公共相册 · Pictures/Su Downloader',
            'Public gallery · Pictures/Su Downloader',
          ),
        _ when audio && !collection => context.tr(
          '公共音乐 · Music/Su Downloader',
          'Public music · Music/Su Downloader',
        ),
        _ when !hasResult => context.tr(
          '公共媒体目录 · 按媒体类型分类',
          'Public media folder · Grouped by media type',
        ),
        _ => context.tr(
          '公共相册 · Movies/Su Downloader',
          'Public gallery · Movies/Su Downloader',
        ),
      };
      return CommonScaffold(
        title: hasResult ? context.tr('选择下载内容', 'Choose content') : context.tr('新建下载', 'New download'),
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
                            if (guiding && !hasResult && !parsing && !batching)
                              Padding(
                                padding: const EdgeInsets.only(bottom: 10),
                                child: Text(
                                  context.tr('可粘贴整段分享文字或最多 20 条链接。', 'Paste the full share text or up to 20 links.') +
                                      (config.flag('clipboardAutoDetect', true)
                                          ? context.tr('打开面板时会检查剪贴板，可在「隐私与备份」关闭。', ' Clipboard suggestions can be turned off in Privacy & Backup.')
                                          : ''),
                                  style: AppTextStyle.footnote.of(context),
                                ),
                              ),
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
                                            Text(context.tr('检测到剪贴板链接', 'Link found on clipboard')),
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
                                        child: Text(context.tr('填入', 'Use link')),
                                      ),
                                    ],
                                  ),
                                ),
                              ),
                            if (widget.sharedUrl == null)
                              ListenableBuilder(
                                listenable: linkFocus,
                                builder: (_, _) => TextField(
                                  controller: link,
                                  focusNode: linkFocus,
                                  readOnly: submitting,
                                  keyboardType: TextInputType.multiline,
                                  minLines: 1,
                                  maxLines: linkFocus.hasFocus || batching ? 3 : 1,
                                  decoration: InputDecoration(
                                    labelText: context.tr('作品链接', 'Media link'),
                                    hintText: context.tr('粘贴图片、实况或视频作品链接', 'Paste a photo, Live Photo or video link'),
                                    prefixIcon: const GlyphIcon(AppGlyphs.link),
                                    suffixIcon: TextButton(
                                      onPressed: submitting ? null : pasteLink,
                                      child: Text(context.tr('粘贴', 'Paste')),
                                    ),
                                  ),
                                  onChanged: replaceUrl,
                                ),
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
                                    Expanded(child: Text(context.tr('正在解析，收起后继续', 'Parsing continues in the background'))),
                                    IconButton(
                                      tooltip: context.tr('停止解析', 'Stop parsing'),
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
                      if (batching)
                        _BatchLinks(
                          urls: batchUrls,
                          onRemove: submitting || extracting ? null : (index) {
                            final remaining = List.of(batchUrls)..removeAt(index);
                            fillLink(remaining.join('\n'), remaining: remaining);
                          },
                        )
                      else if (state.text('error').isNotEmpty)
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
                                          '${siteLabel(context, info.text('site'))} · ${info.text('uploader')}',
                                        ),
                                        Text(
                                          '${mediaSummaryFor(context, info)}$estimate',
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
                                          context.tr('当前为极速解析，通常最高 720p', 'Fast mode usually limits quality to 720p'),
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
                                        child: Text(context.tr('用高清重解析', 'Try HD')),
                                      ),
                                    ],
                                  ),
                                ),
                            ],
                          ),
                        ),
                        if (duplicate.isNotEmpty)
                          _DuplicateCard(api: widget.api, match: duplicate),
                      ],
                      if (hasResult || batching)
                        SurfaceCard(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            spacing: 16,
                            children: [
                              if (guiding && hasResult)
                                Text(showGrid
                                    ? context.tr('点缩略图选择要下载的内容。', 'Tap thumbnails to choose what to save.')
                                    : context.tr('确认作品后，可在下方调整内容、清晰度和格式。', 'Check the preview and adjust content, quality and format below.'),
                                  style: AppTextStyle.footnote.of(context)),
                              if (collection)
                                choice(
                                  context.tr('下载内容', 'Content'),
                                  'gallerySelection',
                                  galleryChoices(info),
                                  defaultGallerySelection(info),
                                )
                              else if (kind == 'ANIMATED_GIF')
                                Text(context.tr('保存为标准 GIF 动图', 'Save as a standard animated GIF'))
                              else
                                choice(context.tr('下载内容', 'Content'), 'contentType', const [
                                  ('VIDEO', '视频'),
                                  ('VIDEO_SUBS', '视频＋字幕'),
                                  ('AUDIO', '音频'),
                                ], config.text('defaultContentType', 'VIDEO')),
                              if (showGrid) galleryGrid(items, selected),
                              if (twitterVideo ||
                                  (!collection &&
                                      kind != 'ANIMATED_GIF' &&
                                      !audio))
                                choice(context.tr('清晰度', 'Quality'), 'quality', const [
                                  ('best', '自动最佳'),
                                  ('2160', '4K'),
                                  ('1440', '2K'),
                                  ('1080', '1080p'),
                                  ('720', '720p'),
                                  ('480', '480p'),
                                ], config.text('defaultQuality', 'best')),
                              if (!collection && kind != 'ANIMATED_GIF')
                                choice(context.tr('格式', 'Format'), 'format', formatChoices, format),
                            ],
                          ),
                        ),
                      if (hasResult)
                        SurfaceCard(
                          onTap: () => advanced(info),
                          child: Row(
                            children: [
                              Expanded(child: Text(context.tr('更多选项', 'More options'))),
                              const GlyphIcon(AppGlyphs.chevronForward),
                            ],
                          ),
                        ),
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
                          context.tr('保存到 $directory', 'Save to $directory'),
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: AppTextStyle.caption1.of(context),
                        ),
                        const SizedBox(height: 10),
                        SizedBox(
                          width: double.infinity,
                          child: ElasticPress(
                            child: FilledButton(
                              onPressed: submitting || extracting || parsing || (showGrid && selected.isEmpty)
                                  ? null
                                  : batching
                                  ? submitBatch
                                  : hasResult
                                  ? enqueue
                                  : () => parse(false),
                              child: Padding(
                                padding: const EdgeInsets.symmetric(
                                  vertical: 13,
                                ),
                                child: Text(
                                  submitting
                                      ? context.tr('正在加入队列…', 'Adding to queue…')
                                      : batching
                                      ? context.tr(
                                        '批量解析并下载（${batchUrls.length} 条）',
                                        'Parse and download (${batchUrls.length})',
                                      )
                                      : parsing
                                      ? context.tr('正在解析…', 'Parsing…')
                                      : hasResult && duplicate.isNotEmpty
                                      ? (upgrading ? context.tr('下载高清版本', 'Download HD version') : context.tr('仍然下载', 'Download anyway'))
                                      : hasResult
                                      ? showGrid
                                            ? context.tr(
                                              '下载所选 ${selected.length} 项',
                                              'Download selected (${selected.length})',
                                            )
                                            : collection
                                            ? downloadLabelFor(
                                                context,
                                                info,
                                                option(
                                                  'gallerySelection',
                                                  defaultGallerySelection(info),
                                                ),
                                              )
                                            : kind == 'ANIMATED_GIF'
                                            ? context.tr('下载 GIF 动图', 'Download GIF')
                                            : context.tr('开始下载', 'Start download')
                                      : state.text('error').isNotEmpty
                                      ? context.tr('重试解析', 'Retry parsing')
                                      : context.tr('解析并选择', 'Parse and choose'),
                                ),
                              ),
                            ),
                          ),
                        ),
                        if (!batching && !extracting && !hasResult && !parsing && widget.sharedUrl == null)
                          TextButton(
                            onPressed: () => parse(true),
                            child: Text(context.tr('按默认设置直接下载', 'Download with defaults')),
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

class _BatchLinks extends StatelessWidget {
  const _BatchLinks({required this.urls, required this.onRemove});

  final List<String> urls;
  final ValueChanged<int>? onRemove;

  @override
  Widget build(BuildContext context) => SurfaceCard(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      spacing: 8,
      children: [
        Text(
          context.tr(
            '批量链接模式（识别到 ${urls.length} 条不重复链接）',
            'Batch mode · ${counted(urls.length, 'unique link')}',
          ),
          style: AppTextStyle.headline.of(context),
        ),
        ConstrainedBox(
          constraints: const BoxConstraints(maxHeight: 192),
          child: ListView.builder(
            primary: false,
            padding: EdgeInsets.zero,
            shrinkWrap: true,
            itemCount: urls.length,
            itemBuilder: (context, index) {
              final uri = Uri.parse(urls[index]);
              return Row(
                children: [
                  Expanded(
                    child: Text(
                      '${uri.host}${uri.path}',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                  IconButton(
                    tooltip: context.tr('移除第 ${index + 1} 条链接', 'Remove link ${index + 1}'),
                    onPressed: onRemove == null ? null : () => onRemove!(index),
                    icon: const GlyphIcon(AppGlyphs.close),
                  ),
                ],
              );
            },
          ),
        ),
      ],
    ),
  );
}

class _DuplicateCard extends StatelessWidget {
  const _DuplicateCard({required this.api, required this.match});

  final NativeApi api;
  final Data match;

  @override
  Widget build(BuildContext context) {
    final queued = match.text('source') == 'queue';
    final exists = match.flag('fileExists');
    final historyId = match['historyId'];
    final edge = match.number('recordedEdge');
    final quality = match.text('quality');
    final title = queued
        ? context.tr('该作品已在下载队列中', 'Already in the download queue')
        : match.flag('canUpgradeQuality')
        ? context.tr(
          '已下载过低清版本，本次可升级至 ${match.number('currentBestEdge')}p',
          'A lower-quality copy exists. Upgrade to ${match.number('currentBestEdge')}p.',
        )
        : context.tr('该作品已经下载过', 'Already downloaded');
    Widget action(String label, String command, {Glyph? glyph, bool primary = false}) =>
        AppActionChip(
          label: label,
          glyph: glyph,
          primary: primary,
          onPressed: () => perform(
            context,
            () => api.call<Object?>('historyAction', {
              'id': historyId,
              'action': command,
            }),
          ),
        );

    return SurfaceCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        spacing: 8,
        children: [
          Row(
            spacing: 10,
            children: [
              const GlyphIcon(AppGlyphs.warning),
              Expanded(
                child: Text(
                  title,
                  style: AppTextStyle.headline
                      .of(context)
                      .copyWith(color: context.colorScheme.primary),
                ),
              ),
            ],
          ),
          Wrap(
            spacing: 12,
            runSpacing: 4,
            children: [
              if (queued) Text(statusLabelFor(context, match.text('status', 'queued'))),
              if (match.text('downloadTime').isNotEmpty)
                Text(match.text('downloadTime')),
              if (edge > 0)
                Text('${edge}p')
              else if (quality.isNotEmpty)
                Text(quality == 'best' ? localizedLabel(context, '自动最佳') : quality),
              if (match.number('fileSize') > 0)
                Text(bytes(match.number('fileSize'))),
              if (!queued || match.text('status') == 'completed' || exists)
                Text(exists ? context.tr('本地文件存在', 'Local file available') : context.tr('本地文件已移除', 'Local file removed')),
            ],
          ),
          if (exists && historyId != null)
            Padding(
              padding: const EdgeInsets.only(top: 2),
              child: Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  action(
                    context.tr('查看已有文件', 'View existing file'),
                    'open',
                    glyph: AppGlyphs.photos,
                    primary: true,
                  ),
                  if (match.text('savePath').isNotEmpty)
                    action(
                      context.tr('打开目录', 'Open folder'),
                      'folder',
                      glyph: AppGlyphs.openExternal,
                    ),
                ],
              ),
            ),
        ],
      ),
    );
  }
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
    final displaySite = siteLabel(context, site);
    final (title, hint) = parseDiagnosisFor(context, kind);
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
            site.isEmpty ? title : '$displaySite · $title',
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
            runSpacing: 8,
            children: [
              if ([
                'expired',
                'login',
                'restricted',
                'forbidden',
              ].contains(kind))
                AppActionChip(
                  primary: true,
                  glyph: AppGlyphs.lockOpen,
                  onPressed: () => BaseNavigator.push(
                    context,
                    site.isEmpty
                        ? LoginPickerPage(api: widget.api)
                        : LoginPage(site: {'name': site}),
                  ),
                  label: site.isEmpty
                      ? context.tr('选择登录站点', 'Choose a site')
                      : kind == 'login'
                      ? context.tr('登录 $site', 'Sign in to $displaySite')
                      : context.tr('重新登录 $site', 'Sign in to $displaySite again'),
                ),
              if (['network', 'proxy', 'unknown', ''].contains(kind))
                AppActionChip(
                  glyph: AppGlyphs.wifi,
                  primary: kind == 'proxy',
                  onPressed: () => settings('网络代理', 'proxyEnabled'),
                  label: kind == 'proxy' ? context.tr('检查代理', 'Check proxy') : localizedLabel(context, '网络代理'),
                ),
              if (kind == 'storage' || kind == 'space')
                AppActionChip(
                  glyph: AppGlyphs.sliders,
                  primary: true,
                  onPressed: () => settings(
                    '存储与文件',
                    'storageMode',
                  ),
                  label: context.tr('存储设置', 'Storage settings'),
                ),
              if (['engine', 'unsupported', 'unknown', ''].contains(kind))
                AppActionChip(
                  glyph: AppGlyphs.wrench,
                  primary: kind == 'engine',
                  onPressed: updating ? null : update,
                  label: updating ? context.tr('检查中…', 'Checking…') : context.tr('检查引擎更新', 'Check for engine updates'),
                ),
              if (diagnosis.flag('canOpen') &&
                  [
                    'removed',
                    'restricted',
                    'forbidden',
                    'unsupported',
                  ].contains(kind))
                AppActionChip(
                  glyph: AppGlyphs.openExternal,
                  onPressed: () => perform(
                    context,
                    () => widget.api.call<Object?>('openOriginal', {
                      'url': widget.state.text('url'),
                    }),
                  ),
                  label: context.tr('打开原链接', 'Open original link'),
                ),
              AppActionChip(
                onPressed: () => setState(() => details = !details),
                label: details ? context.tr('收起详情', 'Hide details') : context.tr('技术详情', 'Technical details'),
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
    title: context.tr('更多选项', 'More options'),
    confirmationAction: IconButtonData(
      glyph: AppGlyphs.check,
      tooltip: context.tr('完成', 'Done'),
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
                decoration: InputDecoration(
                  labelText: context.tr('文件名或模板', 'Filename or template'),
                  hintText: context.tr('留空使用原始标题', 'Leave blank to use the original title'),
                ),
              ),
              if (widget.config.text('storageMode') == 'private')
                TextField(
                  controller: directory,
                  decoration: InputDecoration(labelText: localizedLabel(context, '应用内保存目录')),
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
                  title: Text(context.tr('按目标大小压缩 GIF', 'Compress GIFs to a target size')),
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
                    decoration: InputDecoration(
                      labelText: context.tr('单个 GIF 目标大小（MB）', 'Target size per GIF (MB)'),
                      helperText: context.tr(
                        '支持 5 / 10 / 20 MB 或自定义大小',
                        'Choose 5, 10, 20 MB or a custom size',
                      ),
                    ),
                  ),
              ],
            ),
          ),
        if (!isCollection(widget.info) &&
            widget.info.text('mediaKind') != 'ANIMATED_GIF' &&
            widget.options.text('contentType', widget.config.text('defaultContentType')) == 'VIDEO_SUBS')
          SurfaceCard(
            child: Column(
              children: [
                TextField(
                  controller: languages,
                  decoration: InputDecoration(
                    labelText: localizedLabel(context, '字幕语言'),
                    helperText: context.tr('以逗号分隔，例如 zh-Hans,en', 'Separate with commas, e.g. zh-Hans,en'),
                  ),
                ),
                ListTile(
                  contentPadding: EdgeInsets.zero,
                  title: Text(localizedLabel(context, '将字幕嵌入视频')),
                  trailing: CommonSwitch(
                    value: widget.options.flag('subtitleEmbed', widget.config.flag('subtitleEmbed', true)),
                    onChanged: (v) => setState(() => widget.options['subtitleEmbed'] = v),
                  ),
                ),
                if (widget.options.flag('subtitleEmbed', widget.config.flag('subtitleEmbed', true)))
                  ListTile(
                    contentPadding: EdgeInsets.zero,
                    title: Text(localizedLabel(context, '同时保留独立字幕文件')),
                    trailing: CommonSwitch(
                      value: widget.options.flag('subtitleDownload', widget.config.flag('subtitleDownload')),
                      onChanged: (v) => setState(() => widget.options['subtitleDownload'] = v),
                    ),
                  )
                else
                  Text(context.tr('字幕将单独保存。', 'Subtitles will be saved separately.')),
              ],
            ),
          ),
      ],
    ),
  );
}
