import 'package:flutter/foundation.dart';
import 'package:flutter/widgets.dart';
import 'package:fl_clash/ui/l10n.dart';

class SuUiLocalizations extends UiLocalizations {
  static const delegate = _SuDelegate();
  @override
  String get back => '返回';
  @override
  String get cancel => '取消';
  @override
  String get clearSearch => '清空搜索';
  @override
  String get close => '关闭';
  @override
  String get hidePassword => '隐藏密码';
  @override
  String get more => '更多';
  @override
  String get noSearchResults => '没有匹配的结果';
  @override
  String get reset => '恢复默认';
  @override
  String get search => '搜索';
  @override
  String get showLess => '收起';
  @override
  String get showMore => '展开';
  @override
  String get showPassword => '显示密码';
  @override
  String get sort => '排序';
  @override
  String get submit => '确定';
}

class _SuDelegate extends LocalizationsDelegate<UiLocalizations> {
  const _SuDelegate();
  @override
  bool isSupported(Locale locale) => true;
  @override
  Future<UiLocalizations> load(Locale locale) =>
      SynchronousFuture(SuUiLocalizations());
  @override
  bool shouldReload(_SuDelegate old) => false;
}
