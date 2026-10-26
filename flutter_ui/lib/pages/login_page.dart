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
    final result = await perform(
      context,
      () => widget.api.call<Object?>('loginSites'),
    );
    if (mounted) setState(() => sites = rowsOf(result));
  }

  @override
  Widget build(BuildContext context) => CommonScaffold(
    title: '登录账号',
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
                onPressed: () {
                  final raw = custom.text.trim();
                  final uri = Uri.tryParse(
                    raw.contains('://') ? raw : 'https://$raw',
                  );
                  if (uri == null ||
                      !['http', 'https'].contains(uri.scheme) ||
                      uri.host.isEmpty) {
                    return;
                  }
                  BaseNavigator.push(
                    context,
                    LoginPage(site: {'name': uri.host, 'url': uri.toString()}),
                  );
                },
                child: const Text('打开'),
              ),
            ],
          ),
        ),
        const SurfaceCard(
          child: Text('选择站点，在网页中完成登录。登录凭证自动保存在本机，也可点击右上角手动保存。'),
        ),
        for (final site in sites)
          SurfaceCard(
            onTap: () async {
              await BaseNavigator.push(context, LoginPage(site: site));
              if (mounted) load();
            },
            child: ListTile(
              contentPadding: EdgeInsets.zero,
              title: Text(site.text('name')),
              subtitle: Text(site.flag('saved') ? '已保存登录凭证' : '尚未登录'),
              trailing: const GlyphIcon(AppGlyphs.chevronForward),
            ),
          ),
      ],
    ),
  );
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
        await Future<void>.delayed(const Duration(milliseconds: 1100));
        if (mounted) Navigator.of(context).pop();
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
        onPressed: () =>
            perform(context, () => channel!.invokeMethod<void>('reload')),
      ),
    ],
    confirmationAction: IconButtonData(
      glyph: AppGlyphs.check,
      tooltip: state.flag('saving') ? '正在保存' : '保存登录凭证',
      onPressed: state.flag('saving')
          ? null
          : () => perform(context, () => channel!.invokeMethod<void>('save')),
    ),
    body: Padding(
      padding: EdgeInsets.only(top: context.contentTopPadding),
      child: Column(
        children: [
          if (state.flag('saved') ||
              state.text('error').isNotEmpty ||
              state.flag('autoFailed'))
            Padding(
              padding: const EdgeInsets.all(12),
              child: Text(
                state.flag('saved')
                    ? '登录凭证已保存'
                    : state.text('error').isNotEmpty
                    ? state.text('error')
                    : '自动获取未完成，请登录后点击右上角保存。',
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
