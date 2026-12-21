import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/app_widgets.dart';

import 'widget_test.dart' show FakeApi, openApp;

class _SiteApi extends FakeApi {
  final sites = <Data>[
    {'name': 'X', 'status': 'expired', 'expiresAt': 1700000000},
    {'name': 'Bilibili', 'status': 'expiring', 'expiresAt': 1800000000},
    {'name': 'YouTube', 'status': 'incomplete'},
    {'name': '抖音', 'status': 'valid'},
    {'name': '小红书', 'status': 'valid'},
    {
      'name': 'demo.example',
      'domain': 'demo.example',
      'status': 'unverified',
      'custom': true,
    },
  ];

  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    await super.call<T>(method, args);
    if (method == 'loginSites') return sites as T;
    if (method == 'clearSiteCookies') {
      final row = sites.singleWhere((s) => s['name'] == args['site']);
      row['status'] = 'missing';
      row.remove('expiresAt');
      return true as T;
    }
    return null;
  }
}

void main() {
  testWidgets('credential warnings, cancel, scoped clear and refresh', (
    tester,
  ) async {
    final api = _SiteApi();
    await openApp(tester, api);
    await tester.tap(find.text('设置').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('网络与登录'));
    await tester.pumpAndSettle();
    expect(find.text('1 个已过期 · 1 个即将到期'), findsOneWidget);
    expect(find.text('抖音自动获取 Cookie'), findsNothing);
    await tester.tap(find.text('登录账号与 Cookie'));
    await tester.pumpAndSettle();
    expect(find.text('凭证已过期'), findsOneWidget);
    expect(find.text('7 天内到期'), findsOneWidget);
    expect(find.text('凭证不完整'), findsOneWidget);
    expect(find.textContaining('到期时间'), findsNWidgets(2));
    await tester.tap(find.byTooltip('清除 X 的凭证'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('取消'));
    await tester.pumpAndSettle();
    expect(api.calls.where((c) => c.$1.startsWith('clear')), isEmpty);
    await tester.tap(find.byTooltip('清除 X 的凭证'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('清除').last);
    await tester.pumpAndSettle();
    expect(api.calls.where((c) => c.$1 == 'clearSiteCookies').single.$2, {
      'site': 'X',
    });
    expect(api.calls.where((c) => c.$1 == 'clearCookies'), isEmpty);
    expect(find.text('凭证已过期'), findsNothing);
    expect(find.text('7 天内到期'), findsOneWidget);
    await tester.drag(find.text('Bilibili'), const Offset(0, -420));
    await tester.pumpAndSettle();
    expect(find.text('demo.example'), findsOneWidget);
    expect(find.text('本地检查通过'), findsNWidgets(2));
    expect(find.text('已保存，未验证'), findsOneWidget);
    await tester.tap(find.byTooltip('重新检查凭证'));
    await tester.pumpAndSettle();
    expect(api.calls.last.$1, 'loginSites');
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(find.text('1 个即将到期'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
