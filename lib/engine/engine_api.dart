import 'dart:async';
import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

import 'models.dart';

/// Thin typed wrapper over the native channel. All download state lives in the native SQLite store.
class EngineApi {
  EngineApi._() {
    _channel.setMethodCallHandler((call) async {
      if (call.method == 'changed') changes.value++;
      if (call.method == 'clipboardUrl') _clipboard.add(call.arguments as String);
      if (call.method == 'openReaderPath') _readerPaths.add(call.arguments as String);
      if (call.method == 'toolProgress') toolProgress.value = (call.arguments as num).toInt();
      if (call.method == 'engineUpdateTap') _engineUpdateTap.add(true);
      if (call.method == 'engineUpdateProgress') engineUpdateProgress.value = (call.arguments as num).toInt();
    });
    unawaited(_channel.invokeMethod<void>('readerReady'));
  }

  static final EngineApi instance = EngineApi._();

  final MethodChannel _channel = const MethodChannel('app.tahmeel/engine');

  final StreamController<String> _clipboard = StreamController<String>.broadcast();
  final StreamController<String> _readerPaths = StreamController<String>.broadcast();
  final StreamController<bool> _engineUpdateTap = StreamController<bool>.broadcast();

  /// Links found in a fresh clipboard when the app gains focus.
  Stream<String> get onClipboardUrl => _clipboard.stream;

  /// Local archive path imported through Android's Open with action.
  Stream<String> get onOpenReaderPath => _readerPaths.stream;

  /// Notification taps that should open the engine update controls.
  Stream<bool> get onEngineUpdateTap => _engineUpdateTap.stream;

  Future<void> _consumeLaunchAction() async {
    try {
      final action = await _channel.invokeMethod<String>('consumeLaunchAction');
      if (action == 'engine_updates') _engineUpdateTap.add(true);
    } catch (_) {
      // A launch action is optional; the app remains usable if the native bridge is unavailable.
    }
  }

  Future<void> consumeLaunchAction() => _consumeLaunchAction();

  /// Bumped whenever native code reports a change to any download row.
  final ValueNotifier<int> changes = ValueNotifier<int>(0);
  final ValueNotifier<int> engineUpdateProgress = ValueNotifier<int>(0);

  Future<String> importTorrent(String path, String name) async =>
      await _channel.invokeMethod<String>('importTorrent', {'path': path, 'name': name}) ?? '';

  Future<VideoInfo> info(String url) async {
    final raw = await _channel.invokeMethod<String>('info', {'url': url});
    final json = jsonDecode(raw!) as Map<String, dynamic>;
    if (json['ok'] != true) {
      throw EngineFailure(
        json['code'] as String? ?? 'unknown',
        json['message'] as String? ?? '',
        json['diagnostic'] as String? ?? '',
        json['runtime'] as String? ?? '',
      );
    }
    return VideoInfo.fromJson(url, json);
  }

  Future<void> enqueue(VideoInfo info, QualityOption option) => _channel.invokeMethod('enqueue', {
    'url': info.url,
    'title': info.title,
    'thumb': info.thumbnail,
    'optionId': option.id,
  });

  Future<void> enqueueBatch(VideoInfo info, List<PlaylistItem> items, QualityOption option) =>
      _channel.invokeMethod('enqueueBatch', {
        'title': info.title,
        'optionId': option.id,
        'items': [
          for (final i in items) {'url': i.url, 'title': i.title, 'thumb': i.thumbnail, 'optionId': i.optionId ?? option.id},
        ],
      });

  Future<void> cancelBatch(String batchId) => _channel.invokeMethod('cancelBatch', {'batchId': batchId});

  Future<Map<String, dynamic>> stats() async =>
      jsonDecode(await _channel.invokeMethod<String>('stats') ?? '{}') as Map<String, dynamic>;

  Future<Map<String, dynamic>> appInfo() async =>
      jsonDecode(await _channel.invokeMethod<String>('appInfo') ?? '{}') as Map<String, dynamic>;

  Future<Map<String, dynamic>?> updateInfo({bool refresh = false}) async {
    final raw = await _channel.invokeMethod<String>('updateInfo', {'refresh': refresh});
    return raw == null ? null : jsonDecode(raw) as Map<String, dynamic>;
  }

  Future<String> installUpdate() async =>
      await _channel.invokeMethod<String>('installUpdate') ?? 'download_failed';

  Future<Map<String, dynamic>> checkEngineUpdate() async {
    final raw = await _channel.invokeMethod<String>('checkEngineUpdate');
    return jsonDecode(raw ?? '{}') as Map<String, dynamic>;
  }

  Future<Map<String, dynamic>> updateEngine() async {
    final raw = await _channel.invokeMethod<String>('updateEngine');
    return jsonDecode(raw ?? '{}') as Map<String, dynamic>;
  }

  Future<List<DownloadItem>> list() async {
    final raw = await _channel.invokeMethod<String>('list');
    return (jsonDecode(raw!) as List).map((e) => DownloadItem.fromJson(e as Map<String, dynamic>)).toList();
  }

  Future<void> cancel(String id) => _channel.invokeMethod('cancel', {'id': id});
  Future<void> retry(String id) => _channel.invokeMethod('retry', {'id': id});
  Future<void> delete(String id) => _channel.invokeMethod('delete', {'id': id});
  Future<void> deleteMany(List<String> ids) => _channel.invokeMethod('deleteMany', {'ids': ids});
  Future<bool> openLink(String url) async => await _channel.invokeMethod<bool>('openLink', {'url': url}) ?? false;
  Future<String> saveLocation() async => await _channel.invokeMethod<String>('saveLocation') ?? '';

  /// Opens the system folder picker; returns the new location label, or null when the user backs out.
  Future<String?> pickFolder() => _channel.invokeMethod<String>('pickFolder');
  Future<String> resetSaveLocation() async => await _channel.invokeMethod<String>('resetSaveLocation') ?? '';
  Future<bool> openReader(String id) async => await _channel.invokeMethod<bool>('openReader', {'id': id}) ?? false;
  Future<bool> playInternal(String id) async => await _channel.invokeMethod<bool>('playInternal', {'id': id}) ?? false;
  Future<bool> open(String id) async => await _channel.invokeMethod<bool>('open', {'id': id}) ?? false;
  Future<bool> share(String id) async => await _channel.invokeMethod<bool>('share', {'id': id}) ?? false;
  Future<void> closeShare() => _channel.invokeMethod('closeShare');
  Future<String?> sharedUrl() => _channel.invokeMethod<String>('sharedUrl');
  Future<String?> getPref(String key) => _channel.invokeMethod<String>('getPref', {'key': key});
  Future<void> setPref(String key, String value) => _channel.invokeMethod('setPref', {'key': key, 'value': value});
  /// Percent of the running file tool (trim, compress, convert, audio).
  final ValueNotifier<int> toolProgress = ValueNotifier<int>(0);

  /// Opens the system file picker; returns the file's facts, or null when the user backs out.
  Future<Map<String, dynamic>?> pickMedia() async {
    final raw = await _channel.invokeMethod<String>('pickMedia');
    return raw == null ? null : jsonDecode(raw) as Map<String, dynamic>;
  }

  Future<Map<String, dynamic>> toolRun(Map<String, dynamic> args) async =>
      jsonDecode((await _channel.invokeMethod<String>('toolRun', args))!) as Map<String, dynamic>;

  Future<void> toolCancel() => _channel.invokeMethod('toolCancel');

  /// Subtitle languages the link really offers.
  Future<List<SubtitleTrack>> subtitles(String url) async {
    final json = jsonDecode((await _channel.invokeMethod<String>('subtitles', {'url': url}))!) as Map<String, dynamic>;
    if (json['ok'] != true) throw EngineFailure(json['code'] as String? ?? 'unknown', json['message'] as String? ?? '');
    return [for (final t in json['tracks'] as List) SubtitleTrack.fromJson(t as Map<String, dynamic>)];
  }

  /// Saves one language as an .srt file; returns the saved file's name.
  Future<String> subtitleSave(String url, SubtitleTrack track) async {
    final json = jsonDecode(
          (await _channel.invokeMethod<String>('subtitleSave', {'url': url, 'lang': track.lang, 'auto': track.auto}))!,
        )
        as Map<String, dynamic>;
    if (json['ok'] != true) throw EngineFailure(json['code'] as String? ?? 'unknown', json['message'] as String? ?? '');
    return json['name'] as String? ?? '';
  }

  Future<void> askNotifications() => _channel.invokeMethod('askNotifications');
}
