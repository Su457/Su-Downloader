import 'package:flutter_test/flutter_test.dart';

import 'widget_test.dart' show FakeApi, openApp;

void main() {
  testWidgets('duplicate offers existing files and still enqueues directly', (
    tester,
  ) async {
    final api = FakeApi();
    const duplicate = {
      'source': 'history',
      'historyId': 42,
      'downloadTime': '2026-10-21 10:15:00',
      'quality': '720',
      'recordedEdge': 720,
      'fileSize': 1572864,
      'fileExists': true,
      'savePath': '/downloads/clip.mp4',
      'canUpgradeQuality': false,
    };
    api.parsing.value = {
      'generation': 3,
      'url': 'https://v.douyin.com/abc/',
      'parsed': {'title': '视频预览', 'site': 'Douyin', 'mediaKind': 'VIDEO'},
      'duplicate': duplicate,
    };
    await openApp(tester, api);
    await tester.tap(find.text('解析完成，继续选择下载内容'));
    await tester.pumpAndSettle();
    await tester.drag(find.text('选择下载内容').first, const Offset(0, -320));
    await tester.pumpAndSettle();
    expect(find.text('该作品已经下载过'), findsOneWidget);
    expect(find.text('2026-10-21 10:15:00'), findsOneWidget);
    expect(find.text('720p'), findsWidgets);
    expect(find.text('1.5 MB'), findsOneWidget);
    expect(find.text('本地文件存在'), findsOneWidget);
    expect(find.text('仍然下载'), findsOneWidget);
    for (final (label, action) in [('查看已有文件', 'open'), ('打开目录', 'folder')]) {
      await tester.ensureVisible(find.text(label));
      await tester.pumpAndSettle();
      await tester.tap(find.text(label));
      await tester.pumpAndSettle();
      expect(api.calls.last.$1, 'historyAction');
      expect(api.calls.last.$2, {'id': 42, 'action': action});
    }
    api.parsing.value = {
      ...api.parsing.value,
      'duplicate': {...duplicate, 'fileExists': false},
    };
    await tester.pumpAndSettle();
    expect(find.text('本地文件已移除'), findsOneWidget);
    expect(find.text('查看已有文件'), findsNothing);
    expect(find.text('打开目录'), findsNothing);
    api.parsing.value = {
      ...api.parsing.value,
      'duplicate': {'source': 'queue', 'status': 'paused'},
    };
    await tester.pumpAndSettle();
    expect(find.text('该作品已在下载队列中'), findsOneWidget);
    expect(find.text('已暂停'), findsOneWidget);
    await tester.tap(find.text('仍然下载'));
    await tester.pumpAndSettle();
    expect(api.calls.last.$1, 'enqueue');
    expect(api.calls.last.$2['generation'], 3);
  });
}
