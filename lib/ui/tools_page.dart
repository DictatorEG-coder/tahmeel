import 'package:flutter/material.dart';

import '../core/format.dart';
import '../core/strings.dart';
import '../core/theme.dart';
import '../engine/engine_api.dart';
import '../engine/models.dart';
import 'quality.dart';
import 'widgets/common.dart';

enum _Tool { subs, trim, compress, convert, audio }

/// Subtitle download and the file tools. Everything here does real work in native code; nothing is a placeholder.
class ToolsPage extends StatefulWidget {
  const ToolsPage({super.key});

  @override
  State<ToolsPage> createState() => _ToolsPageState();
}

class _ToolsPageState extends State<ToolsPage> {
  final _api = EngineApi.instance;
  _Tool _tool = _Tool.subs;
  Map<String, dynamic>? _media;
  bool _busy = false;
  String? _note;
  bool _noteOk = false;

  final _url = TextEditingController();
  final _start = TextEditingController(text: '00:00');
  final _end = TextEditingController();
  final _name = TextEditingController();
  List<SubtitleTrack>? _tracks;
  int _track = -1;
  String _level = 'medium';
  bool _exact = false;
  int _kbps = 0;

  @override
  void dispose() {
    _url.dispose();
    _start.dispose();
    _end.dispose();
    _name.dispose();
    super.dispose();
  }

  int get _durationMs => (_media?['durationMs'] as num?)?.toInt() ?? 0;

  static int? _parse(String text) {
    final parts = text.trim().split(':');
    if (parts.isEmpty || parts.length > 3) return null;
    var total = 0.0;
    for (final part in parts) {
      final v = double.tryParse(part);
      if (v == null || v < 0) return null;
      total = total * 60 + v;
    }
    return (total * 1000).round();
  }

  static String _time(int ms) {
    final s = (ms / 1000).round();
    String two(int v) => v.toString().padLeft(2, '0');
    return s >= 3600 ? '${s ~/ 3600}:${two((s % 3600) ~/ 60)}:${two(s % 60)}' : '${two(s ~/ 60)}:${two(s % 60)}';
  }

  void _say(String text, {bool ok = false}) {
    if (!mounted) return;
    setState(() {
      _note = text;
      _noteOk = ok;
    });
  }

  Future<void> _pick() async {
    try {
      final m = await _api.pickMedia();
      if (m == null || !mounted) return;
      setState(() {
        _media = m;
        _note = null;
        _end.text = _time((m['durationMs'] as num?)?.toInt() ?? 0);
        _start.text = '00:00';
        _name.clear();
        _kbps = 0;
        _exact = false;
        if (m['audioIsAac'] != true) _kbps = 192;
      });
    } catch (_) {
      _say(S.toolError(null));
    }
  }

  Future<void> _search() async {
    final url = _url.text.trim();
    if (url.isEmpty) return;
    setState(() {
      _busy = true;
      _note = null;
      _tracks = null;
      _track = -1;
    });
    try {
      final tracks = await _api.subtitles(url);
      if (!mounted) return;
      setState(() {
        _tracks = tracks;
        if (tracks.isNotEmpty) _track = 0;
      });
    } on EngineFailure catch (e) {
      _say(S.error(e.code));
    } catch (_) {
      _say(S.error(null));
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _saveSubtitle() async {
    final tracks = _tracks;
    if (tracks == null || _track < 0) return;
    setState(() {
      _busy = true;
      _note = null;
    });
    try {
      final name = await _api.subtitleSave(_url.text.trim(), tracks[_track]);
      _say(S.savedAs('$name.srt'), ok: true);
    } on EngineFailure catch (e) {
      _say(S.error(e.code));
    } catch (_) {
      _say(S.error(null));
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _run(String op, Map<String, dynamic> extra) async {
    final media = _media;
    if (media == null) return;
    setState(() {
      _busy = true;
      _note = null;
    });
    _api.toolProgress.value = 0;
    try {
      final res = await _api.toolRun({'op': op, 'uri': media['uri'], ...extra});
      if (res['ok'] != true) {
        _say(S.toolError(res['code'] as String?));
        return;
      }
      final lines = <String>[S.savedAs(res['name'] as String? ?? '')];
      final before = (res['inputSize'] as num?)?.toInt() ?? 0;
      final after = (res['size'] as num?)?.toInt() ?? 0;
      if (op == 'compress' && before > 0 && after > 0) {
        final pct = ((1 - after / before) * 100).round();
        lines.add(pct >= 0 ? S.shrunk(pct) : S.grew(-pct));
        lines.add('${formatBytes(before)} ← ${formatBytes(after)}');
      }
      final start = (res['actualStartMs'] as num?)?.toInt();
      final asked = extra['startMs'] as int?;
      if (op == 'trim' && start != null && asked != null && (asked - start).abs() > 500) {
        lines.add(S.startedAt(_time(start)));
      }
      if (res['reencoded'] == true) lines.add(S.reencoded);
      _say(lines.join('\n'), ok: true);
    } catch (_) {
      _say(S.toolError(null));
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  void _runTrim() {
    final a = _parse(_start.text);
    final b = _parse(_end.text);
    if (a == null || b == null || b <= a || (_durationMs > 0 && a >= _durationMs)) {
      _say(S.toolError('range'));
      return;
    }
    _run('trim', {'startMs': a, 'endMs': b, 'exact': _exact, 'name': _name.text});
  }

  @override
  Widget build(BuildContext context) {
    final p = context.nz;
    return SafeArea(
      child: ListView(
        children: [
          const PageHeader(title: S.tools),
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 4, 16, 24),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    for (final (t, label) in const [
                      (_Tool.subs, S.toolSubs),
                      (_Tool.trim, S.toolTrim),
                      (_Tool.compress, S.toolCompress),
                      (_Tool.convert, S.toolConvert),
                      (_Tool.audio, S.toolAudio),
                    ])
                      QualityChip(
                        label: label,
                        selected: _tool == t,
                        onTap: () {
                          if (_busy) return;
                          setState(() {
                            _tool = t;
                            _note = null;
                          });
                        },
                      ),
                  ],
                ),
                const SizedBox(height: 16),
                if (_tool == _Tool.subs) _subs(p) else ..._fileTool(p),
                if (_busy) ...[
                  const SizedBox(height: 16),
                  ValueListenableBuilder<int>(
                    valueListenable: _api.toolProgress,
                    builder: (_, v, _) => Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(S.working, style: TextStyle(color: p.mute, fontSize: 12)),
                        const SizedBox(height: 6),
                        LinearProgressIndicator(
                          value: _tool == _Tool.subs || v <= 0 ? null : v / 100,
                          color: p.accent,
                          backgroundColor: p.raise,
                        ),
                      ],
                    ),
                  ),
                  if (_tool != _Tool.subs) ...[
                    const SizedBox(height: 8),
                    SoftButton(label: S.cancel, icon: Icons.close_rounded, onTap: _api.toolCancel),
                  ],
                ],
                if (_note != null) ...[
                  const SizedBox(height: 16),
                  SurfaceCard(
                    child: Text(_note!, style: TextStyle(color: _noteOk ? p.ok : p.bad, height: 1.5)),
                  ),
                ],
              ],
            ),
          ),
        ],
      ),
    );
  }

  Widget _subs(NzPalette p) {
    final tracks = _tracks;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        TextField(
          controller: _url,
          enabled: !_busy,
          textDirection: TextDirection.ltr,
          keyboardType: TextInputType.url,
          decoration: const InputDecoration(hintText: S.pasteHint),
          onSubmitted: (_) => _search(),
        ),
        const SizedBox(height: 10),
        SoftButton(label: S.subsSearch, icon: Icons.search_rounded, onTap: _busy ? () {} : _search),
        if (tracks != null) ...[
          const SizedBox(height: 16),
          if (tracks.isEmpty)
            Text(S.subsNone, style: TextStyle(color: p.mute))
          else ...[
            Text(S.subsPick, style: TextStyle(color: p.mute, fontSize: 12)),
            const SizedBox(height: 8),
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                for (var i = 0; i < tracks.length; i++)
                  QualityChip(
                    label: tracks[i].auto ? '${tracks[i].name} (${S.subsAuto})' : tracks[i].name,
                    selected: _track == i,
                    onTap: () => setState(() => _track = i),
                  ),
              ],
            ),
            const SizedBox(height: 12),
            SoftButton(label: S.subsSave, icon: Icons.subtitles_outlined, onTap: _busy ? () {} : _saveSubtitle),
          ],
        ],
      ],
    );
  }

  List<Widget> _fileTool(NzPalette p) {
    final m = _media;
    final picker = SurfaceCard(
      child: Row(
        children: [
          Expanded(
            child: m == null
                ? Text(S.pickFileFirst, style: TextStyle(color: p.mute))
                : Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(m['name'] as String? ?? '', maxLines: 1, overflow: TextOverflow.ellipsis),
                      const SizedBox(height: 2),
                      Text(
                        '${S.sizeOf(formatBytes(m['size'] as num?))} · ${S.lengthOf(_time(_durationMs))}',
                        style: TextStyle(color: p.mute, fontSize: 12),
                      ),
                    ],
                  ),
          ),
          const SizedBox(width: 8),
          SoftButton(label: S.pickFile, icon: Icons.folder_open_rounded, onTap: _busy ? () {} : _pick),
        ],
      ),
    );
    if (m == null) return [picker];
    final body = switch (_tool) {
      _Tool.trim => _trim(p),
      _Tool.compress => _compress(p, m),
      _Tool.convert => _simple(p, S.convertNote, S.convertRun, () => _run('convert', {})),
      _ => _audio(p, m),
    };
    return [
      picker,
      const SizedBox(height: 6),
      Text(S.originalKept, style: TextStyle(color: p.mute, fontSize: 11.5)),
      const SizedBox(height: 16),
      body,
    ];
  }

  Widget _simple(NzPalette p, String note, String label, VoidCallback run) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Text(note, style: TextStyle(color: p.mute, fontSize: 12.5, height: 1.5)),
      const SizedBox(height: 12),
      FilledButton(onPressed: _busy ? null : run, child: Text(label)),
    ],
  );

  Widget _trim(NzPalette p) {
    final a = _parse(_start.text);
    final b = _parse(_end.text);
    final length = a != null && b != null && b > a ? _time(b - a) : '';
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Expanded(child: _timeField(_start, S.trimStart)),
            const SizedBox(width: 10),
            Expanded(child: _timeField(_end, S.trimEnd)),
          ],
        ),
        const SizedBox(height: 6),
        Text(
          length.isEmpty ? S.trimHint : S.lengthOf(length),
          style: TextStyle(color: p.mute, fontSize: 12),
        ),
        const SizedBox(height: 12),
        TextField(
          controller: _name,
          enabled: !_busy,
          decoration: const InputDecoration(hintText: S.trimName),
        ),
        if (_media?['hasVideo'] == true) ...[
          const SizedBox(height: 12),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              QualityChip(label: S.trimFast, selected: !_exact, onTap: () => setState(() => _exact = false)),
              QualityChip(label: S.trimExact, selected: _exact, onTap: () => setState(() => _exact = true)),
            ],
          ),
          const SizedBox(height: 6),
          Text(_exact ? S.trimExactNote : S.trimFastNote, style: TextStyle(color: p.mute, fontSize: 12)),
        ],
        const SizedBox(height: 12),
        FilledButton(onPressed: _busy ? null : _runTrim, child: const Text(S.trimRun)),
      ],
    );
  }

  Widget _timeField(TextEditingController c, String label) => TextField(
    controller: c,
    enabled: !_busy,
    textDirection: TextDirection.ltr,
    keyboardType: TextInputType.datetime,
    decoration: InputDecoration(labelText: label),
    onChanged: (_) => setState(() {}),
  );

  Widget _compress(NzPalette p, Map<String, dynamic> m) {
    if (m['hasVideo'] != true) return Text(S.toolError('novideo'), style: TextStyle(color: p.bad));
    final estimates = (m['estimates'] as Map?)?.cast<String, dynamic>() ?? const {};
    final size = (m['size'] as num?)?.toInt() ?? 0;
    final est = (estimates[_level] as num?)?.toInt() ?? 0;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Wrap(
          spacing: 8,
          runSpacing: 8,
          children: [
            for (final (key, label) in const [
              ('light', S.compressLight),
              ('medium', S.compressMedium),
              ('strong', S.compressStrong),
            ])
              QualityChip(label: label, selected: _level == key, onTap: () => setState(() => _level = key)),
          ],
        ),
        const SizedBox(height: 8),
        if (est > 0) Text(S.estimated(formatBytes(est)), style: TextStyle(color: p.mute, fontSize: 12)),
        if (est > 0 && size > 0 && est >= size * 0.9)
          Text(S.compressMaybeBigger, style: TextStyle(color: p.bad, fontSize: 12)),
        const SizedBox(height: 12),
        FilledButton(onPressed: _busy ? null : () => _run('compress', {'level': _level}), child: const Text(S.compressRun)),
      ],
    );
  }

  Widget _audio(NzPalette p, Map<String, dynamic> m) {
    if (m['hasAudio'] != true) return Text(S.toolError('noaudio'), style: TextStyle(color: p.bad));
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Wrap(
          spacing: 8,
          runSpacing: 8,
          children: [
            if (m['audioIsAac'] == true)
              QualityChip(label: S.audioOriginal, selected: _kbps == 0, onTap: () => setState(() => _kbps = 0)),
            for (final k in const [128, 192])
              QualityChip(label: '$k kbps', selected: _kbps == k, onTap: () => setState(() => _kbps = k)),
          ],
        ),
        const SizedBox(height: 12),
        FilledButton(onPressed: _busy ? null : () => _run('audio', {'kbps': _kbps}), child: const Text(S.audioRun)),
      ],
    );
  }
}
