import 'dart:async';
import 'dart:io';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:pdfrx/pdfrx.dart';

import '../core/strings.dart';
import '../core/theme.dart';
import '../engine/engine_api.dart';
import '../engine/models.dart';
import '../reader/reader_parser.dart';
import 'widgets/channel_button.dart';

class ReaderPage extends StatefulWidget {
  const ReaderPage({super.key});

  @override
  State<ReaderPage> createState() => _ReaderPageState();
}

class _ReaderPageState extends State<ReaderPage> {
  final _api = EngineApi.instance;
  final _scroll = ScrollController();
  final _search = TextEditingController();
  Timer? _saveTimer;
  StreamSubscription<String>? _openSubscription;
  bool _controlsVisible = true;
  String? _path;
  String? _name;
  String? _extension;
  String? _error;
  List<ReaderSection> _sections = const [];
  List<ReaderImagePage> _mangaPages = const [];
  List<DownloadItem> _libraryItems = const [];
  bool _libraryLoading = false;
  bool _loading = false;
  double _fontSize = 17;
  String _query = '';

  @override
  void initState() {
    super.initState();
    _scroll.addListener(_scheduleBookmark);
    _openSubscription = _api.onOpenReaderPath.listen((path) => _openPath(path));
    _restoreLastDocument();
    _loadLibrary();
    _api.getPref('reader_font_size').then((value) {
      final size = double.tryParse(value ?? '');
      if (mounted && size != null && size >= 14 && size <= 26) { setState(() => _fontSize = size); }
    });
  }

  @override
  void dispose() {
    _saveTimer?.cancel();
    _openSubscription?.cancel();
    _scroll.removeListener(_scheduleBookmark);
    _scroll.dispose();
    _search.dispose();
    super.dispose();
  }


  Future<void> _loadLibrary() async {
    if (_libraryLoading) return;
    setState(() => _libraryLoading = true);
    try {
      final items = await _api.list();
      if (!mounted) return;
      setState(() {
        _libraryItems = items.where((item) => item.isDone && item.optionId == 'cbz').toList()
          ..sort((a, b) => b.createdAt.compareTo(a.createdAt));
        _libraryLoading = false;
      });
    } catch (_) {
      if (mounted) setState(() => _libraryLoading = false);
    }
  }

  Future<void> _openLibraryItem(DownloadItem item) async {
    try {
      final opened = await _api.openReader(item.id);
      if (!opened && mounted) _showError('تعذر فتح الفصل. حدّث قائمة القراءة وحاول مرة أخرى.');
    } catch (error) {
      _showError('تعذر فتح الفصل: $error');
    }
  }

  Future<void> _restoreLastDocument() async {
    final path = await _api.getPref('reader_last_path');
    if (path == null || path.isEmpty || !await File(path).exists()) { return; }
    final offset = double.tryParse(await _api.getPref('reader_last_offset') ?? '') ?? 0;
    await _openPath(path, restoreOffset: offset);
  }

  Future<void> _pick() async {
    if (_loading) { return; }
    try {
      final file = await FilePicker.pickFile(
        type: FileType.custom,
        allowedExtensions: const ['pdf', 'epub', 'txt', 'md', 'html', 'htm', 'docx', 'cbz', 'zip'],
      );
      if (file == null) { return; }
      final path = file.path;
      if (path == null || path.isEmpty) {
        _showError('تعذر الوصول إلى مسار الملف من مدير الملفات');
        return;
      }
      await _openPath(path);
    } catch (error) {
      _showError('تعذر فتح مدير الملفات: $error');
    }
  }

  Future<void> _openPath(String path, {double restoreOffset = 0}) async {
    final extension = path.split('.').last.toLowerCase();
    if (!const {'pdf', 'epub', 'txt', 'md', 'html', 'htm', 'docx', 'cbz', 'zip'}.contains(extension)) {
      _showError('صيغة الملف غير مدعومة');
      return;
    }
    setState(() {
      _loading = true;
      _error = null;
      _path = null;
      _sections = const [];
      _mangaPages = const [];
      _query = '';
      _search.clear();
    });
    try {
      final file = File(path);
      final length = await file.length();
      final limit = extension == 'pdf' ? 250 * 1024 * 1024 : ReaderParser.maxStructuredFileBytes;
      if (length <= 0 || length > limit) {
        throw const FormatException('حجم الملف فارغ أو يتجاوز الحد الآمن للقراءة');
      }
      final bytes = await file.readAsBytes();
      final isComic = extension == 'cbz' || extension == 'zip';
      final mangaPages = isComic ? ReaderParser.extractComicPages(bytes) : const <ReaderImagePage>[];
      final sections = extension == 'pdf' || isComic
          ? const <ReaderSection>[]
          : ReaderParser.parse(extension, bytes);
      if (!mounted) { return; }
      setState(() {
        _path = path;
        _name = path.split(Platform.pathSeparator).last;
        _extension = extension;
        _sections = sections;
        _mangaPages = mangaPages;
        _loading = false;
      });
      await _api.setPref('reader_last_path', path);
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (!_scroll.hasClients) { return; }
        _scroll.jumpTo(restoreOffset.clamp(0.0, _scroll.position.maxScrollExtent).toDouble());
      });
    } catch (error) {
      if (!mounted) { return; }
      setState(() {
        _loading = false;
        _error = error is FormatException ? error.message : 'تعذر قراءة الملف: $error';
      });
    }
  }

  void _scheduleBookmark() {
    _saveTimer?.cancel();
    _saveTimer = Timer(const Duration(milliseconds: 900), () {
      if (_path != null && _scroll.hasClients) {
        _api.setPref('reader_last_offset', _scroll.offset.toStringAsFixed(1));
      }
    });
  }

  Future<void> _saveFont(double value) async {
    setState(() => _fontSize = value);
    await _api.setPref('reader_font_size', value.toStringAsFixed(1));
  }

  void _closeDocument() {
    if (_loading) return;
    setState(() {
      _path = null;
      _name = null;
      _extension = null;
      _sections = const [];
      _mangaPages = const [];
      _error = null;
      _query = '';
      _search.clear();
    });
    _loadLibrary();
  }

  void _showError(String message) {
    if (!mounted) { return; }
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(message)));
  }

  TextSpan _highlight(String source, Color normal, Color accent) {
    final query = _query.trim();
    if (query.isEmpty) { return TextSpan(text: source, style: TextStyle(color: normal, height: 1.9)); }
    final matches = RegExp(RegExp.escape(query), caseSensitive: false).allMatches(source);
    if (matches.isEmpty) { return TextSpan(text: source, style: TextStyle(color: normal, height: 1.9)); }
    final spans = <TextSpan>[];
    var cursor = 0;
    for (final match in matches) {
      if (match.start > cursor) { spans.add(TextSpan(text: source.substring(cursor, match.start))); }
      spans.add(TextSpan(
        text: source.substring(match.start, match.end),
        style: TextStyle(backgroundColor: accent.withValues(alpha: .22), fontWeight: FontWeight.w700),
      ));
      cursor = match.end;
    }
    if (cursor < source.length) { spans.add(TextSpan(text: source.substring(cursor))); }
    return TextSpan(style: TextStyle(color: normal, height: 1.9), children: spans);
  }

  @override
  Widget build(BuildContext context) {
    final p = context.nz;
    return Stack(
      children: [
        SafeArea(
          child: NotificationListener<UserScrollNotification>(
            onNotification: (notification) {
              final show = notification.direction == ScrollDirection.forward;
              if (_controlsVisible != show && notification.direction != ScrollDirection.idle) {
                setState(() => _controlsVisible = show);
              }
              return false;
            },
            child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              AnimatedSize(
                duration: const Duration(milliseconds: 180),
                curve: Curves.easeOut,
                alignment: Alignment.topCenter,
                child: _controlsVisible ? Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(18, 16, 18, 12),
                child: Row(
                  children: [
                    if (_path != null)
                      IconButton(
                        tooltip: 'رجوع إلى قائمة القراءة',
                        onPressed: _loading ? null : _closeDocument,
                        icon: Icon(Icons.arrow_back_rounded, color: p.accent),
                      )
                    else
                      Icon(Icons.menu_book_rounded, color: p.accent, size: 25),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Text(S.reader, style: TextStyle(color: p.text, fontSize: 20, fontWeight: FontWeight.w700)),
                    ),
                    if (_path == null)
                      IconButton(
                        tooltip: 'تحديث قائمة القراءة',
                        onPressed: _libraryLoading ? null : _loadLibrary,
                        icon: Icon(Icons.refresh_rounded, color: p.accent),
                      ),
                    FilledButton.tonalIcon(
                      onPressed: _loading ? null : _pick,
                      icon: const Icon(Icons.folder_open_rounded, size: 18),
                      label: const Text('فتح ملف'),
                    ),
                  ],
                ),
              ),
              if (_path != null && _extension != 'pdf') ...[
                Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 16),
                  child: TextField(
                    controller: _search,
                    onChanged: (value) => setState(() => _query = value),
                    decoration: InputDecoration(
                      hintText: 'ابحث داخل الملف',
                      prefixIcon: const Icon(Icons.search),
                      suffixIcon: _query.isEmpty
                          ? null
                          : IconButton(onPressed: () { _search.clear(); setState(() => _query = ''); }, icon: const Icon(Icons.close)),
                    ),
                  ),
                ),
                Padding(
                  padding: const EdgeInsets.fromLTRB(18, 4, 18, 2),
                  child: Row(
                    children: [
                      const Icon(Icons.text_fields_rounded, size: 17),
                      Expanded(
                        child: Slider(
                          min: 14,
                          max: 26,
                          divisions: 12,
                          value: _fontSize.clamp(14, 26),
                          onChanged: _saveFont,
                        ),
                      ),
                      Text(_fontSize.toStringAsFixed(0), style: TextStyle(color: p.mute)),
                    ],
                  ),
                ),
              ],
              if (_name != null)
                Padding(
                  padding: const EdgeInsets.fromLTRB(18, 0, 18, 8),
                  child: Text(_name!, maxLines: 1, overflow: TextOverflow.ellipsis,
                      style: TextStyle(color: p.mute, fontSize: 12)),
                ),
                  ],
                ) : const SizedBox.shrink(),
              ),
              Expanded(
                child: GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: () {
                    if (!_controlsVisible) setState(() => _controlsVisible = true);
                  },
                  child: _body(p),
                ),
              ),
            ],
          ),
          ),
        ),
        const Positioned(right: 16, bottom: 16, child: ChannelButton()),
      ],
    );
  }

  Widget _body(NzPalette p) {
    if (_loading) { return const Center(child: CircularProgressIndicator()); }
    if (_error != null) {
      return Center(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Text(_error!, textAlign: TextAlign.center, style: TextStyle(color: p.mute)),
        ),
      );
    }
    if (_path == null) {
      final query = _query.trim().toLowerCase();
      final matches = _libraryItems.where((item) => item.title.toLowerCase().contains(query)).toList();
      return Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 8, 16, 12),
            child: TextField(
              controller: _search,
              onChanged: (value) => setState(() => _query = value),
              decoration: InputDecoration(
                hintText: 'ابحث في فصول المانجا المحفوظة',
                prefixIcon: const Icon(Icons.search),
                suffixIcon: _query.isEmpty
                    ? null
                    : IconButton(onPressed: () { _search.clear(); setState(() => _query = ''); }, icon: const Icon(Icons.close)),
              ),
            ),
          ),
          Expanded(
            child: _libraryLoading
                ? const Center(child: CircularProgressIndicator())
                : _libraryItems.isEmpty
                    ? Center(
                        child: Padding(
                          padding: const EdgeInsets.all(28),
                          child: Column(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Icon(Icons.auto_stories_rounded, size: 58, color: p.mute),
                              const SizedBox(height: 14),
                              Text('قائمة القراءة فارغة', style: TextStyle(color: p.text, fontWeight: FontWeight.w700, fontSize: 17)),
                              const SizedBox(height: 8),
                              Text('فصول المانجا التي تنزّلها ستظهر هنا، ويمكنك البحث عنها وفتحها داخل التطبيق.',
                                  textAlign: TextAlign.center, style: TextStyle(color: p.mute, height: 1.7)),
                              const SizedBox(height: 18),
                              FilledButton.icon(onPressed: _pick, icon: const Icon(Icons.folder_open), label: const Text('فتح ملف')),
                            ],
                          ),
                        ),
                      )
                    : matches.isEmpty
                        ? Center(child: Text('لا توجد نتائج مطابقة', style: TextStyle(color: p.mute)))
                        : ListView.separated(
                            padding: const EdgeInsets.fromLTRB(16, 0, 16, 90),
                            itemCount: matches.length,
                            separatorBuilder: (_, _) => Divider(color: p.line, height: 1),
                            itemBuilder: (context, index) {
                              final item = matches[index];
                              return ListTile(
                                contentPadding: const EdgeInsets.symmetric(horizontal: 4, vertical: 4),
                                leading: Container(
                                  width: 44,
                                  height: 44,
                                  decoration: BoxDecoration(color: p.raise, borderRadius: BorderRadius.circular(12)),
                                  child: Icon(Icons.menu_book_rounded, color: p.accent),
                                ),
                                title: Text(item.title, maxLines: 2, overflow: TextOverflow.ellipsis,
                                    style: TextStyle(color: p.text, fontWeight: FontWeight.w600)),
                                subtitle: Text('فصل محفوظ · CBZ', style: TextStyle(color: p.mute, fontSize: 12)),
                                trailing: Icon(Icons.chevron_left_rounded, color: p.mute),
                                onTap: () => _openLibraryItem(item),
                              );
                            },
                          ),
          ),
        ],
      );
    }
    if (_extension == 'pdf') {
      return PdfViewer.file(_path!);
    }
    if (_extension == 'cbz' || _extension == 'zip') {
      return ListView.builder(
        controller: _scroll,
        padding: const EdgeInsets.fromLTRB(8, 8, 8, 100),
        itemCount: _mangaPages.length,
        itemBuilder: (context, index) {
          final page = _mangaPages[index];
          return Padding(
            padding: const EdgeInsets.only(bottom: 8),
            child: Column(
              children: [
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: 6),
                  child: Text(
                    'الصفحة ${index + 1} من ${_mangaPages.length}',
                    style: TextStyle(color: p.mute, fontSize: 12),
                  ),
                ),
                InteractiveViewer(
                  minScale: 1,
                  maxScale: 4,
                  child: Image.memory(
                    page.bytes,
                    fit: BoxFit.contain,
                    width: double.infinity,
                    errorBuilder: (_, _, _) => Padding(
                      padding: const EdgeInsets.all(24),
                      child: Text('تعذر عرض الصورة: ${page.name}', style: TextStyle(color: p.mute)),
                    ),
                  ),
                ),
              ],
            ),
          );
        },
      );
    }
    final query = _query.trim().toLowerCase();
    final count = query.isEmpty ? 0 : _sections.fold<int>(0, (total, section) =>
        total + RegExp(RegExp.escape(query), caseSensitive: false).allMatches(section.text).length);
    return Column(
      children: [
        if (query.isNotEmpty)
          Padding(
            padding: const EdgeInsets.fromLTRB(18, 0, 18, 6),
            child: Align(alignment: Alignment.centerRight, child: Text('نتائج البحث: $count', style: TextStyle(color: p.mute, fontSize: 12))),
          ),
        Expanded(
          child: ListView.builder(
            controller: _scroll,
            padding: const EdgeInsets.fromLTRB(20, 10, 20, 100),
            itemCount: _sections.length,
            itemBuilder: (context, index) {
              final section = _sections[index];
              return Padding(
                padding: const EdgeInsets.only(bottom: 28),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    if (_sections.length > 1)
                      Padding(
                        padding: const EdgeInsets.only(bottom: 12),
                        child: Text(section.title, style: TextStyle(color: p.accent, fontSize: _fontSize + 2, fontWeight: FontWeight.w700)),
                      ),
                    SelectableText.rich(
                      _highlight(section.text, p.text, p.accent),
                      textDirection: TextDirection.rtl,
                      style: TextStyle(fontSize: _fontSize),
                    ),
                  ],
                ),
              );
            },
          ),
        ),
      ],
    );
  }
}
