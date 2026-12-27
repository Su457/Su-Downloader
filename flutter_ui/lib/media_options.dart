import 'native_api.dart';

const videoFormats = [('mp4', 'MP4'), ('mkv', 'MKV'), ('webm', 'WEBM')];
const audioFormats = [('mp3', 'MP3'), ('flac', 'FLAC')];

bool isAudioContent(String content) => content == 'AUDIO' || content == 'MP3';

String compatibleFormat(bool audio, String requested) {
  final choices = audio ? audioFormats : videoFormats;
  return choices.any((v) => v.$1 == requested) ? requested : choices.first.$1;
}

bool isCollection(Data info) =>
    [
      'DOUYIN_GALLERY',
      'TWITTER_MEDIA',
      'XIAOHONGSHU_MEDIA',
    ].contains(info.text('downloadBackend')) ||
    [
      'GALLERY',
      'MULTI_VIDEO',
      'GIF',
      'LIVE_PHOTO',
      'MIXED_GALLERY',
      'MIXED_MEDIA',
    ].contains(info.text('mediaKind'));

int twitterGifs(Data info) => info.text('downloadBackend') == 'TWITTER_MEDIA'
    ? info.number('gifCount')
    : 0;

List<(String, String)> galleryChoices(Data info) {
  final images = info.number('imageCount');
  final videos = info.number('videoCount');
  if (twitterGifs(info) > 0) {
    if (images + videos == 0) return [('ALL', '全部 GIF')];
    return [
      ('ALL', '全部内容'),
      if (images > 0) ('STATIC_ONLY', '仅图片'),
      ('GIF_ONLY', '仅 GIF'),
      if (videos > 0) ('MOTION_ONLY', '仅视频'),
    ];
  }
  final motion = info.number('motionCount');
  final mixed = images > 0 && videos > 0;
  return [
    if (motion > 0)
      (
        'SMART',
        info.text('mediaKind') == 'LIVE_PHOTO' ? '实况照片（推荐）' : '智能下载（推荐）',
      ),
    (
      'ALL',
      mixed
          ? '全部图片和视频'
          : motion > 0
          ? '全部原始内容'
          : videos > 0
          ? '全部视频'
          : '全部图片',
    ),
    if (mixed || motion > 0) ('STATIC_ONLY', mixed ? '仅图片' : '仅原图'),
    if (mixed || motion > 0) ('MOTION_ONLY', mixed ? '仅视频' : '仅动态视频'),
  ];
}

String defaultGallerySelection(Data info) =>
    info.number('motionCount') > 0 ? 'SMART' : 'ALL';

String mediaSummary(Data info) {
  final parts = <String>[
    if (info.number('imageCount') > 0) '${info.number('imageCount')} 张图片',
    if (info.number('videoCount') > 0) '${info.number('videoCount')} 个视频',
    if (info.number('motionCount') > 0) '${info.number('motionCount')} 张实况',
    if (info.number('gifCount') > 0) '${info.number('gifCount')} 个 GIF',
  ];
  if (parts.isNotEmpty) return parts.join(' · ');
  return info.text('mediaKind') == 'ANIMATED_GIF' ? 'GIF 动图' : '视频';
}

String downloadLabel(Data info, String selection) {
  final images = info.number('imageCount');
  final videos = info.number('videoCount');
  final gifs = twitterGifs(info);
  final motion = info.number('motionCount');
  return switch (selection) {
    'SMART' =>
      info.text('mediaKind') == 'LIVE_PHOTO'
          ? '下载 $motion 张实况照片'
          : '智能下载 $images 项内容',
    'STATIC_ONLY' => '下载 $images 张图片',
    'GIF_ONLY' => '下载 $gifs 个 GIF',
    'MOTION_ONLY' => '下载 ${videos > 0 ? videos : motion} 个视频',
    _ => '下载全部 ${images + videos + gifs} 项内容',
  };
}
