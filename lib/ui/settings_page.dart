import 'dart:async';

import 'package:flutter/material.dart';

import '../core/format.dart';
import '../core/small_caps.dart';
import '../core/strings.dart';
import '../core/theme.dart';
import '../engine/engine_api.dart';
import 'quality.dart';
import 'widgets/common.dart';

class SettingsPage extends StatefulWidget {
  const SettingsPage({super.key, required this.active});

  /// True while the settings tab is on screen; the log count is re-read each time it becomes true.
  final bool active;

  @override
  State<SettingsPage> createState() => _SettingsPageState();
}

class _SettingsPageState extends State<SettingsPage> {
  final _api = EngineApi.instance;
  String _quality = 'best';
  bool _ask = true;
  bool _dataSaver = false;
  bool _dataSaverChanging = false;
  int _concurrent = 2;
  Map<String, dynamic> _stats = const {};
  String _version = '';
  String _location = '';
  String? _newVersion;
  bool _store = false;
  bool _checking = false;
  bool _installing = false;
  String? _updateStatus;
  String _engineCurrent = '';
  String _engineLatest = '';
  String? _engineStatus;
  StreamSubscription<bool>? _engineUpdateTapSubscription;
  bool _engineUpdateAvailable = false;
  bool _engineChecking = false;
  bool _engineInstalling = false;

  static const _choices = ['best', '720', '480', '360'];

  @override
  void didUpdateWidget(SettingsPage old) {
    super.didUpdateWidget(old);
    if (widget.active && !old.active) {
      _refreshStats();
      _checkEngineUpdate(silent: true);
    }
  }

  @override
  void initState() {
    super.initState();
    _refreshStats();
    _checkEngineUpdate(silent: true);
    _engineUpdateTapSubscription = _api.onEngineUpdateTap.listen((_) {
      _handleEngineUpdateTap();
    });
    _api.appInfo().then((i) {
      if (mounted) {
        setState(() {
          _version = i['version'] as String? ?? '';
          _store = i['store'] == true;
        });
      }
    });
    _api.updateInfo().then((u) {
      if (mounted) setState(() => _newVersion = u?['version'] as String?);
    });
    _api.saveLocation().then((l) {
      if (mounted) setState(() => _location = l);
    });
    _api.getPref('ask_quality').then((v) {
      if (mounted && v == '0') setState(() => _ask = false);
    });
    _api.getPref('max_concurrent').then((v) {
      final n = int.tryParse(v ?? '');
      if (mounted && n != null && n >= 1 && n <= 4) setState(() => _concurrent = n);
    });
    _api.getPref('default_quality').then((v) {
      if (mounted && v != null && _choices.contains(v)) setState(() => _quality = v);
    });
    _api.getPref('data_saver').then((v) {
      if (mounted) setState(() => _dataSaver = v == '1');
    });
  }

  @override
  void dispose() {
    _engineUpdateTapSubscription?.cancel();
    super.dispose();
  }

  Future<void> _toggleDataSaver(bool enabled) async {
    if (_dataSaverChanging || enabled == _dataSaver) return;
    setState(() => _dataSaverChanging = true);
    try {
      if (enabled) {
        final previousQuality = await _api.getPref('default_quality') ?? _quality;
        final previousConcurrent = await _api.getPref('max_concurrent') ?? '$_concurrent';
        await _api.setPref('data_saver_previous_quality', previousQuality);
        await _api.setPref('data_saver_previous_concurrent', previousConcurrent);
        await _api.setPref('default_quality', '480');
        await _api.setPref('max_concurrent', '1');
        await _api.setPref('data_saver', '1');
        if (mounted) {
          setState(() {
            _dataSaver = true;
            _quality = '480';
            _concurrent = 1;
          });
          _toast('تم تفعيل توفير البيانات: الجودة الافتراضية 480p وتنزيل واحد في الوقت نفسه.');
        }
      } else {
        final previousQuality = await _api.getPref('data_saver_previous_quality') ?? 'best';
        final previousConcurrent = await _api.getPref('data_saver_previous_concurrent') ?? '2';
        final quality = _choices.contains(previousQuality) ? previousQuality : 'best';
        final concurrent = int.tryParse(previousConcurrent);
        final workers = concurrent != null && concurrent >= 1 && concurrent <= 4 ? concurrent : 2;
        await _api.setPref('default_quality', quality);
        await _api.setPref('max_concurrent', '$workers');
        await _api.setPref('data_saver', '0');
        if (mounted) {
          setState(() {
            _dataSaver = false;
            _quality = quality;
            _concurrent = workers;
          });
          _toast('تم إيقاف توفير البيانات واستعادة إعداداتك السابقة.');
        }
      }
    } catch (_) {
      if (mounted) _toast('تعذر تغيير وضع توفير البيانات.');
    } finally {
      if (mounted) setState(() => _dataSaverChanging = false);
    }
  }

  Future<void> _refreshStats() async {
    final st = await _api.stats();
    if (mounted) setState(() => _stats = st);
  }

  Future<void> _handleEngineUpdateTap() async {
    if (_store) return;
    while (_engineChecking && mounted) {
      await Future<void>.delayed(const Duration(milliseconds: 100));
    }
    if (!mounted) return;
    await _checkEngineUpdate(silent: true);
    if (mounted && _engineUpdateAvailable) await _updateEngine();
  }

  Future<void> _checkEngineUpdate({bool silent = false}) async {
    if (_engineChecking || _store) return;
    if (mounted) setState(() => _engineChecking = true);
    try {
      final result = await _api.checkEngineUpdate();
      if (!mounted) return;
      if (result['ok'] != true) {
        setState(() => _engineStatus = 'تعذر فحص تحديث المحرك. تحقق من الاتصال بالإنترنت.');
        return;
      }
      final enabled = result['enabled'] == true;
      final available = result['update_available'] == true;
      setState(() {
        _engineCurrent = result['current'] as String? ?? '';
        _engineLatest = result['latest'] as String? ?? '';
        _engineUpdateAvailable = enabled && available;
        _engineStatus = !enabled
            ? 'تحديث المحركات غير متاح في نسخة المتجر.'
            : available
                ? 'يتوفر إصدار جديد من yt-dlp.'
                : 'محرك yt-dlp محدث.';
      });
      if (!silent && mounted && !available) _toast('محرك yt-dlp محدث بالفعل.');
    } catch (_) {
      if (mounted) setState(() => _engineStatus = 'تعذر فحص تحديث المحرك.');
    } finally {
      if (mounted) setState(() => _engineChecking = false);
    }
  }

  Future<void> _updateEngine() async {
    if (_engineInstalling) return;
    _api.engineUpdateProgress.value = 0;
    setState(() => _engineInstalling = true);
    setState(() => _engineStatus = 'جارٍ تنزيل التحديث والتحقق من سلامته…');
    try {
      final result = await _api.updateEngine();
      if (!mounted) return;
      if (result['ok'] == true && result['updated'] == true) {
        _api.engineUpdateProgress.value = 100;
        setState(() {
          _engineCurrent = result['version'] as String? ?? _engineLatest;
          _engineLatest = '';
          _engineUpdateAvailable = false;
          _engineStatus = 'تم تحديث yt-dlp بنجاح.';
        });
        _toast('تم تحديث محرك yt-dlp.');
      } else if (result['ok'] == true) {
        await _checkEngineUpdate(silent: true);
        if (mounted) _toast('محرك yt-dlp محدث بالفعل.');
      } else if (result['code'] == 'busy') {
        _api.engineUpdateProgress.value = 0;
        setState(() => _engineStatus = 'تم تأجيل التحديث لوجود تنزيلات جارية. أعد المحاولة بعد انتهائها.');
        _toast('أوقف التنزيلات الجارية أولًا.');
      } else {
        _api.engineUpdateProgress.value = 0;
        setState(() => _engineStatus = 'فشل التحديث أو التحقق من سلامته. لم يتم اعتماد النسخة الجديدة.');
        _toast('تعذر تحديث محرك yt-dlp.');
      }
    } catch (_) {
      _api.engineUpdateProgress.value = 0;
      if (mounted) {
        setState(() => _engineStatus = 'فشل التحديث. احتفظ التطبيق بالنسخة السابقة.');
        _toast('تعذر تحديث محرك yt-dlp.');
      }
    } finally {
      if (mounted) setState(() => _engineInstalling = false);
    }
  }

  Widget _engineRow(NzPalette p, String name, String version) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 8),
    child: Row(
      children: [
        Expanded(child: Text(name, style: TextStyle(color: p.text, fontSize: 13))),
        Text(version, style: TextStyle(color: p.mute, fontSize: 12)),
      ],
    ),
  );

  Widget _engineUpdatesCard(NzPalette p) => SurfaceCard(
    padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Padding(
          padding: const EdgeInsets.symmetric(vertical: 10),
          child: Row(
            children: [
              Icon(Icons.public_rounded, color: p.accent, size: 21),
              const SizedBox(width: 9),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    _title(p, 'yt-dlp'),
                    Text(
                      _engineCurrent.isEmpty ? 'الإصدار الحالي: جارٍ الفحص…' : 'الإصدار الحالي: $_engineCurrent',
                      style: TextStyle(color: p.mute, fontSize: 11.5),
                    ),
                  ],
                ),
              ),
              if (_engineUpdateAvailable)
                Icon(Icons.system_update_alt_rounded, color: p.accent, size: 20),
            ],
          ),
        ),
        if (_engineLatest.isNotEmpty)
          Text('الإصدار المتاح: $_engineLatest', style: TextStyle(color: p.accent, fontSize: 12)),
        if (_engineStatus != null) ...[
          const SizedBox(height: 4),
          Text(_engineStatus!, style: TextStyle(color: p.mute, fontSize: 12, height: 1.4)),
        ],
        if (_engineInstalling) ...[
          const SizedBox(height: 10),
          ValueListenableBuilder<int>(
            valueListenable: _api.engineUpdateProgress,
            builder: (context, progress, _) => Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                LinearProgressIndicator(
                  value: progress > 0 ? progress / 100 : null,
                  minHeight: 3,
                ),
                const SizedBox(height: 5),
                Text(
                  progress > 0 ? 'التقدم: $progress%' : 'جارٍ تنزيل التحديث…',
                  style: TextStyle(color: p.mute, fontSize: 11),
                ),
              ],
            ),
          ),
        ],
        const SizedBox(height: 8),
        Wrap(
          spacing: 8,
          runSpacing: 6,
          children: [
            OutlinedButton.icon(
              onPressed: _engineChecking || _engineInstalling ? null : () => _checkEngineUpdate(),
              icon: _engineChecking
                  ? const SizedBox(width: 15, height: 15, child: CircularProgressIndicator(strokeWidth: 2))
                  : const Icon(Icons.refresh_rounded, size: 17),
              label: const Text('فحص التحديثات'),
            ),
            if (_engineUpdateAvailable)
              FilledButton.icon(
                onPressed: _engineInstalling ? null : _updateEngine,
                icon: _engineInstalling
                    ? const SizedBox(width: 15, height: 15, child: CircularProgressIndicator(strokeWidth: 2))
                    : const Icon(Icons.download_rounded, size: 17),
                label: const Text('تحديث الآن'),
              ),
          ],
        ),
        Divider(height: 18, color: p.line),
        _engineRow(p, 'التحميل المباشر', 'مدمج'),
        _engineRow(p, 'BitTorrent', 'libtorrent4j'),
        _engineRow(p, 'استخراج HLS الاحتياطي', 'Streamlink 8.6.3'),
        _engineRow(p, 'معالجة الوسائط', 'Media3'),
        Text(
          'يُستخدم Streamlink للمصادر المحددة ذات النهاية عند تعذر الاستخراج عبر yt-dlp. البث الحي غير مفعّل، وتحديثه يصل مع إصدار جديد من التطبيق.',
          style: TextStyle(color: p.mute, fontSize: 11.5, height: 1.45),
        ),
      ],
    ),
  );

  Future<void> _pickLocation() async {
    final label = await _api.pickFolder();
    if (label == null || !mounted) return;
    setState(() => _location = label);
    _toast(S.locationChanged);
  }

  Future<void> _resetLocation() async {
    final label = await _api.resetSaveLocation();
    if (mounted) setState(() => _location = label);
  }

  Widget _statsCard(NzPalette p) {
    final lifetime = (_stats['lifetime'] as num?)?.toInt() ?? 0;
    final saved = (_stats['saved'] as num?)?.toInt() ?? 0;
    final bytes = formatBytes(_stats['bytes'] as num?);
    return SurfaceCard(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 4),
      child: Column(
        children: [
          _row(p, S.statsLifetime, '$lifetime', divider: true),
          _row(p, S.statsSaved, bytes.isEmpty ? '$saved' : '$saved · $bytes'),
        ],
      ),
    );
  }

  Future<void> _checkVersion() async {
    if (_checking) return;
    setState(() => _checking = true);
    setState(() => _updateStatus = S.checkingUpdates);
    try {
      final u = await _api.updateInfo(refresh: true);
      if (!mounted) return;
      final status = u?['status'] as String? ?? 'unknown';
      final version = u?['version'] as String?;
      switch (status) {
        case 'update_available':
          setState(() {
            _newVersion = version;
            _updateStatus = version == null ? S.checkFailed : S.newVersion(version);
          });
          break;
        case 'up_to_date':
          setState(() {
            _newVersion = null;
            _updateStatus = S.upToDate;
          });
          break;
        case 'network_error':
          setState(() {
            _newVersion = null;
            _updateStatus = S.updateCheckNetworkError;
          });
          break;
        case 'http_error':
          setState(() {
            _newVersion = null;
            _updateStatus = '${S.updateCheckServerError} (HTTP ${u?['httpCode'] ?? '?'})';
          });
          break;
        case 'unsupported_build':
          setState(() {
            _newVersion = null;
            _updateStatus = S.updateCheckIncompatible;
          });
          break;
        case 'not_published':
        case 'missing_apk':
        case 'invalid_version_code':
        case 'invalid_version':
        case 'invalid_apk_size':
        case 'invalid_hash':
        case 'invalid_url':
        case 'schema_mismatch':
        case 'app_mismatch':
        case 'package_mismatch':
        case 'invalid_json':
          setState(() {
            _newVersion = null;
            _updateStatus = S.updateCheckInvalidManifest;
          });
          break;
        default:
          setState(() {
            _newVersion = null;
            _updateStatus = S.checkFailed;
          });
      }
    } catch (e) {
      if (mounted) {
        setState(() {
          _newVersion = null;
          _updateStatus = '${S.checkFailed}: ${e.runtimeType}';
        });
      }
    } finally {
      if (mounted) setState(() => _checking = false);
    }
  }

  Future<void> _installUpdate() async {
    if (_installing) return;
    setState(() => _installing = true);
    try {
      final result = await _api.installUpdate();
      if (!mounted) return;
      switch (result) {
        case 'started':
          _toast(S.updateStarting);
          break;
        case 'permission_required':
          _toast(S.updatePermission);
          break;
        case 'no_update':
          setState(() => _newVersion = null);
          _toast(S.upToDate);
          break;
        default:
          _toast(S.updateFailed);
          break;
      }
    } catch (_) {
      if (mounted) _toast(S.updateFailed);
    } finally {
      if (mounted) setState(() => _installing = false);
    }
  }

  void _toast(String text) => ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(text)));

  String _label(String c) => c == 'best' ? S.bestQuality : '$c${smallCaps('p')}';

  Widget _section(NzPalette p, String title) => Padding(
    padding: const EdgeInsets.fromLTRB(6, 18, 6, 8),
    child: Text(
      title,
      style: TextStyle(color: p.mute, fontSize: 12.5, fontWeight: FontWeight.w600),
    ),
  );

  Widget _title(NzPalette p, String text) => Text(
    text,
    style: TextStyle(fontWeight: FontWeight.w600, color: p.text),
  );

  @override
  Widget build(BuildContext context) {
    final p = context.nz;
    final custom = _location.isNotEmpty && _location != 'Download/Tahmeel';
    return SafeArea(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const PageHeader(title: S.settings),
          Expanded(
            child: ListView(
              padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
              children: [
                _section(p, S.sectionDownloads),
                SurfaceCard(
                  padding: const EdgeInsets.symmetric(horizontal: 14),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      Padding(
                        padding: const EdgeInsets.symmetric(vertical: 14),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            _title(p, S.defaultQuality),
                            const SizedBox(height: 10),
                            IgnorePointer(
                              ignoring: _dataSaver,
                              child: Opacity(
                                opacity: _dataSaver ? 0.5 : 1,
                                child: Wrap(
                                  spacing: 8,
                                  runSpacing: 8,
                                  children: [
                                    for (final c in _choices)
                                  QualityChip(
                                    label: _label(c),
                                    selected: _quality == c,
                                    onTap: () {
                                      setState(() => _quality = c);
                                      _api.setPref('default_quality', c);
                                    },
                                    ),
                                  ],
                                ),
                              ),
                            ),
                          ],
                        ),
                      ),
                      Divider(height: 1, color: p.line),
                      Padding(
                        padding: const EdgeInsets.symmetric(vertical: 14),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            _title(p, S.concurrent),
                            const SizedBox(height: 2),
                            Text(S.concurrentNote, style: TextStyle(color: p.mute, fontSize: 12)),
                            const SizedBox(height: 10),
                            IgnorePointer(
                              ignoring: _dataSaver,
                              child: Opacity(
                                opacity: _dataSaver ? 0.5 : 1,
                                child: Wrap(
                                  spacing: 8,
                                  runSpacing: 8,
                                  children: [
                                    for (final n in const [1, 2, 3, 4])
                                  QualityChip(
                                    label: '$n',
                                    selected: _concurrent == n,
                                    onTap: () {
                                      setState(() => _concurrent = n);
                                      _api.setPref('max_concurrent', '$n');
                                    },
                                    ),
                                  ],
                                ),
                              ),
                            ),
                          ],
                        ),
                      ),
                      Divider(height: 1, color: p.line),
                      Padding(
                        padding: const EdgeInsets.symmetric(vertical: 8),
                        child: Row(
                          children: [
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  _title(p, 'توفير البيانات'),
                                  const SizedBox(height: 2),
                                  Text(
                                    'يحدد الجودة الافتراضية عند 480p ويوقف التنزيلات المتوازية وأجزاء البث المتعددة. تُستعاد إعداداتك السابقة عند الإيقاف.',
                                    style: TextStyle(color: p.mute, fontSize: 12, height: 1.4),
                                  ),
                                ],
                              ),
                            ),
                            Switch(
                              value: _dataSaver,
                              activeThumbColor: p.onAccent,
                              activeTrackColor: p.accent,
                              onChanged: _dataSaverChanging ? null : _toggleDataSaver,
                            ),
                          ],
                        ),
                      ),
                      Divider(height: 1, color: p.line),
                      Padding(
                        padding: const EdgeInsets.symmetric(vertical: 8),
                        child: Row(
                          children: [
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  _title(p, S.askQuality),
                                  const SizedBox(height: 2),
                                  Text(
                                    _ask ? S.askQualityOn : S.askQualityOff,
                                    style: TextStyle(color: p.mute, fontSize: 12),
                                  ),
                                ],
                              ),
                            ),
                            Switch(
                              value: _ask,
                              activeThumbColor: p.onAccent,
                              activeTrackColor: p.accent,
                              onChanged: (v) {
                                setState(() => _ask = v);
                                _api.setPref('ask_quality', v ? '1' : '0');
                              },
                            ),
                          ],
                        ),
                      ),
                      Divider(height: 1, color: p.line),
                      InkWell(
                        onTap: _pickLocation,
                        child: Padding(
                          padding: const EdgeInsets.symmetric(vertical: 12),
                          child: Row(
                            children: [
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    _title(p, S.saveLocation),
                                    const SizedBox(height: 2),
                                    Text(
                                      _location.isEmpty ? '…' : _location,
                                      textDirection: TextDirection.ltr,
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                      style: TextStyle(color: p.mute, fontSize: 12),
                                    ),
                                  ],
                                ),
                              ),
                              if (custom)
                                TextButton(
                                  onPressed: _resetLocation,
                                  child: Text(S.resetLocation, style: TextStyle(color: p.accent, fontSize: 12.5)),
                                )
                              else
                                Icon(Icons.folder_open_rounded, color: p.mute, size: 20),
                            ],
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
                _section(p, 'محركات التنزيل والتحديثات'),
                _engineUpdatesCard(p),
                _section(p, S.sectionStats),
                _statsCard(p),
                _section(p, S.sectionAbout),
                SurfaceCard(
                  padding: const EdgeInsets.all(14),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(S.aboutPrivacy, style: TextStyle(color: p.text, fontSize: 13, height: 1.5)),
                      const SizedBox(height: 8),
                      Text(
                        '${S.aboutRights}\nتحديث تجريبي: وصل عبر نظام Dictator Updates.',
                        style: TextStyle(color: p.mute, fontSize: 12.5, height: 1.5),
                      ),
                    ],
                  ),
                ),
                _versionLine(p),
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _versionLine(NzPalette p) => Padding(
    padding: const EdgeInsets.fromLTRB(0, 24, 0, 8),
    child: Column(
      children: [
        if (_version.isNotEmpty)
          Text(S.versionLabel(_version), style: TextStyle(color: p.mute, fontSize: 12)),
        if (!_store) ...[
          const SizedBox(height: 10),
          OutlinedButton.icon(
            onPressed: _checking ? null : _checkVersion,
            icon: _checking
                ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
                : const Icon(Icons.system_update_alt_rounded, size: 18),
            label: Text(_checking ? S.checkingUpdates : S.checkUpdates),
          ),
          if (_updateStatus != null) ...[
            const SizedBox(height: 6),
            Text(
              _updateStatus!,
              textAlign: TextAlign.center,
              style: TextStyle(
                color: _newVersion != null ? p.accent : p.mute,
                fontSize: 12,
                height: 1.4,
              ),
            ),
          ],
        ],
        if (_newVersion != null) ...[
          const SizedBox(height: 4),
          TextButton.icon(
            onPressed: _installing ? null : _installUpdate,
            icon: _installing
                ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
                : const Icon(Icons.download_rounded, size: 18),
            label: Text(S.installUpdate),
          ),
        ],
      ],
    ),
  );

  Widget _row(NzPalette p, String label, String value, {bool divider = false}) => Container(
    padding: const EdgeInsets.symmetric(vertical: 12),
    decoration: BoxDecoration(
      border: divider ? Border(bottom: BorderSide(color: p.line)) : null,
    ),
    child: Row(
      mainAxisAlignment: MainAxisAlignment.spaceBetween,
      children: [
        Expanded(
          child: Text(label, style: TextStyle(color: p.text)),
        ),
        const SizedBox(width: 12),
        Flexible(
          child: Text(
            value,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(color: p.mute, fontSize: 13),
            textDirection: TextDirection.ltr,
          ),
        ),
      ],
    ),
  );
}

