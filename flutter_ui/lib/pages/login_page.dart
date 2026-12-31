import 'package:flutter/foundation.dart' show Factory;
import 'package:flutter/gestures.dart' show EagerGestureRecognizer;
import 'package:flutter/services.dart';

import '../app_widgets.dart';

class LoginPickerPage extends StatefulWidget {
  const LoginPickerPage({
    super.key,
    required this.api,
    this.focusClear = false,
  });
  final bool focusClear;
  final NativeApi api;
  @override
  State<LoginPickerPage> createState() => _LoginPickerPageState();
}

class _LoginPickerPageState extends State<LoginPickerPage> {
  List<Data> sites = [];
  bool busy = true;
  final custom = TextEditingController();
  final scroll = ScrollController();
  bool revealed = false;
  @override
  void dispose() {
    scroll.dispose();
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
    if (widget.focusClear && !revealed) {
      revealed = true;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted && scroll.hasClients) {
          scroll.jumpTo(scroll.position.maxScrollExtent);
        }
      });
    }
  }

  Future<void> clearAll() async {
    if (!await confirm(
          context,
          context.tr('清除所有登录凭证？', 'Clear all sign-in credentials?'),
          context.tr(
            '将清除所有站点的本机凭证，并尝试退出内置浏览器中的登录。已下载文件会保留。',
            'Clear all local credentials and try to sign out in the built-in browser. Downloaded files will be kept.',
          ),
          accept: context.tr('清除', 'Clear'),
          destructive: true,
        ) ||
        !mounted) {
      return;
    }
    setState(() => busy = true);
    await perform(context, () => widget.api.call<Object?>('clearCookies'));
    if (mounted) await load();
  }

  String? get loginWarning {
    int count(String status) =>
        sites.where((row) => row.text('status') == status).length;
    final messages = [
      if (count('expired') > 0)
        context.tr('${count('expired')} 个已过期', '${count('expired')} expired'),
      if (count('expiring') > 0)
        context.tr(
          '${count('expiring')} 个即将到期',
          '${count('expiring')} expiring soon',
        ),
    ];
    return messages.isEmpty ? null : messages.join(' · ');
  }

  Future<void> openSite(Data site) async {
    await BaseNavigator.push(context, LoginPage(site: site));
    if (mounted) await load();
  }

  Future<void> clearSite(Data site) async {
    final name = siteLabel(context, site.text('name'));
    if (!await confirm(
          context,
          context.tr('清除 $name 的凭证？', 'Clear credentials for $name?'),
          context.tr(
            '将清除该站点的本机凭证，并尝试退出内置浏览器中的登录。其他站点和下载文件不受影响。',
            'This clears local credentials for this site and tries to sign out in the built-in browser. Other sites and downloads are unaffected.',
          ),
          accept: context.tr('清除', 'Clear'),
          destructive: true,
        ) ||
        !mounted) {
      return;
    }
    setState(() => busy = true);
    final complete = await perform(
      context,
      () => widget.api.call<bool>('clearSiteCookies', {
        'site': site.text('name'),
      }),
    );
    if (!mounted) return;
    if (complete != null) {
      showAppNotice(
        context,
        complete
            ? context.tr('已清除 $name 的凭证', 'Cleared credentials for $name')
            : context.tr(
                '已清除 $name 的本机凭证。网页可能仍保持登录，请在站内确认。',
                'Cleared local credentials for $name. Check the site to see if you are still signed in.',
              ),
        glyph: complete ? AppGlyphs.checkCircle : AppGlyphs.info,
      );
    }
    await load();
  }

  @override
  Widget build(BuildContext context) => CommonScaffold(
    title: localizedLabel(context, '账号与登录'),
    iconActions: [
      IconButtonData(
        glyph: AppGlyphs.refresh,
        tooltip: context.tr('重新检查凭证', 'Recheck credentials'),
        onPressed: busy ? null : load,
      ),
    ],
    body: Builder(
      builder: (context) => SingleChildScrollView(
        controller: scroll,
        keyboardDismissBehavior: ScrollViewKeyboardDismissBehavior.onDrag,
        padding: EdgeInsets.fromLTRB(
          16,
          context.contentTopPadding,
          16,
          24 + context.bottomInset,
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          spacing: 10,
          children: [
            if (loginWarning case final message?)
              Text(
                message,
                style: AppTextStyle.footnote
                    .of(context)
                    .copyWith(color: context.colorScheme.error),
              ),
            SurfaceCard(
              child: Row(
                spacing: 12,
                children: [
                  Expanded(
                    child: TextField(
                      controller: custom,
                      keyboardType: TextInputType.url,
                      decoration: InputDecoration(
                        labelText: context.tr('自定义站点', 'Custom site'),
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
                    child: Text(context.tr('打开', 'Open')),
                  ),
                ],
              ),
            ),
            Text(
              context.tr(
                '点击站点登录或更新凭证。这里只检查本机记录，实际登录状态以站点为准。',
                'Tap a site to sign in or refresh credentials. This check uses local records. Check the site to confirm your sign-in status.',
              ),
              style: AppTextStyle.footnote.of(context),
            ),
            if (busy) const AppProgressBar(),
            if (!busy && sites.isEmpty)
              TextButton(
                onPressed: load,
                child: Text(
                  context.tr('读取失败，重新检查', 'Could not load sites. Check again.'),
                ),
              ),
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
                        tooltip: context.tr(
                          '清除 ${site.text('name')} 的凭证',
                          'Clear credentials for ${siteLabel(context, site.text('name'))}',
                        ),
                        icon: const GlyphIcon(AppGlyphs.delete),
                        onPressed: busy ? null : () => clearSite(site),
                      ),
                    const GlyphIcon(AppGlyphs.chevronForward),
                  ],
                ),
              ),
            generateSection(
              title: context.tr('凭证管理', 'Credentials'),
              items: [
                ListItem(
                  title: Text(
                    localizedLabel(context, '清除所有登录凭证'),
                    style: TextStyle(color: context.colorScheme.error),
                  ),
                  leading: GlyphIcon(
                    AppGlyphs.delete,
                    color: context.colorScheme.error,
                  ),
                  onTap: busy ? null : clearAll,
                ),
              ],
              footer: context.tr(
                '登录凭证仅保存在本机。',
                'Credentials are stored only on this device.',
              ),
            ),
          ],
        ),
      ),
    ),
  );
}

String? _sitePurpose(BuildContext context, Data site) {
  if (site.flag('custom')) return null;
  return switch (site.text('name')) {
    '抖音' => context.tr(
      '解锁高清优先 1080p / 2K / 4K 画质，减少网页验证',
      'Unlocks 1080p / 2K / 4K in HD mode and reduces verification',
    ),
    'Bilibili' => context.tr(
      '解锁 1080p 高码率与 4K 视频画质',
      'Unlocks high-bitrate 1080p and 4K video quality',
    ),
    'YouTube' => context.tr(
      '通过身份校验，访问受限视频',
      'Passes sign-in checks for restricted videos',
    ),
    'X' => context.tr(
      '访问需登录可见的帖子与媒体',
      'Accesses sign-in-only posts and media',
    ),
    '小红书' => context.tr(
      '访问需登录可见的图文与实况作品',
      'Accesses sign-in-only notes and Live Photos',
    ),
    _ => null,
  };
}

class _SiteStatus extends StatelessWidget {
  const _SiteStatus({required this.site});
  final Data site;

  @override
  Widget build(BuildContext context) {
    final colors = context.colorScheme;
    final (text, color, glyph) = switch (site.text('status')) {
      'expired' => (context.tr('凭证已过期', 'Credentials expired'), colors.error, AppGlyphs.warning),
      'incomplete' => (context.tr('凭证不完整', 'Incomplete credentials'), colors.error, AppGlyphs.warning),
      'expiring' => (context.tr('7 天内到期', 'Expires within 7 days'), colors.tertiary, AppGlyphs.clock),
      'valid' => (context.tr('本地检查通过', 'Local check passed'), colors.primary, AppGlyphs.checkCircle),
      'unverified' => (context.tr('已保存，未验证', 'Saved, unverified'), colors.onSurfaceVariant, AppGlyphs.info),
      _ => (context.tr('尚未登录', 'Not signed in'), colors.onSurfaceVariant, AppGlyphs.lockOpen),
    };
    final seconds = site.number('expiresAt');
    final date = seconds > 0 && seconds <= 8640000000000
        ? DateTime.fromMillisecondsSinceEpoch(seconds * 1000)
        : null;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      spacing: 5,
      children: [
        Text(siteLabel(context, site.text('name')), style: AppTextStyle.headline.of(context)),
        if (_sitePurpose(context, site) case final purpose?)
          Text(
            purpose,
            style: AppTextStyle.caption1
                .of(context)
                .copyWith(color: colors.onSurfaceVariant),
          ),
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
            context.tr(
              '到期时间 ${date.toString().substring(0, 16)}',
              'Expires ${date.toString().substring(0, 16)}',
            ),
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
    title: siteLabel(context, widget.site.text('name')),
    iconActions: [
      IconButtonData(
        glyph: AppGlyphs.refresh,
        tooltip: context.tr('刷新网页', 'Reload page'),
        onPressed: channel == null
            ? null
            : () =>
                  perform(context, () => channel!.invokeMethod<void>('reload')),
      ),
    ],
    confirmationAction: IconButtonData(
      glyph: AppGlyphs.check,
      tooltip: state.flag('saving') ? context.tr('正在保存', 'Saving') : context.tr('保存登录凭证', 'Save credentials'),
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
                    ? context.tr('登录凭证已保存', 'Credentials saved')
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
