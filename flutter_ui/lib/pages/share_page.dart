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
      } else if (!preview) {
        _error = '未能接收下载任务，请重试。';
      }
    } on PlatformException catch (error) {
      _error = error.message ?? '暂时无法开始下载，请重试。';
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
              semanticsLabel: '关闭',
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
                  tooltip: '关闭',
                  icon: const GlyphIcon(AppGlyphs.close),
                ),
              ],
            ),
            const SizedBox(height: 12),
            if (share.flag('accepted'))
              const Text('已接收下载任务')
            else if (api.connectionError.value != null && share.isEmpty) ...[
              const Text('无法读取分享内容，请重试。'),
              TextButton(onPressed: api.start, child: const Text('重试')),
            ] else if (urls.isEmpty) ...[
              Text('未找到作品链接', style: style.titleLarge),
              const SizedBox(height: 6),
              const Text('请在原应用中选择「分享链接」，再发送给 Su Downloader。'),
              TextButton(onPressed: _dismiss, child: const Text('返回')),
            ] else ...[
              if (urls.length == 1)
                _Summary(url: urls.single, directory: share.text('directory'), config: api.settings.value)
              else ...[
                Text('要下载哪个链接？', style: style.titleLarge),
                const SizedBox(height: 8),
                FilledButton.icon(
                  onPressed: _busy ? null : () => _downloadAll(urls),
                  icon: const GlyphIcon(AppGlyphs.cloudDownload),
                  label: Text('全部按默认设置下载（${urls.length} 条）'),
                  style: FilledButton.styleFrom(minimumSize: const Size(0, 48)),
                ),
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
                const Padding(
                  padding: EdgeInsets.only(bottom: 12),
                  child: Text('通知未开启，可在 Su Downloader 中查看进度。'),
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
                  label: const Text('下载并返回'),
                  style: FilledButton.styleFrom(minimumSize: const Size(0, 48)),
                ),
                TextButton(
                  onPressed: _busy ? null : () => _submit(urls.single, preview: true),
                  child: const Text('先预览，选择下载内容'),
                ),
              ] else
                TextButton(onPressed: _busy ? null : _dismiss, child: const Text('取消')),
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
      'v.douyin.com' || 'www.douyin.com' || 'douyin.com' => '抖音作品链接',
      'xhslink.com' || 'xhslink.cn' || 'www.xiaohongshu.com' => '小红书作品链接',
      'b23.tv' || 'www.bilibili.com' => '哔哩哔哩作品链接',
      'x.com' || 'twitter.com' => 'X 作品链接',
      'youtu.be' || 'www.youtube.com' => 'YouTube 作品链接',
      _ => '作品链接',
    };
    final audio = ['AUDIO', 'MP3'].contains(config.text('defaultContentType'));
    final format = config.text('defaultFormat', 'mp4').toUpperCase();
    final quality = config.text('defaultQuality', 'best');
    final preference = audio
        ? (format == 'FLAC' ? 'FLAC' : 'MP3')
        : '${quality == 'best' ? '自动最佳' : '${quality}p'} · ${['MP4', 'MKV', 'WEBM'].contains(format) ? format : 'MP4'}';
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
                row(audio ? '音频偏好' : '视频偏好', preference),
                const Divider(height: 24),
                row('保存位置', directory),
              ],
            ),
          ),
        ),
      ],
    );
  }
}
