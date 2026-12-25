import 'package:collection/collection.dart';

import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

typedef Data = Map<String, dynamic>;
Data dataOf(Object? value) => value is Map
    ? value.map((k, v) => MapEntry(k.toString(), v))
    : <String, dynamic>{};
List<Data> rowsOf(Object? value) =>
    value is List ? value.map(dataOf).toList() : [];

extension DataValues on Data {
  String text(String key, [String fallback = '']) =>
      this[key]?.toString() ?? fallback;
  bool flag(String key, [bool fallback = false]) =>
      this[key] is bool ? this[key] as bool : fallback;
  int number(String key, [int fallback = 0]) =>
      (this[key] as num?)?.toInt() ?? fallback;
  double decimal(String key, [double fallback = 0]) =>
      (this[key] as num?)?.toDouble() ?? fallback;
}

class NativeApi {
  NativeApi({this.connect = true});
  final bool connect;
  static const channel = MethodChannel('com.su.downloader/ui');
  static const events = EventChannel('com.su.downloader/ui_events');
  final settings = ValueNotifier<Data>({});
  final network = ValueNotifier<Data>(const {});
  final tasks = ValueNotifier<List<Data>>([]);
  final parsing = ValueNotifier<Data>({});
  final batch = ValueNotifier<Data>(const {});
  final appUpdate = ValueNotifier<Data>(const {});
  final share = ValueNotifier<Data>({});
  final historyRevision = ValueNotifier<int>(0);
  final connectionError = ValueNotifier<String?>(null);
  final _thumbnails = <String, Future<String?>>{};
  StreamSubscription<dynamic>? _subscription;
  int _revision = -1;
  final draftOptions = <String, dynamic>{};
  int _draftGeneration = -1;
  static const _equality = DeepCollectionEquality();

  Future<void> start() async {
    if (!connect) return;
    await _subscription?.cancel();
    _subscription = events.receiveBroadcastStream().listen(
      acceptSnapshot,
      onError: (Object e) => connectionError.value = e.toString(),
    );
    await synchronize();
  }

  Future<void> synchronize() async {
    if (!connect) return;
    try {
      acceptSnapshot(await call<Object?>('snapshot'));
    } catch (e) {
      connectionError.value = e.toString();
    }
  }

  void acceptSnapshot(Object? raw) {
    final event = dataOf(raw);
    final revision = event.number('revision');
    if (revision < _revision) return;
    _revision = revision;
    connectionError.value = null;
    final incomingShare = dataOf(event['share']);
    if (!_equality.equals(share.value, incomingShare)) {
      share.value = incomingShare;
    }
    final config = dataOf(event['settings']);
    if (!mapEquals(config, settings.value)) settings.value = config;
    final connectivity = dataOf(event['network']);
    if (!mapEquals(connectivity, network.value)) network.value = connectivity;
    final update = dataOf(event['appUpdate']);
    if (!mapEquals(update, appUpdate.value)) appUpdate.value = update;
    final incomingTasks = rowsOf(event['tasks']);
    if (!_equality.equals(tasks.value, incomingTasks)) {
      tasks.value = incomingTasks;
    }
    final incomingBatch = dataOf(event['batch']);
    if (!_equality.equals(batch.value, incomingBatch)) {
      batch.value = incomingBatch;
    }
    final incomingParse = dataOf(event['parse']);
    if (_draftGeneration != incomingParse.number('generation')) {
      _draftGeneration = incomingParse.number('generation');
      draftOptions.clear();
    }
    if (!_equality.equals(parsing.value, incomingParse)) {
      parsing.value = incomingParse;
    }
    historyRevision.value = event.number('historyRevision');
  }

  Future<T?> call<T>(String method, [Data args = const {}]) =>
      channel.invokeMethod<T>(method, args);
  Future<void> taskAction(String id, String action) async {
    await call<Object?>('taskAction', {'taskId': id, 'action': action});
  }

  Future<void> setSetting(String key, Object value) async {
    await call<Object?>('updateSettings', {'key': key, 'value': value});
  }

  Future<List<Data>> history(String query) async =>
      rowsOf(await call<Object?>('history', {'query': query}));
  void clearThumbnailCache() => _thumbnails.clear();

  Future<String?> thumbnail(String url) {
    if (url.isEmpty) return Future.value(null);
    if (_thumbnails.length > 256) _thumbnails.clear();
    return _thumbnails.putIfAbsent(
      url,
      () => call<String>('thumbnail', {'url': url}),
    );
  }

  Future<void> dispose() async {
    await _subscription?.cancel();
    settings.dispose();
    network.dispose();
    tasks.dispose();
    parsing.dispose();
    batch.dispose();
    appUpdate.dispose();
    share.dispose();
    historyRevision.dispose();
    connectionError.dispose();
  }
}
