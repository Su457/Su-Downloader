import 'package:flutter/foundation.dart';
import 'package:flutter/widgets.dart';
import 'package:fl_clash/ui/l10n.dart';

class SuUiLocalizations extends UiLocalizations {
  SuUiLocalizations(this.english);
  final bool english;

  static const delegate = _SuDelegate();
  @override
  String get back => english ? 'Back' : '返回';
  @override
  String get cancel => english ? 'Cancel' : '取消';
  @override
  String get clearSearch => english ? 'Clear search' : '清空搜索';
  @override
  String get close => english ? 'Close' : '关闭';
  @override
  String get hidePassword => english ? 'Hide password' : '隐藏密码';
  @override
  String get more => english ? 'More' : '更多';
  @override
  String get noSearchResults => english ? 'No matching results' : '没有匹配的结果';
  @override
  String get reset => english ? 'Reset' : '恢复默认';
  @override
  String get search => english ? 'Search' : '搜索';
  @override
  String get showLess => english ? 'Show less' : '收起';
  @override
  String get showMore => english ? 'Show more' : '展开';
  @override
  String get showPassword => english ? 'Show password' : '显示密码';
  @override
  String get sort => english ? 'Sort' : '排序';
  @override
  String get submit => english ? 'OK' : '确定';
}

class _SuDelegate extends LocalizationsDelegate<UiLocalizations> {
  const _SuDelegate();
  @override
  bool isSupported(Locale locale) => const ['zh', 'en'].contains(locale.languageCode);
  @override
  Future<UiLocalizations> load(Locale locale) =>
      SynchronousFuture(SuUiLocalizations(locale.languageCode == 'en'));
  @override
  bool shouldReload(_SuDelegate old) => false;
}
