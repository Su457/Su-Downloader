import 'package:flutter/services.dart' show PlatformException, SystemNavigator;

import '../app_widgets.dart';
import 'new_task_sheet.dart';

/// The only root route in the transparent Android share activity.
class SharePage extends StatefulWidget {
  const SharePage({super.key, required this.api});
  static const route = '/share';
  final NativeApi api;

  @override
  State<SharePage> createState() => _SharePageState();
}

class _SharePageState extends State<SharePage> with SingleTickerProviderStateMixin {
  late final _animation = BottomSheet.createAnimationController(this);
  bool _busy = false;
  bool _closing = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    if (!widget.api.share.value.flag('accepted')) _animation.forward();
    widget.api.share.addListener(_onInitialShare);
    _onInitialShare();
  }

  List<String> get _urls => (widget.api.share.value['urls'] as List? ?? const [])
      .whereType<String>()
      .toSet()
      .toList();

  void _onInitialShare() {
    final api = widget.api;
    if (api.share.value.isEmpty) return;
    api.share.removeListener(_onInitialShare);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || _closing || _busy) return;
      final share = api.share.value;
      if (share.flag('accepted')) {
        _finish();
        return;
      }
      final mode = share.text(
        'mode',
        share.text('shareMode', api.settings.value.text('shareMode')),
      );
      final urls = _urls;
      if (mode == 'preview' && urls.length == 1) {
        _submit(urls.single, preview: true);
      }
    });
  }

  @override
  void dispose() {
    widget.api.share.removeListener(_onInitialShare);
    _animation.dispose();
    super.dispose();
  }

  Future<void> _finish() async {
    if (_closing) return;
    _closing = true;
    try {
      await widget.api.call<void>('closeShare');
    } on PlatformException {
      await SystemNavigator.pop();
    }
  }

  void _dismiss() {
    if (!_busy) _finish();
  }

  Future<void> _submit(String url, {bool preview = false}) => _run(() async {
    final api = widget.api;
    if (!preview) {
      return await api.call<bool>('shareDownload', {'url': url}) == true;
    }
    await api.call<void>('parse', {'url': url, 'autoDownload': false});
    if (!mounted) return false;
    final added = await showSheet<bool>(
      context: context,
      props: const SheetProps(detents: [.9]),
      builder: (_) => NewTaskSheet(api: api, sharedUrl: url),
    );
    if (added != true && !api.share.value.flag('accepted')) {
      await api.call<void>('cancelParse');
      return false;
    }
    return true;
  }, preview: preview);

  Future<void> _downloadAll(List<String> urls) => _run(() async {
    final count = await widget.api.call<int>('shareDownloadAll', {'urls': urls});
    return count != null && count > 0;
  });

  Future<void> _run(Future<bool> Function() submit, {bool preview = false}) async {
    if (_busy || _closing) return;
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      if (await submit()) {
        if (mounted) await _finish();
      } else if (mounted && !preview) {
        _error = context.tr('未能接收下载任务，请重试。', 'Could not accept the download. Try again.');
      }
    } on PlatformException catch (error) {
      if (!mounted) return;
      _error = error.message ?? context.tr('暂时无法开始下载，请重试。', 'Could not start the download. Try again.');
    } finally {
      if (mounted && !_closing) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final scheme = context.colorScheme;
    return PopScope(
      canPop: false,
      onPopInvokedWithResult: (didPop, _) {
        if (!didPop) _dismiss();
      },
      child: Scaffold(
        backgroundColor: Colors.transparent,
        body: Stack(
          children: [
            ModalBarrier(
              color: scheme.scrim.withValues(alpha: .32),
              dismissible: !_busy,
              onDismiss: _dismiss,
              semanticsLabel: context.tr('关闭', 'Close'),
            ),
            SafeArea(
              bottom: false,
              child: Align(
                alignment: Alignment.bottomCenter,
                child: AnimatedBuilder(
                  animation: _animation,
                  builder: (context, child) => FractionalTranslation(
                    translation: Offset(0, 1 - _animation.value),
                    child: child,
                  ),
                  child: BottomSheet(
                    animationController: _animation,
                    onClosing: _dismiss,
                    enableDrag: !_busy,
                    showDragHandle: true,
                    backgroundColor: scheme.surface,
                    constraints: const BoxConstraints(maxWidth: 560),
                    builder: (_) => ListenableBuilder(
                      listenable: Listenable.merge([
                        widget.api.share,
                        widget.api.connectionError,
                      ]),
                      builder: (context, _) => _panel(context),
                    ),
                  ),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _panel(BuildContext context) {
    final api = widget.api;
    final share = api.share.value;
    final urls = _urls;
    final style = Theme.of(context).textTheme;
    final scheme = context.colorScheme;
    return SafeArea(
      top: false,
      child: SingleChildScrollView(
        padding: const EdgeInsets.fromLTRB(20, 0, 20, 12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          mainAxisSize: MainAxisSize.min,
          children: [
            Row(
              spacing: 10,
              children: [
                DecoratedBox(
                  decoration: BoxDecoration(
                    color: scheme.primary,
                    borderRadius: BorderRadius.circular(12),
                  ),
                  child: Padding(
                    padding: const EdgeInsets.all(8),
                    child: GlyphIcon(AppGlyphs.arrowDown, color: scheme.onPrimary),
                  ),
                ),
                Expanded(child: Text('Su Downloader', style: style.titleMedium)),
                IconButton(
                  onPressed: _busy ? null : _dismiss,
                  tooltip: context.tr('关闭', 'Close'),
                  icon: const GlyphIcon(AppGlyphs.close),
                ),
              ],
            ),
            const SizedBox(height: 12),
            if (share.flag('accepted'))
              Text(context.tr('已接收下载任务', 'Download accepted'))
            else if (api.connectionError.value != null && share.isEmpty) ...[
              Text(context.tr(
                '无法读取分享内容，请重试。',
                'Could not read the shared content. Try again.',
              )),
              TextButton(onPressed: api.start, child: Text(context.tr('重试', 'Retry'))),
            ] else if (urls.isEmpty) ...[
              Text(context.tr('未找到作品链接', 'No link found'), style: style.titleLarge),
              const SizedBox(height: 6),
              Text(context.tr(
                '请在原应用中选择「分享链接」，再发送给 Su Downloader。',
                'Choose Share link in the original app and send it to Su Downloader.',
              )),
              TextButton(onPressed: _dismiss, child: Text(context.tr('返回', 'Back'))),
            ] else ...[
              if (urls.length == 1)
                _Summary(url: urls.single, directory: share.text('directory'), config: api.settings.value)
              else ...[
                Text(context.tr('要下载哪个链接？', 'Which link do you want to download?'), style: style.titleLarge),
                const SizedBox(height: 8),
                FilledButton.icon(
                  onPressed: _busy ? null : () => _downloadAll(urls),
                  icon: const GlyphIcon(AppGlyphs.cloudDownload),
                  label: Text(context.tr(
                    '全部按默认设置下载（${urls.length} 条）',
                    'Download all with defaults (${urls.length})',
                  )),
                  style: FilledButton.styleFrom(minimumSize: const Size(0, 48)),
                ),
                const SizedBox(height: 8),
                for (final url in urls)
                  ListTile(
                    contentPadding: EdgeInsets.zero,
                    title: Text(Uri.parse(url).host),
                    subtitle: Text(
                      Uri.parse(url).path,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                    ),
                    trailing: const GlyphIcon(AppGlyphs.chevronForward),
                    onTap: _busy ? null : () => _submit(url, preview: true),
                  ),
              ],
              if (!share.flag('notifications', true))
                Padding(
                  padding: const EdgeInsets.only(bottom: 12),
                  child: Text(context.tr(
                    '通知未开启，可在 Su Downloader 中查看进度。',
                    'Notifications are off. Check progress in Su Downloader.',
                  )),
                ),
              if (_error != null)
                Padding(
                  padding: const EdgeInsets.only(bottom: 12),
                  child: Text(_error!, style: TextStyle(color: scheme.error)),
                ),
              if (urls.length == 1) ...[
                FilledButton.icon(
                  onPressed: _busy ? null : () => _submit(urls.single),
                  icon: const GlyphIcon(AppGlyphs.cloudDownload),
                  label: Text(context.tr('下载并返回', 'Download and return')),
                  style: FilledButton.styleFrom(minimumSize: const Size(0, 48)),
                ),
                const SizedBox(height: 6),
                TextButton(
                  onPressed: _busy ? null : () => _submit(urls.single, preview: true),
                  child: Text(context.tr('先预览，选择下载内容', 'Preview and choose content')),
                ),
              ] else
                TextButton(onPressed: _busy ? null : _dismiss, child: Text(context.tr('取消', 'Cancel'))),
            ],
          ],
        ),
      ),
    );
  }
}

class _Summary extends StatelessWidget {
  const _Summary({required this.url, required this.directory, required this.config});
  final String url;
  final String directory;
  final Data config;

  @override
  Widget build(BuildContext context) {
    final host = Uri.parse(url).host;
    final title = switch (host) {
      'v.douyin.com' || 'www.douyin.com' || 'douyin.com' => context.tr('抖音作品链接', 'Douyin link'),
      'xhslink.com' || 'xhslink.cn' || 'www.xiaohongshu.com' => context.tr('小红书作品链接', 'Xiaohongshu link'),
      'b23.tv' || 'www.bilibili.com' => context.tr('哔哩哔哩作品链接', 'Bilibili link'),
      'x.com' || 'twitter.com' => context.tr('X 作品链接', 'X link'),
      'youtu.be' || 'www.youtube.com' => context.tr('YouTube 作品链接', 'YouTube link'),
      _ => context.tr('作品链接', 'Media link'),
    };
    final audio = ['AUDIO', 'MP3'].contains(config.text('defaultContentType'));
    final format = config.text('defaultFormat', 'mp4').toUpperCase();
    final quality = config.text('defaultQuality', 'best');
    final preference = audio
        ? (format == 'FLAC' ? 'FLAC' : 'MP3')
        : '${quality == 'best' ? localizedLabel(context, '自动最佳') : '${quality}p'} · ${['MP4', 'MKV', 'WEBM'].contains(format) ? format : 'MP4'}';
    final scheme = context.colorScheme;
    final style = Theme.of(context).textTheme;
    Widget row(String label, String value) => Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      spacing: 14,
      children: [
        Text(label),
        Expanded(child: Text(value, textAlign: TextAlign.end, style: TextStyle(color: scheme.onSurfaceVariant))),
      ],
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(title, style: style.titleLarge),
        Text(host, style: style.bodyMedium?.copyWith(color: scheme.onSurfaceVariant)),
        Padding(
          padding: const EdgeInsets.symmetric(vertical: 16),
          child: SurfaceCard(
            child: Column(
              children: [
                row(audio ? context.tr('音频偏好', 'Audio settings') : context.tr('视频偏好', 'Video settings'), preference),
                const Divider(height: 24),
                row(context.tr('保存位置', 'Save location'), shareDirectoryLabel(context, directory)),
              ],
            ),
          ),
        ),
      ],
    );
  }
}
