import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/app_widgets.dart';

import 'widget_test.dart' show FakeApi, openApp;

class EnqueueApi extends FakeApi {
  @override
  Future<T?> call<T>(String method, [Data args = const {}]) async {
    calls.add((method, Map.of(args)));
    if (method == 'enqueue') return 'new-task' as T;
    return null;
  }
}

Future<void> openNewTask(WidgetTester tester, FakeApi api) async {
  await openApp(tester, api);
  await tester.tap(find.text('新建下载').hitTestable().first);
  await tester.pumpAndSettle();
}

void main() {
  testWidgets('normalized link returns to the field when parsing starts', (
    tester,
  ) async {
    final api = FakeApi();
    await openNewTask(tester, api);
    final field = find.byType(TextField).hitTestable().first;
    await tester.enterText(field, '分享文案 https://b23.tv/test 复制打开');
    await tester.tap(find.text('解析并选择'));
    await tester.pump();
    api.parsing.value = {
      'url': 'https://b23.tv/test',
      'generation': 2,
      'parsing': true,
    };
    await tester.pump(const Duration(milliseconds: 150));
    expect(
      tester.widget<TextField>(field).controller!.text,
      'https://b23.tv/test',
    );
    expect(find.byTooltip('停止解析'), findsOneWidget);
    api.parsing.value = {'url': 'https://b23.tv/test', 'generation': 2};
    await tester.pumpAndSettle();
  });

  testWidgets('live collection default reaches native enqueue as SMART', (
    tester,
  ) async {
    final api = EnqueueApi();
    api.parsing.value = {
      'generation': 3,
      'url': 'https://v.douyin.com/test',
      'parsed': {
        'title': '混合实况',
        'mediaKind': 'MIXED_GALLERY',
        'downloadBackend': 'DOUYIN_GALLERY',
        'imageCount': 2,
        'motionCount': 1,
      },
    };
    await openNewTask(tester, api);
    expect(find.text('2 张图片 · 1 张实况'), findsOneWidget);
    expect(find.text('预估 0 B'), findsNothing);
    await tester.tap(find.text('智能下载 2 项内容'));
    await tester.pumpAndSettle();
    final queued = api.calls.singleWhere((c) => c.$1 == 'enqueue').$2;
    expect(queued['generation'], 3);
    expect(dataOf(queued['options'])['gallerySelection'], 'SMART');
  });

  testWidgets('X mixed-media preview shows counts and no live-photo option', (
    tester,
  ) async {
    final api = EnqueueApi();
    api.parsing.value = {
      'generation': 4,
      'url': 'https://x.com/example/status/1',
      'parsed': {
        'title': '混合媒体',
        'mediaKind': 'MIXED_MEDIA',
        'downloadBackend': 'TWITTER_MEDIA',
        'imageCount': 3,
        'videoCount': 1,
      },
    };
    await openNewTask(tester, api);
    expect(find.text('3 张图片 · 1 个视频'), findsOneWidget);
    expect(find.text('全部图片和视频'), findsOneWidget);
    expect(find.text('实况照片'), findsNothing);
    await tester.tap(find.text('下载全部 4 项内容'));
    await tester.pumpAndSettle();
    expect(
      dataOf(
        api.calls.singleWhere((c) => c.$1 == 'enqueue').$2['options'],
      )['gallerySelection'],
      'ALL',
    );
  });
}
