import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_ui/media_options.dart';

void main() {
  test('X counts GIFs separately without double counting gallery GIFs', () {
    final gifs = {
      'downloadBackend': 'TWITTER_MEDIA',
      'mediaKind': 'GIF',
      'gifCount': 3,
    };
    expect(galleryChoices(gifs), [('ALL', '全部 GIF')]);
    expect(mediaSummary(gifs), '3 个 GIF');
    expect(downloadLabel(gifs, 'ALL'), '下载全部 3 项内容');
    final mixed = {...gifs, 'mediaKind': 'MIXED_MEDIA', 'imageCount': 1};
    expect(galleryChoices(mixed), [
      ('ALL', '全部内容'),
      ('STATIC_ONLY', '仅图片'),
      ('GIF_ONLY', '仅 GIF'),
    ]);
    expect(downloadLabel(mixed, 'ALL'), '下载全部 4 项内容');
    expect(downloadLabel(mixed, 'GIF_ONLY'), '下载 3 个 GIF');
    final douyin = {
      ...gifs,
      'downloadBackend': 'DOUYIN_GALLERY',
      'imageCount': 3,
    };
    expect(downloadLabel(douyin, 'ALL'), '下载全部 3 项内容');
  });

  test(
    'live collections recommend smart composition without changing raw mode',
    () {
      final info = {
        'mediaKind': 'MIXED_GALLERY',
        'imageCount': 2,
        'motionCount': 1,
      };
      expect(defaultGallerySelection(info), 'SMART');
      expect(galleryChoices(info).first, ('SMART', '智能下载（推荐）'));
      expect(galleryChoices(info), contains(('ALL', '全部原始内容')));
      expect(mediaSummary(info), '2 张图片 · 1 张实况');
      expect(downloadLabel(info, 'SMART'), '智能下载 2 项内容');
    },
  );
  test('mixed X media use image and video labels and exact item counts', () {
    final info = {'mediaKind': 'MIXED_MEDIA', 'imageCount': 3, 'videoCount': 1};
    expect(galleryChoices(info), [
      ('ALL', '全部图片和视频'),
      ('STATIC_ONLY', '仅图片'),
      ('MOTION_ONLY', '仅视频'),
    ]);
    expect(mediaSummary(info), '3 张图片 · 1 个视频');
    expect(downloadLabel(info, 'ALL'), '下载全部 4 项内容');
    expect(downloadLabel(info, 'MOTION_ONLY'), '下载 1 个视频');
  });
  test('still collections do not advertise unavailable motion resources', () {
    final info = {'mediaKind': 'GALLERY', 'imageCount': 3};
    expect(galleryChoices(info), [('ALL', '全部图片')]);
    expect(defaultGallerySelection(info), 'ALL');
  });
}
