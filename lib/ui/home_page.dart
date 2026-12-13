import 'dart:async';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../core/format.dart';
import '../core/strings.dart';
import '../core/theme.dart';
import '../engine/engine_api.dart';
import '../engine/models.dart';
import 'playlist_picker.dart';
import 'quality.dart';
import 'widgets/channel_button.dart';
import 'widgets/common.dart';
import 'widgets/glyph.dart';

class HomePage extends StatefulWidget {
  const HomePage({super.key, required this.onStarted, required this.onOpenSettings});

  final VoidCallback onStarted;
  final VoidCallback onOpenSettings;

  @override
  State<HomePage> createState() => _HomePageState();
}

class _HomePageState extends State<HomePage> {
  final _controller = TextEditingController();
  final _clipStartController = TextEditingController(text: '00:00');
  final _clipEndController = TextEditingController(text: '00:30');
  final _api = EngineApi.instance;
  StreamSubscription<String>? _clipSub;
  VideoInfo? _info;
  QualityOption? _selected;
  Set<int> _picked = {};
  bool _loading = false;
  bool _clipRunning = false;
  String? _error;
  String? _errorDetail;
  int _token = 0;
  String? _lastUrl;

  @override
  void initState() {
    super.initState();
    _controller.addListener(() => setState(() {}));
    _clipSub = _api.onClipboardUrl.listen(_onClipboard);
  }

  @override
  void dispose() {
    _clipSub?.cancel();
    _controller.dispose();
    _clipStartController.dispose();
    _clipEndController.dispose();
    super.dispose();
  }

  // A fresh link on the clipboard fills the field, unless the user is already busy with one.
  void _onClipboard(String url) {
    if (_loading || _info != null || _controller.text.isNotEmpty || url == _lastUrl) return;
    _controller.text = url;
    _load(url);
  }

  Future<void> _pickTorrent() async {
    if (_loading) return;
    try {
      final file = await FilePicker.pickFile(
        type: FileType.custom,
        allowedExtensions: const ['torrent'],
      );
      if (file == null) return;
      final path = file.path;
      if (path == null || path.isEmpty) {
        _showClipMessage('تعذر الوصول إلى ملف التورنت');
        return;
      }
      final savedPath = await _api.importTorrent(path, file.name);
      if (savedPath.isEmpty) {
        _showClipMessage('تعذر حفظ ملف التورنت داخل التطبيق');
        return;
      }
      _controller.text = file.name;
      await _load(savedPath);
    } catch (error) {
      if (mounted) _showClipMessage('تعذر فتح ملف التورنت: $error');
    }
  }

  Future<void> _paste() async {
    final data = await Clipboard.getData(Clipboard.kTextPlain);
    final text = data?.text;
    if (text == null || text.trim().isEmpty) return;
    _submit(text);
  }

  void _clear() {
    _token++;
    setState(() {
      _controller.clear();
      _info = null;
      _selected = null;
      _error = null;
      _errorDetail = null;
      _loading = false;
    });
  }

  List<String> _extractUrls(String text) {
    final matches = RegExp(r'(?:https?://\S+|magnet:\?\S+)', caseSensitive: false).allMatches(text);
    final urls = <String>[];
    for (final match in matches) {
      final value = match.group(0)!.replaceAll(RegExp(r'[.,)\]}>"،؛!?]+$'), '');
      if (value.isNotEmpty && !urls.contains(value)) urls.add(value);
    }
    return urls;
  }

  void _submit(String text) {
    final urls = _extractUrls(text);
    if (urls.isEmpty) {
      setState(() {
        _error = S.noLinkFound;
        _info = null;
      });
      return;
    }
    if (urls.length > 1) {
      _queueMultiple(urls);
      return;
    }
    _controller.text = urls.single;
    _load(urls.single);
  }

  Future<void> _queueMultiple(List<String> urls) async {
    if (_loading) return;
    const maxLinks = 20;
    const maxItems = 100;
    final failedUrls = <String>[];
    final failures = <String>[];
    var queued = 0;
    var skipped = 0;

    setState(() {
      _loading = true;
      _error = null;
      _errorDetail = null;
      _info = null;
      _selected = null;
    });

    try {
      final preference = await _api.getPref('default_quality');
      await _api.askNotifications();
      for (final url in urls.take(maxLinks)) {
        try {
          final info = await _api.info(url);
          final option = pickQuality(info.options, preference);
          if (info.isPlaylist) {
            final remaining = maxItems - queued;
            if (remaining <= 0) {
              throw StateError('وصلت الدفعة إلى الحد الآمن وهو 100 عنصر');
            }
            final items = info.items.take(remaining).toList();
            if (items.isEmpty) throw StateError('القائمة لا تحتوي على عناصر قابلة للتحميل');
            await _api.enqueueBatch(info, items, option);
            queued += items.length;
            skipped += info.items.length - items.length;
          } else {
            if (queued >= maxItems) throw StateError('وصلت الدفعة إلى الحد الآمن وهو 100 عنصر');
            await _api.enqueue(info, option);
            queued++;
          }
        } catch (error) {
          final host = Uri.tryParse(url)?.host ?? url;
          final reason = error is EngineFailure
              ? (error.message.isNotEmpty ? error.message : error.code)
              : error.toString();
          failedUrls.add(url);
          failures.add(host + ': ' + (reason.length > 140 ? reason.substring(0, 140) : reason));
        }
      }
      if (urls.length > maxLinks) {
        final rest = urls.skip(maxLinks).toList();
        failedUrls.addAll(rest);
        failures.add('لم يتم فحص ' + rest.length.toString() + ' رابط إضافي؛ الحد الأقصى 20 رابطًا.');
      }
    } finally {
      if (mounted) setState(() => _loading = false);
    }

    if (!mounted) return;
    if (queued > 0) {
      _controller.text = failedUrls.join('\n');
      widget.onStarted();
      final note = skipped > 0 ? '؛ تم تأجيل ' + skipped.toString() + ' عنصرًا لتجنب دفعة ضخمة' : '';
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('تمت إضافة ' + queued.toString() + ' عنصرًا إلى قائمة التحميل' + note)),
      );
    }
    if (failures.isNotEmpty) {
      await showDialog<void>(
        context: context,
        builder: (dialogContext) => AlertDialog(
          title: const Text('نتيجة إضافة الروابط'),
          content: SizedBox(
            width: double.maxFinite,
            child: SingleChildScrollView(child: Text(failures.join('\n'))),
          ),
          actions: [
            TextButton(onPressed: () => Navigator.pop(dialogContext), child: const Text('حسنًا')),
          ],
        ),
      );
    } else if (mounted) {
      _clear();
    }
  }

  Future<void> _load(String url) async {
    final token = ++_token;
    _lastUrl = url;
    setState(() {
      _loading = true;
      _error = null;
      _errorDetail = null;
      _info = null;
      _selected = null;
    });
    try {
      final info = await _api.info(url);
      final pref = await _api.getPref('default_quality');
      if (!mounted || token != _token) return;
      setState(() {
        _info = info;
        _selected = pickQuality(info.options, pref);
        _picked = info.isTorrent ? {if (info.items.isNotEmpty) 0} : {for (var i = 0; i < info.items.length; i++) i};
        _loading = false;
      });
    } on EngineFailure catch (e) {
      if (!mounted || token != _token) return;
      setState(() {
        _error = S.error(e.code);
        final details = [e.message, e.diagnostic, e.runtime].where((s) => s.trim().isNotEmpty).join(' · ');
        _errorDetail = _scrub(details);
        _loading = false;
      });
    } catch (_) {
      if (!mounted || token != _token) return;
      setState(() {
        _error = S.error(null);
        _loading = false;
      });
    }
  }

  String? _scrub(String message) {
    final text = message.replaceAll(RegExp(r'https?://\S+'), '').replaceAll(RegExp(r'\s+'), ' ').trim();
    if (text.isEmpty) return null;
    return text.length > 600 ? '${text.substring(0, 600)}...' : text;
  }

  int? _parseClipTime(String raw) {
    final parts = raw.trim().split(':');
    if (parts.length != 2 && parts.length != 3) return null;
    final values = parts.map(int.tryParse).toList();
    if (values.any((value) => value == null || value < 0)) return null;
    if (values.last! >= 60) return null;
    if (parts.length == 3 && values[1]! >= 60) return null;
    final seconds = parts.length == 2
        ? values[0]! * 60 + values[1]!
        : values[0]! * 3600 + values[1]! * 60 + values[2]!;
    return seconds * 1000;
  }

  Future<void> _downloadClip(VideoInfo info) async {
    final start = _parseClipTime(_clipStartController.text);
    final end = _parseClipTime(_clipEndController.text);
    if (start == null || end == null || end <= start) {
      _showClipMessage('اكتب وقت البداية والنهاية بصيغة دقائق:ثوانٍ أو ساعات:دقائق:ثوانٍ');
      return;
    }
    if (_clipRunning) return;
    setState(() => _clipRunning = true);
    _api.toolProgress.value = 0;
    try {
      final result = await _api.toolRun({
        'op': 'remoteTrim',
        'uri': info.url,
        'name': info.title,
        'startMs': start,
        'endMs': end,
      });
      if (result['code'] == 'canceled') {
        if (mounted) _showClipMessage('تم إلغاء تنزيل المقطع');
        return;
      }
      if (result['ok'] != true) {
        throw EngineFailure(result['code'] as String? ?? 'failed', result['message'] as String? ?? '');
      }
      if (!mounted) return;
      _showClipMessage("تم حفظ المقطع: ${result['name'] ?? 'video_clip.mp4'}");
    } catch (error) {
      final message = error is EngineFailure ? error.message : error.toString();
      if (mounted) _showClipMessage('تعذر تنزيل المقطع: $message');
    } finally {
      if (mounted) setState(() => _clipRunning = false);
    }
  }

  void _showClipMessage(String message) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(message)));
  }

  Future<void> _start() async {
    final info = _info;
    final option = _selected;
    if (info == null || option == null) return;
    if (info.isPlaylist && _picked.isEmpty) return;
    await _api.askNotifications();
    if (info.isPlaylist) {
      final ordered = _picked.toList()..sort();
      await _api.enqueueBatch(info, [for (final i in ordered) info.items[i]], option);
    } else {
      await _api.enqueue(info, option);
    }
    if (!mounted) return;
    _clear();
    ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text(S.started)));
    widget.onStarted();
  }

  @override
  Widget build(BuildContext context) => Stack(
    children: [
      _page(context),
      Positioned(right: 16, bottom: _info?.isPlaylist == true ? 84 : 16, child: const ChannelButton()),
    ],
  );

  Widget _page(BuildContext context) {
    final p = context.nz;
    return SafeArea(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const PageHeader(title: S.appName, leading: BrandMark()),
          Expanded(
            child: ListView(
              padding: const EdgeInsets.fromLTRB(16, 4, 16, 84),
              children: [
                _field(p),
                Align(
                  alignment: Alignment.centerLeft,
                  child: TextButton.icon(
                    onPressed: _loading ? null : _pickTorrent,
                    icon: const Icon(Icons.file_open_rounded, size: 18),
                    label: const Text('فتح ملف تورنت'),
                  ),
                ),
                const SizedBox(height: 8),
                if (_loading) _loadingBox(p),
                if (_error != null) _errorBox(p),
                if (_info != null) ...(_info!.isPlaylist ? _playlist(p, _info!) : _ready(p, _info!)),
              ],
            ),
          ),
          // A long playlist scrolls under the button, so the button stays in reach.
          if (_info?.isPlaylist == true)
            Container(
              padding: const EdgeInsets.fromLTRB(16, 10, 16, 12),
              decoration: BoxDecoration(
                color: p.bg,
                border: Border(top: BorderSide(color: p.line)),
              ),
              child: _downloadButton(p, S.downloadSelected(_picked.length)),
            ),
        ],
      ),
    );
  }

  // The field takes the full width; one trailing icon pastes when empty and clears when filled.
  Widget _field(NzPalette p) {
    final empty = _controller.text.isEmpty;
    return TextField(
      controller: _controller,
      keyboardType: TextInputType.url,
      textDirection: TextDirection.ltr,
      textInputAction: TextInputAction.go,
      onSubmitted: _submit,
      style: TextStyle(color: p.text, fontSize: 14),
      decoration: InputDecoration(
        hintText: S.pasteHint,
        hintTextDirection: TextDirection.rtl,
        hintStyle: TextStyle(color: p.mute),
        filled: true,
        fillColor: p.surface,
        contentPadding: const EdgeInsets.symmetric(horizontal: 14, vertical: 16),
        enabledBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(14),
          borderSide: BorderSide(color: p.line),
        ),
        focusedBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(14),
          borderSide: BorderSide(color: p.accent, width: 1.5),
        ),
        suffixIcon: IconButton(
          tooltip: empty ? S.paste : S.clear,
          onPressed: empty ? _paste : _clear,
          icon: Icon(empty ? Icons.content_paste_rounded : Icons.close_rounded, color: empty ? p.accent : p.mute),
        ),
      ),
    );
  }

  Widget _loadingBox(NzPalette p) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 28),
    child: Column(
      children: [
        SizedBox(width: 26, height: 26, child: CircularProgressIndicator(strokeWidth: 3, color: p.accent)),
        const SizedBox(height: 12),
        Text(S.checking, style: TextStyle(color: p.mute)),
        const SizedBox(height: 6),
        Text(S.waitPrayer, style: TextStyle(color: p.ok, fontSize: 13)),
      ],
    ),
  );

  Widget _errorBox(NzPalette p) => SurfaceCard(
    child: Row(
      children: [
        Icon(Icons.warning_amber_rounded, color: p.bad, size: 20),
        const SizedBox(width: 10),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(_error!, style: TextStyle(color: p.bad)),
              if (_errorDetail != null)
                Padding(
                  padding: const EdgeInsets.only(top: 4),
                  child: Text(
                    _errorDetail!,
                    textDirection: TextDirection.ltr,
                    style: TextStyle(color: p.mute, fontSize: 11, height: 1.3),
                  ),
                ),
            ],
          ),
        ),
      ],
    ),
  );

  Widget _chips(VideoInfo info) => Wrap(
    spacing: 8,
    runSpacing: 8,
    children: [
      for (final o in info.options)
        QualityChip(
          label: qualityLabel(o),
          selected: _selected?.id == o.id,
          onTap: () => setState(() => _selected = o),
        ),
    ],
  );

  Widget _downloadButton(NzPalette p, String label) => Semantics(
    button: true,
    label: label,
    child: Material(
      color: p.accent,
      borderRadius: BorderRadius.circular(14),
      child: InkWell(
        borderRadius: BorderRadius.circular(14),
        onTap: _start,
        child: Padding(
          padding: const EdgeInsets.symmetric(vertical: 14),
          child: Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Icon(Icons.download_rounded, color: p.onAccent, size: 20),
              const SizedBox(width: 8),
              Text(label, style: display(p, 16).copyWith(color: p.onAccent)),
            ],
          ),
        ),
      ),
    ),
  );

  Widget _clipPanel(NzPalette p, VideoInfo info) => SurfaceCard(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Text('تنزيل جزء من الفيديو', style: TextStyle(color: p.text, fontWeight: FontWeight.w700)),
        const SizedBox(height: 5),
        Text(
          'لروابط الفيديو المباشرة فقط حاليًا. اكتب وقت البداية والنهاية.',
          style: TextStyle(color: p.mute, fontSize: 12),
        ),
        const SizedBox(height: 12),
        Row(
          children: [
            Expanded(
              child: TextField(
                controller: _clipStartController,
                enabled: !_clipRunning,
                textDirection: TextDirection.ltr,
                keyboardType: TextInputType.datetime,
                decoration: const InputDecoration(labelText: 'من', hintText: '00:00'),
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: TextField(
                controller: _clipEndController,
                enabled: !_clipRunning,
                textDirection: TextDirection.ltr,
                keyboardType: TextInputType.datetime,
                decoration: const InputDecoration(labelText: 'إلى', hintText: '00:30'),
              ),
            ),
          ],
        ),
        if (_clipRunning) ...[
          const SizedBox(height: 10),
          ValueListenableBuilder<int>(
            valueListenable: _api.toolProgress,
            builder: (context, value, _) => Column(
              children: [
                LinearProgressIndicator(value: value > 0 ? value / 100 : null),
                const SizedBox(height: 4),
                Text(value > 0 ? '$value%' : 'جارٍ تجهيز المقطع', style: TextStyle(color: p.mute, fontSize: 11)),
                Align(
                  alignment: Alignment.centerLeft,
                  child: TextButton.icon(
                    onPressed: () => _api.toolCancel(),
                    icon: const Icon(Icons.close_rounded, size: 16),
                    label: const Text('إلغاء'),
                  ),
                ),
              ],
            ),
          ),
        ],
        const SizedBox(height: 12),
        FilledButton.tonalIcon(
          onPressed: _clipRunning ? null : () => _downloadClip(info),
          icon: _clipRunning
              ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
              : const Icon(Icons.content_cut_rounded),
          label: Text(_clipRunning ? 'جارٍ تنزيل المقطع' : 'تنزيل الجزء المحدد'),
        ),
      ],
    ),
  );

  List<Widget> _ready(NzPalette p, VideoInfo info) {
    final size = formatBytes(_selected?.size);
    return [
      ClipRRect(
        borderRadius: BorderRadius.circular(16),
        child: Container(
          color: p.surface,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              AspectRatio(
                aspectRatio: 16 / 9,
                child: Stack(
                  fit: StackFit.expand,
                  children: [
                    if (info.thumbnail != null)
                      Image.network(
                        info.thumbnail!,
                        fit: BoxFit.cover,
                        errorBuilder: (_, _, _) => Container(color: p.raise),
                      )
                    else
                      Container(color: p.raise),
                    Center(
                      child: Container(
                        width: 44,
                        height: 44,
                        decoration: const BoxDecoration(color: Color(0xD9FFFFFF), shape: BoxShape.circle),
                        child: Icon(_selected?.id == 'cbz' ? Icons.menu_book_rounded : Icons.play_arrow_rounded, color: const Color(0xFFC8202C)),
                      ),
                    ),
                    if (formatDuration(info.duration).isNotEmpty)
                      PositionedDirectional(
                        end: 8,
                        bottom: 8,
                        child: Container(
                          padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 1),
                          decoration: BoxDecoration(
                            color: const Color(0xA6000000),
                            borderRadius: BorderRadius.circular(6),
                          ),
                          child: Text(
                            formatDuration(info.duration),
                            style: const TextStyle(color: Colors.white, fontSize: 11),
                            textDirection: TextDirection.ltr,
                          ),
                        ),
                      ),
                  ],
                ),
              ),
              Padding(
                padding: const EdgeInsets.all(12),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      info.title,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(fontWeight: FontWeight.w600, color: p.text),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      [if (info.site != null) info.site!, if (size.isNotEmpty) size].join(' · '),
                      style: TextStyle(color: p.mute, fontSize: 12),
                      textDirection: TextDirection.ltr,
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
      const SizedBox(height: 14),
      _chips(info),
      if (info.site == 'HTTP' && _selected?.kind == 'video') ...[
        const SizedBox(height: 14),
        _clipPanel(p, info),
      ],
      const SizedBox(height: 18),
      _downloadButton(p, S.download),
    ];
  }

  List<Widget> _playlist(NzPalette p, VideoInfo info) => [
    SurfaceCard(
      child: Row(
        children: [
          ClipRRect(
            borderRadius: BorderRadius.circular(10),
            child: SizedBox(
              width: 72,
              height: 72,
              child: info.thumbnail == null
                  ? Container(
                      color: p.raise,
                      child: Icon(Icons.queue_music_rounded, color: p.mute),
                    )
                  : Image.network(
                      info.thumbnail!,
                      fit: BoxFit.cover,
                      errorBuilder: (_, _, _) => Container(color: p.raise),
                    ),
            ),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(S.playlist, style: TextStyle(color: p.mute, fontSize: 12)),
                Text(
                  info.title,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(fontWeight: FontWeight.w600, color: p.text),
                ),
                Text(
                  [if (info.site != null) info.site!, S.items(info.items.length)].join(' · '),
                  style: TextStyle(color: p.mute, fontSize: 12),
                ),
              ],
            ),
          ),
        ],
      ),
    ),
    const SizedBox(height: 14),
    _chips(info),
    const SizedBox(height: 10),
    PlaylistPicker(items: info.items, selected: _picked, onChanged: (s) => setState(() => _picked = s)),
  ];
}
''), '');
      if (value.isNotEmpty && !urls.contains(value)) urls.add(value);
    }
    return urls;
  }

  void _submit(String text) {
    final urls = _extractUrls(text);
    if (urls.isEmpty) {
      setState(() {
        _error = S.noLinkFound;
        _info = null;
      });
      return;
    }
    if (urls.length > 1) {
      _queueMultiple(urls);
      return;
    }
    _controller.text = urls.single;
    _load(urls.single);
  }

  Future<void> _queueMultiple(List<String> urls) async {
    if (_loading) return;
    const maxLinks = 20;
    const maxQueuedItems = 100;
    final selectedUrls = urls.take(maxLinks).toList();
    final failures = <String>[];
    var queuedItems = 0;
    var skippedPlaylistItems = 0;

    setState(() {
      _loading = true;
      _error = null;
      _errorDetail = null;
      _info = null;
      _selected = null;
    });

    try {
      final preference = await _api.getPref('default_quality');
      await _api.askNotifications();
      for (final url in selectedUrls) {
        try {
          final info = await _api.info(url);
          final option = pickQuality(info.options, preference);
          if (info.isPlaylist) {
            final remaining = maxQueuedItems - queuedItems;
            if (remaining <= 0) {
              failures.add('${Uri.tryParse(url)?.host ?? url}: تم الوصول إلى حد 100 عنصر في الدفعة');
              continue;
            }
            final items = info.items.take(remaining).toList();
            if (items.isEmpty) {
              failures.add('${Uri.tryParse(url)?.host ?? url}: القائمة فارغة');
              continue;
            }
            await _api.enqueueBatch(info, items, option);
            queuedItems += items.length;
            skippedPlaylistItems += info.items.length - items.length;
          } else {
            if (queuedItems >= maxQueuedItems) {
              failures.add('${Uri.tryParse(url)?.host ?? url}: تم الوصول إلى حد 100 عنصر في الدفعة');
              continue;
            }
            await _api.enqueue(info, option);
            queuedItems++;
          }
        } catch (error) {
          final host = Uri.tryParse(url)?.host ?? url;
          final reason = error is EngineFailure
              ? (error.message.isNotEmpty ? error.message : error.code)
              : error.toString();
          failures.add('$host: ${reason.length > 140 ? reason.substring(0, 140) : reason}');
        }
      }
      if (urls.length > maxLinks) {
        failures.add('لم يتم فحص ${urls.length - maxLinks} رابط إضافي؛ الحد الأقصى 20 رابطًا في المرة الواحدة.');
      }
    } finally {
      if (mounted) setState(() => _loading = false);
    }

    if (!mounted) return;
    if (queuedItems > 0) {
      _controller.text = failures.isEmpty ? '' : selectedUrls.where((url) =>
        failures.any((failure) => failure.startsWith(Uri.tryParse(url)?.host ?? url))).join('\\n');
      widget.onStarted();
      final note = skippedPlaylistItems > 0
          ? ' (تم تأجيل $skippedPlaylistItems عنصرًا لتجنب تضخم الدفعة)'
          : '';
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('تمت إضافة $queuedItems عنصرًا إلى قائمة التحميل$note')),
      );
    }
    if (failures.isNotEmpty) {
      await showDialog<void>(
        context: context,
        builder: (dialogContext) => AlertDialog(
          title: const Text('نتيجة إضافة الروابط'),
          content: SizedBox(
            width: double.maxFinite,
            child: SingleChildScrollView(
              child: Text(failures.join('\\n')),
            ),
          ),
          actions: [
            TextButton(onPressed: () => Navigator.pop(dialogContext), child: const Text('حسنًا')),
          ],
        ),
      );
    } else if (mounted) {
      _clear();
    }
  }

  Future<void> _load(String url) async {
    final token = ++_token;
    _lastUrl = url;
    setState(() {
      _loading = true;
      _error = null;
      _errorDetail = null;
      _info = null;
      _selected = null;
    });
    try {
      final info = await _api.info(url);
      final pref = await _api.getPref('default_quality');
      if (!mounted || token != _token) return;
      setState(() {
        _info = info;
        _selected = pickQuality(info.options, pref);
        _picked = info.isTorrent ? {if (info.items.isNotEmpty) 0} : {for (var i = 0; i < info.items.length; i++) i};
        _loading = false;
      });
    } on EngineFailure catch (e) {
      if (!mounted || token != _token) return;
      setState(() {
        _error = S.error(e.code);
        final details = [e.message, e.diagnostic, e.runtime].where((s) => s.trim().isNotEmpty).join(' · ');
        _errorDetail = _scrub(details);
        _loading = false;
      });
    } catch (_) {
      if (!mounted || token != _token) return;
      setState(() {
        _error = S.error(null);
        _loading = false;
      });
    }
  }

  String? _scrub(String message) {
    final text = message.replaceAll(RegExp(r'https?://\S+'), '').replaceAll(RegExp(r'\s+'), ' ').trim();
    if (text.isEmpty) return null;
    return text.length > 600 ? '${text.substring(0, 600)}...' : text;
  }

  int? _parseClipTime(String raw) {
    final parts = raw.trim().split(':');
    if (parts.length != 2 && parts.length != 3) return null;
    final values = parts.map(int.tryParse).toList();
    if (values.any((value) => value == null || value < 0)) return null;
    if (values.last! >= 60) return null;
    if (parts.length == 3 && values[1]! >= 60) return null;
    final seconds = parts.length == 2
        ? values[0]! * 60 + values[1]!
        : values[0]! * 3600 + values[1]! * 60 + values[2]!;
    return seconds * 1000;
  }

  Future<void> _downloadClip(VideoInfo info) async {
    final start = _parseClipTime(_clipStartController.text);
    final end = _parseClipTime(_clipEndController.text);
    if (start == null || end == null || end <= start) {
      _showClipMessage('اكتب وقت البداية والنهاية بصيغة دقائق:ثوانٍ أو ساعات:دقائق:ثوانٍ');
      return;
    }
    if (_clipRunning) return;
    setState(() => _clipRunning = true);
    _api.toolProgress.value = 0;
    try {
      final result = await _api.toolRun({
        'op': 'remoteTrim',
        'uri': info.url,
        'name': info.title,
        'startMs': start,
        'endMs': end,
      });
      if (result['code'] == 'canceled') {
        if (mounted) _showClipMessage('تم إلغاء تنزيل المقطع');
        return;
      }
      if (result['ok'] != true) {
        throw EngineFailure(result['code'] as String? ?? 'failed', result['message'] as String? ?? '');
      }
      if (!mounted) return;
      _showClipMessage("تم حفظ المقطع: ${result['name'] ?? 'video_clip.mp4'}");
    } catch (error) {
      final message = error is EngineFailure ? error.message : error.toString();
      if (mounted) _showClipMessage('تعذر تنزيل المقطع: $message');
    } finally {
      if (mounted) setState(() => _clipRunning = false);
    }
  }

  void _showClipMessage(String message) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(message)));
  }

  Future<void> _start() async {
    final info = _info;
    final option = _selected;
    if (info == null || option == null) return;
    if (info.isPlaylist && _picked.isEmpty) return;
    await _api.askNotifications();
    if (info.isPlaylist) {
      final ordered = _picked.toList()..sort();
      await _api.enqueueBatch(info, [for (final i in ordered) info.items[i]], option);
    } else {
      await _api.enqueue(info, option);
    }
    if (!mounted) return;
    _clear();
    ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text(S.started)));
    widget.onStarted();
  }

  @override
  Widget build(BuildContext context) => Stack(
    children: [
      _page(context),
      Positioned(right: 16, bottom: _info?.isPlaylist == true ? 84 : 16, child: const ChannelButton()),
    ],
  );

  Widget _page(BuildContext context) {
    final p = context.nz;
    return SafeArea(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const PageHeader(title: S.appName, leading: BrandMark()),
          Expanded(
            child: ListView(
              padding: const EdgeInsets.fromLTRB(16, 4, 16, 84),
              children: [
                _field(p),
                Align(
                  alignment: Alignment.centerLeft,
                  child: TextButton.icon(
                    onPressed: _loading ? null : _pickTorrent,
                    icon: const Icon(Icons.file_open_rounded, size: 18),
                    label: const Text('فتح ملف تورنت'),
                  ),
                ),
                const SizedBox(height: 8),
                if (_loading) _loadingBox(p),
                if (_error != null) _errorBox(p),
                if (_info != null) ...(_info!.isPlaylist ? _playlist(p, _info!) : _ready(p, _info!)),
              ],
            ),
          ),
          // A long playlist scrolls under the button, so the button stays in reach.
          if (_info?.isPlaylist == true)
            Container(
              padding: const EdgeInsets.fromLTRB(16, 10, 16, 12),
              decoration: BoxDecoration(
                color: p.bg,
                border: Border(top: BorderSide(color: p.line)),
              ),
              child: _downloadButton(p, S.downloadSelected(_picked.length)),
            ),
        ],
      ),
    );
  }

  // The field takes the full width; one trailing icon pastes when empty and clears when filled.
  Widget _field(NzPalette p) {
    final empty = _controller.text.isEmpty;
    return TextField(
      controller: _controller,
      keyboardType: TextInputType.url,
      textDirection: TextDirection.ltr,
      textInputAction: TextInputAction.go,
      onSubmitted: _submit,
      style: TextStyle(color: p.text, fontSize: 14),
      decoration: InputDecoration(
        hintText: S.pasteHint,
        hintTextDirection: TextDirection.rtl,
        hintStyle: TextStyle(color: p.mute),
        filled: true,
        fillColor: p.surface,
        contentPadding: const EdgeInsets.symmetric(horizontal: 14, vertical: 16),
        enabledBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(14),
          borderSide: BorderSide(color: p.line),
        ),
        focusedBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(14),
          borderSide: BorderSide(color: p.accent, width: 1.5),
        ),
        suffixIcon: IconButton(
          tooltip: empty ? S.paste : S.clear,
          onPressed: empty ? _paste : _clear,
          icon: Icon(empty ? Icons.content_paste_rounded : Icons.close_rounded, color: empty ? p.accent : p.mute),
        ),
      ),
    );
  }

  Widget _loadingBox(NzPalette p) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 28),
    child: Column(
      children: [
        SizedBox(width: 26, height: 26, child: CircularProgressIndicator(strokeWidth: 3, color: p.accent)),
        const SizedBox(height: 12),
        Text(S.checking, style: TextStyle(color: p.mute)),
        const SizedBox(height: 6),
        Text(S.waitPrayer, style: TextStyle(color: p.ok, fontSize: 13)),
      ],
    ),
  );

  Widget _errorBox(NzPalette p) => SurfaceCard(
    child: Row(
      children: [
        Icon(Icons.warning_amber_rounded, color: p.bad, size: 20),
        const SizedBox(width: 10),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(_error!, style: TextStyle(color: p.bad)),
              if (_errorDetail != null)
                Padding(
                  padding: const EdgeInsets.only(top: 4),
                  child: Text(
                    _errorDetail!,
                    textDirection: TextDirection.ltr,
                    style: TextStyle(color: p.mute, fontSize: 11, height: 1.3),
                  ),
                ),
            ],
          ),
        ),
      ],
    ),
  );

  Widget _chips(VideoInfo info) => Wrap(
    spacing: 8,
    runSpacing: 8,
    children: [
      for (final o in info.options)
        QualityChip(
          label: qualityLabel(o),
          selected: _selected?.id == o.id,
          onTap: () => setState(() => _selected = o),
        ),
    ],
  );

  Widget _downloadButton(NzPalette p, String label) => Semantics(
    button: true,
    label: label,
    child: Material(
      color: p.accent,
      borderRadius: BorderRadius.circular(14),
      child: InkWell(
        borderRadius: BorderRadius.circular(14),
        onTap: _start,
        child: Padding(
          padding: const EdgeInsets.symmetric(vertical: 14),
          child: Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Icon(Icons.download_rounded, color: p.onAccent, size: 20),
              const SizedBox(width: 8),
              Text(label, style: display(p, 16).copyWith(color: p.onAccent)),
            ],
          ),
        ),
      ),
    ),
  );

  Widget _clipPanel(NzPalette p, VideoInfo info) => SurfaceCard(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Text('تنزيل جزء من الفيديو', style: TextStyle(color: p.text, fontWeight: FontWeight.w700)),
        const SizedBox(height: 5),
        Text(
          'لروابط الفيديو المباشرة فقط حاليًا. اكتب وقت البداية والنهاية.',
          style: TextStyle(color: p.mute, fontSize: 12),
        ),
        const SizedBox(height: 12),
        Row(
          children: [
            Expanded(
              child: TextField(
                controller: _clipStartController,
                enabled: !_clipRunning,
                textDirection: TextDirection.ltr,
                keyboardType: TextInputType.datetime,
                decoration: const InputDecoration(labelText: 'من', hintText: '00:00'),
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: TextField(
                controller: _clipEndController,
                enabled: !_clipRunning,
                textDirection: TextDirection.ltr,
                keyboardType: TextInputType.datetime,
                decoration: const InputDecoration(labelText: 'إلى', hintText: '00:30'),
              ),
            ),
          ],
        ),
        if (_clipRunning) ...[
          const SizedBox(height: 10),
          ValueListenableBuilder<int>(
            valueListenable: _api.toolProgress,
            builder: (context, value, _) => Column(
              children: [
                LinearProgressIndicator(value: value > 0 ? value / 100 : null),
                const SizedBox(height: 4),
                Text(value > 0 ? '$value%' : 'جارٍ تجهيز المقطع', style: TextStyle(color: p.mute, fontSize: 11)),
                Align(
                  alignment: Alignment.centerLeft,
                  child: TextButton.icon(
                    onPressed: () => _api.toolCancel(),
                    icon: const Icon(Icons.close_rounded, size: 16),
                    label: const Text('إلغاء'),
                  ),
                ),
              ],
            ),
          ),
        ],
        const SizedBox(height: 12),
        FilledButton.tonalIcon(
          onPressed: _clipRunning ? null : () => _downloadClip(info),
          icon: _clipRunning
              ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
              : const Icon(Icons.content_cut_rounded),
          label: Text(_clipRunning ? 'جارٍ تنزيل المقطع' : 'تنزيل الجزء المحدد'),
        ),
      ],
    ),
  );

  List<Widget> _ready(NzPalette p, VideoInfo info) {
    final size = formatBytes(_selected?.size);
    return [
      ClipRRect(
        borderRadius: BorderRadius.circular(16),
        child: Container(
          color: p.surface,
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              AspectRatio(
                aspectRatio: 16 / 9,
                child: Stack(
                  fit: StackFit.expand,
                  children: [
                    if (info.thumbnail != null)
                      Image.network(
                        info.thumbnail!,
                        fit: BoxFit.cover,
                        errorBuilder: (_, _, _) => Container(color: p.raise),
                      )
                    else
                      Container(color: p.raise),
                    Center(
                      child: Container(
                        width: 44,
                        height: 44,
                        decoration: const BoxDecoration(color: Color(0xD9FFFFFF), shape: BoxShape.circle),
                        child: Icon(_selected?.id == 'cbz' ? Icons.menu_book_rounded : Icons.play_arrow_rounded, color: const Color(0xFFC8202C)),
                      ),
                    ),
                    if (formatDuration(info.duration).isNotEmpty)
                      PositionedDirectional(
                        end: 8,
                        bottom: 8,
                        child: Container(
                          padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 1),
                          decoration: BoxDecoration(
                            color: const Color(0xA6000000),
                            borderRadius: BorderRadius.circular(6),
                          ),
                          child: Text(
                            formatDuration(info.duration),
                            style: const TextStyle(color: Colors.white, fontSize: 11),
                            textDirection: TextDirection.ltr,
                          ),
                        ),
                      ),
                  ],
                ),
              ),
              Padding(
                padding: const EdgeInsets.all(12),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      info.title,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(fontWeight: FontWeight.w600, color: p.text),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      [if (info.site != null) info.site!, if (size.isNotEmpty) size].join(' · '),
                      style: TextStyle(color: p.mute, fontSize: 12),
                      textDirection: TextDirection.ltr,
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
      const SizedBox(height: 14),
      _chips(info),
      if (info.site == 'HTTP' && _selected?.kind == 'video') ...[
        const SizedBox(height: 14),
        _clipPanel(p, info),
      ],
      const SizedBox(height: 18),
      _downloadButton(p, S.download),
    ];
  }

  List<Widget> _playlist(NzPalette p, VideoInfo info) => [
    SurfaceCard(
      child: Row(
        children: [
          ClipRRect(
            borderRadius: BorderRadius.circular(10),
            child: SizedBox(
              width: 72,
              height: 72,
              child: info.thumbnail == null
                  ? Container(
                      color: p.raise,
                      child: Icon(Icons.queue_music_rounded, color: p.mute),
                    )
                  : Image.network(
                      info.thumbnail!,
                      fit: BoxFit.cover,
                      errorBuilder: (_, _, _) => Container(color: p.raise),
                    ),
            ),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(S.playlist, style: TextStyle(color: p.mute, fontSize: 12)),
                Text(
                  info.title,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(fontWeight: FontWeight.w600, color: p.text),
                ),
                Text(
                  [if (info.site != null) info.site!, S.items(info.items.length)].join(' · '),
                  style: TextStyle(color: p.mute, fontSize: 12),
                ),
              ],
            ),
          ),
        ],
      ),
    ),
    const SizedBox(height: 14),
    _chips(info),
    const SizedBox(height: 10),
    PlaylistPicker(items: info.items, selected: _picked, onChanged: (s) => setState(() => _picked = s)),
  ];
}
