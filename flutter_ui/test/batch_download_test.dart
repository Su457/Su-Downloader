import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/app_widgets.dart';
import 'package:flutter_ui/pages/new_task_sheet.dart';

import 'feedback_test.dart' show openNewTask;
import 'widget_test.dart' show FakeApi, openApp;

const first = 'https://b23.tv/A';
const second = 'https://example.com/b';
const third = 'https://youtu.be/C?sig=abc+123';
const paste = '分享 $first\n$second\n$first\n$third';

class _BatchApi extends FakeApi {
  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    calls.add((method, args));
    if (method == 'clipboard' && !args.flag('linkOnly')) return paste as T;
    if (method == 'extractLinks') {
      return [first, second, third].where(args.text('text').contains).toList() as T;
    }
    if (method == 'batchDownload') return (args['urls'] as List).length as T;
    return null;
  }
}

void main() {
  testWidgets('paste, remove and submit only the remaining links in order', (
    tester,
  ) async {
    final api = _BatchApi();
    api.settings.value = {...api.settings.value, 'defaultQuality': '720'};
    await openNewTask(tester, api);
    await tester.tap(find.text('粘贴'));
    await tester.pumpAndSettle();
    expect(api.calls.singleWhere((c) => c.$1 == 'extractLinks').$2['text'], paste);
    expect(find.text('批量链接模式（识别到 3 条不重复链接）'), findsOneWidget);
    expect(find.text('按默认设置直接下载'), findsNothing);
    await tester.drag(
      find.descendant(of: find.byType(NewTaskSheet), matching: find.text('新建下载')).first,
      const Offset(0, -320),
    );
    await tester.pumpAndSettle();
    final remove = find.byTooltip('移除第 2 条链接');
    if (remove.hitTestable().evaluate().isEmpty) {
      await tester.ensureVisible(remove);
      await tester.pumpAndSettle();
    }
    await tester.tap(remove);
    await tester.pumpAndSettle();
    expect(find.text('批量链接模式（识别到 2 条不重复链接）'), findsOneWidget);
    expect(find.text('example.com/b'), findsNothing);
    await tester.tap(find.text('批量解析并下载（2 条）'));
    await tester.pumpAndSettle();
    expect(api.calls.singleWhere((c) => c.$1 == 'batchDownload').$2, {
      'urls': [first, third],
      'options': {
        'contentType': 'VIDEO',
        'quality': '720',
        'format': 'mp4',
        'directory': 'Download/Su Downloader',
      },
    });
    expect(find.byType(NewTaskSheet), findsNothing);
    expect(api.calls.where((c) => c.$1 == 'parse'), isEmpty);
  });

  testWidgets('multiline editing returns to single-link controls after removal', (
    tester,
  ) async {
    final api = _BatchApi();
    await openNewTask(tester, api);
    final field = find.byType(TextField).hitTestable().first;
    await tester.tap(field);
    await tester.pumpAndSettle();
    await tester.enterText(field, '$first\n$second');
    await tester.pumpAndSettle();
    expect(api.calls.singleWhere((c) => c.$1 == 'extractLinks').$2['text'], '$first\n$second');
    expect(find.text('批量解析并下载（2 条）'), findsOneWidget);
    final remove = find.byTooltip('移除第 1 条链接');
    if (remove.hitTestable().evaluate().isEmpty) {
      await tester.ensureVisible(remove);
      await tester.pumpAndSettle();
    }
    await tester.tap(remove);
    await tester.pumpAndSettle();
    expect(tester.widget<TextField>(field).controller!.text, second);
    expect(find.text('解析并选择'), findsOneWidget);
    expect(find.text('按默认设置直接下载'), findsOneWidget);
    expect(find.textContaining('批量链接模式'), findsNothing);
  });

  testWidgets('batch snapshots drive progress, stop, failure details and clear', (
    tester,
  ) async {
    final api = _BatchApi();
    await openApp(tester, api);
    void snapshot(int revision, Data batch) => api.acceptSnapshot({
      'revision': revision,
      'settings': api.settings.value,
      'batch': batch,
    });
    snapshot(1, {
      'active': true,
      'total': 2,
      'completed': 1,
      'succeeded': 1,
      'failed': 0,
    });
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.text('批量解析中 1 / 2（成功 1 · 失败 0）'), findsOneWidget);
    await tester.tap(find.text('停止'));
    await tester.pump();
    expect(api.calls.where((c) => c.$1 == 'cancelBatch'), hasLength(1));
    snapshot(2, {
      'active': false,
      'total': 2,
      'completed': 2,
      'succeeded': 1,
      'failed': 1,
      'items': [
        {'url': first, 'status': 'enqueued'},
        {'url': second, 'status': 'failed', 'error': '链接已失效'},
      ],
    });
    await tester.pumpAndSettle();
    final summary = find.text('批量解析完成：1 条已入队 · 1 条失败');
    await tester.tap(summary);
    await tester.pumpAndSettle();
    expect(find.text('链接已失效'), findsOneWidget);
    expect(find.text(second), findsOneWidget);
    expect(find.text(first), findsNothing);
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    await tester.tap(find.text('关闭').hitTestable().first);
    await tester.pumpAndSettle();
    expect(api.calls.where((c) => c.$1 == 'clearBatch'), hasLength(1));
    snapshot(3, {});
    await tester.pumpAndSettle();
    expect(summary, findsNothing);
  });
}
