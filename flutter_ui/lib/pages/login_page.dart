import 'package:flutter/foundation.dart' show Factory;
import 'package:flutter/gestures.dart' show EagerGestureRecognizer;
import 'package:flutter/services.dart';

import '../app_widgets.dart';

class LoginPickerPage extends StatefulWidget {
  const LoginPickerPage({super.key, required this.api});
  final NativeApi api;
  @override
  State<LoginPickerPage> createState() => _LoginPickerPageState();
}

class _LoginPickerPageState extends State<LoginPickerPage> {
  List<Data> sites = [];
  bool busy = true;
  final custom = TextEditingController();
  @override
  void dispose() {
    custom.dispose();
    super.dispose();
  }

  @override
  void initState() {
    super.initState();
    load();
  }

  Future<void> load() async {
    if (!busy) setState(() => busy = true);
    final result = await perform(
      context,
      () => widget.api.call<Object?>('loginSites'),
    );
    if (!mounted) return;
    setState(() {
      if (result != null) sites = rowsOf(result);
      busy = false;
    });
  }

  Future<void> openSite(Data site) async {
    await BaseNavigator.push(context, LoginPage(site: site));
    if (mounted) await load();
  }

  Future<void> clearSite(Data site) async {
    final name = site.text('name');
    if (!await confirm(
          context,
          '清除 $name 的凭证？',
          '将清除该站点的本机凭证，并尝试退出内置浏览器中的登录。其他站点和下载文件不受影响。',
          accept: '清除',
          destructive: true,
        ) ||
        !mounted) {
      return;
    }
    setState(() => busy = true);
    final complete = await perform(
      context,
      () => widget.api.call<bool>('clearSiteCookies', {'site': name}),
    );
    if (!mounted) return;
    if (complete != null) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            complete ? '已清除 $name 的凭证' : '已清除 $name 的本机凭证。网页可能仍保持登录，请在站内确认。',
          ),
        ),
      );
    }
    await load();
  }

  @override
  Widget build(BuildContext context) => CommonScaffold(
    title: '登录账号',
    iconActions: [
      IconButtonData(
        glyph: AppGlyphs.refresh,
        tooltip: '重新检查凭证',
        onPressed: busy ? null : load,
      ),
    ],
    body: AppList(
      children: [
        SurfaceCard(
          child: Row(
            spacing: 12,
            children: [
              Expanded(
                child: TextField(
                  controller: custom,
                  keyboardType: TextInputType.url,
                  decoration: const InputDecoration(
                    labelText: '自定义站点',
                    hintText: 'https://example.com',
                  ),
                ),
              ),
              TextButton(
                onPressed: busy
                    ? null
                    : () {
                        final raw = custom.text.trim();
                        final uri = Uri.tryParse(
                          raw.contains('://') ? raw : 'https://$raw',
                        );
                        if (uri == null ||
                            !['http', 'https'].contains(uri.scheme) ||
                            uri.host.isEmpty) {
                          return;
                        }
                        openSite({'name': uri.host, 'url': uri.toString()});
                      },
                child: const Text('打开'),
              ),
            ],
          ),
        ),
        Text(
          '点击站点登录或更新凭证。这里只检查本机记录，实际登录状态以站点为准。',
          style: AppTextStyle.footnote.of(context),
        ),
        if (busy) const LinearProgressIndicator(),
        if (!busy && sites.isEmpty)
          TextButton(onPressed: load, child: const Text('读取失败，重新检查')),
        for (final site in sites)
          SurfaceCard(
            onTap: busy
                ? null
                : () => openSite({
                    ...site,
                    if (site.flag('custom'))
                      'url': 'https://${site.text('domain')}/',
                  }),
            child: Row(
              spacing: 8,
              children: [
                Expanded(child: _SiteStatus(site: site)),
                if (site.text('status') != 'missing')
                  IconButton(
                    tooltip: '清除 ${site.text('name')} 的凭证',
                    icon: const GlyphIcon(AppGlyphs.delete),
                    onPressed: busy ? null : () => clearSite(site),
                  ),
                const GlyphIcon(AppGlyphs.chevronForward),
              ],
            ),
          ),
      ],
    ),
  );
}

class _SiteStatus extends StatelessWidget {
  const _SiteStatus({required this.site});
  final Data site;

  @override
  Widget build(BuildContext context) {
    final colors = context.colorScheme;
    final (text, color, glyph) = switch (site.text('status')) {
      'expired' => ('凭证已过期', colors.error, AppGlyphs.warning),
      'incomplete' => ('凭证不完整', colors.error, AppGlyphs.warning),
      'expiring' => ('7 天内到期', colors.tertiary, AppGlyphs.clock),
      'valid' => ('本地检查通过', colors.primary, AppGlyphs.checkCircle),
      'unverified' => ('已保存，未验证', colors.onSurfaceVariant, AppGlyphs.info),
      _ => ('尚未登录', colors.onSurfaceVariant, AppGlyphs.lockOpen),
    };
    final seconds = site.number('expiresAt');
    final date = seconds > 0 && seconds <= 8640000000000
        ? DateTime.fromMillisecondsSinceEpoch(seconds * 1000)
        : null;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      spacing: 5,
      children: [
        Text(site.text('name'), style: AppTextStyle.headline.of(context)),
        Row(
          spacing: 5,
          children: [
            GlyphIcon(glyph, color: color, size: 16),
            Flexible(
              child: Text(
                text,
                style: AppTextStyle.footnote.of(context).copyWith(color: color),
              ),
            ),
          ],
        ),
        if (date != null && site.text('status') != 'incomplete')
          Text(
            '到期时间 ${date.toString().substring(0, 16)}',
            style: AppTextStyle.caption1
                .of(context)
                .copyWith(color: colors.onSurfaceVariant),
          ),
      ],
    );
  }
}

class LoginPage extends StatefulWidget {
  const LoginPage({super.key, required this.site});
  final Data site;
  @override
  State<LoginPage> createState() => _LoginPageState();
}

class _LoginPageState extends State<LoginPage> {
  MethodChannel? channel;
  Data state = {};
  bool closing = false;
  void created(int id) {
    channel = MethodChannel('com.su.downloader/login/$id');
    channel!.setMethodCallHandler((call) async {
      if (!mounted || call.method != 'state') return;
      setState(() => state = dataOf(call.arguments));
      if (state.flag('saved') && !closing) {
        closing = true;
        await Future<void>.delayed(const Duration(milliseconds: 700));
        if (mounted && ModalRoute.of(context)?.isCurrent == true) {
          Navigator.of(context).pop();
        }
      }
    });
    channel!.invokeMethod<void>('ready');
  }

  @override
  void dispose() {
    channel?.setMethodCallHandler(null);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => CommonScaffold(
    title: widget.site.text('name'),
    iconActions: [
      IconButtonData(
        glyph: AppGlyphs.refresh,
        tooltip: '刷新网页',
        onPressed: channel == null
            ? null
            : () =>
                  perform(context, () => channel!.invokeMethod<void>('reload')),
      ),
    ],
    confirmationAction: IconButtonData(
      glyph: AppGlyphs.check,
      tooltip: state.flag('saving') ? '正在保存' : '保存登录凭证',
      onPressed: channel == null || state.flag('saving')
          ? null
          : () => perform(context, () => channel!.invokeMethod<void>('save')),
    ),
    body: Padding(
      padding: EdgeInsets.only(top: context.contentTopPadding),
      child: Column(
        children: [
          if (state.flag('saved') || state.text('error').isNotEmpty)
            Padding(
              padding: const EdgeInsets.all(12),
              child: Text(
                state.flag('saved')
                    ? '登录凭证已保存'
                    : state.text('error'),
                style: TextStyle(
                  color: state.flag('saved')
                      ? context.colorScheme.primary
                      : context.colorScheme.error,
                ),
              ),
            ),
          Expanded(
            child: AndroidView(
              viewType: 'com.su.downloader/login',
              // 网页中的拖动和双指缩放优先交给 WebView，避免触发整页右滑返回。
              gestureRecognizers: const {
                Factory<EagerGestureRecognizer>(EagerGestureRecognizer.new),
              },
              creationParams: {
                'site': widget.site.text('name'),
                'url': widget.site.text('url'),
              },
              creationParamsCodec: const StandardMessageCodec(),
              onPlatformViewCreated: created,
            ),
          ),
        ],
      ),
    ),
  );
}
