import 'dart:convert';
import 'dart:typed_data';
import 'package:archive/archive.dart';
import 'package:xml/xml.dart';

class ReaderSection {
  const ReaderSection(this.title, this.text);

  final String title;
  final String text;
}

class ReaderImagePage {
  const ReaderImagePage(this.name, this.bytes);

  final String name;
  final Uint8List bytes;
}

class ReaderParser {
  static const maxStructuredFileBytes = 50 * 1024 * 1024;


  static List<ReaderImagePage> extractComicPages(List<int> bytes) {
    if (bytes.isEmpty) throw const FormatException('ملف المانجا فارغ');
    if (bytes.length > maxStructuredFileBytes) {
      throw const FormatException('حجم ملف المانجا أكبر من الحد الآمن');
    }
    final archive = _decodeZip(bytes);
    final pages = archive.files
        .where((file) => !file.isDirectory && _isImagePage(file.name, file.content as List<int>))
        .toList()
      ..sort((a, b) => _naturalCompare(a.name, b.name));
    if (pages.isEmpty) {
      throw const FormatException('الأرشيف لا يحتوي على صفحات صور مدعومة');
    }
    if (pages.length > 500) {
      throw const FormatException('عدد صفحات المانجا يتجاوز الحد الآمن (500 صفحة)');
    }
    var totalBytes = 0;
    final result = <ReaderImagePage>[];
    for (final file in pages) {
      final content = file.content as List<int>;
      if (content.length > 20 * 1024 * 1024) {
        throw FormatException('الصورة ${file.name} أكبر من الحد الآمن');
      }
      totalBytes += content.length;
      if (totalBytes > 100 * 1024 * 1024) {
        throw const FormatException('إجمالي صور المانجا يتجاوز 100 ميجابايت');
      }
      result.add(ReaderImagePage(file.name, Uint8List.fromList(content)));
    }
    return result;
  }

  static bool _isImagePage(String name, List<int> bytes) {
    final extension = name.split('.').last.toLowerCase();
    if (bytes.length < 8) return false;
    final png = bytes[0] == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4e &&
        bytes[3] == 0x47 && bytes[4] == 0x0d && bytes[5] == 0x0a &&
        bytes[6] == 0x1a && bytes[7] == 0x0a;
    final jpeg = bytes[0] == 0xff && bytes[1] == 0xd8 && bytes[2] == 0xff;
    final gif = String.fromCharCodes(bytes.take(6)) == 'GIF87a' ||
        String.fromCharCodes(bytes.take(6)) == 'GIF89a';
    final webp = bytes.length >= 12 &&
        String.fromCharCodes(bytes.sublist(0, 4)) == 'RIFF' &&
        String.fromCharCodes(bytes.sublist(8, 12)) == 'WEBP';
    final bmp = bytes[0] == 0x42 && bytes[1] == 0x4d;
    final avif = bytes.length >= 12 && String.fromCharCodes(bytes.sublist(4, 12)) == 'ftypavif';
    return switch (extension) {
      'png' => png,
      'jpg' || 'jpeg' => jpeg,
      'gif' => gif,
      'webp' => webp,
      'bmp' => bmp,
      'avif' => avif,
      _ => false,
    };
  }

  static int _naturalCompare(String left, String right) {
    final tokenPattern = RegExp(r'\d+|\D+');
    final a = tokenPattern.allMatches(left.toLowerCase()).map((match) => match.group(0)!).toList();
    final b = tokenPattern.allMatches(right.toLowerCase()).map((match) => match.group(0)!).toList();
    for (var i = 0; i < a.length && i < b.length; i++) {
      final an = int.tryParse(a[i]);
      final bn = int.tryParse(b[i]);
      final order = an != null && bn != null ? an.compareTo(bn) : a[i].compareTo(b[i]);
      if (order != 0) return order;
    }
    return a.length.compareTo(b.length);
  }

  static List<ReaderSection> parse(String extension, List<int> bytes) {
    if (bytes.isEmpty) throw const FormatException('الملف فارغ');
    if (bytes.length > maxStructuredFileBytes) {
      throw const FormatException('حجم الملف أكبر من الحد الآمن للقراءة');
    }

    switch (extension.toLowerCase()) {
      case 'txt':
      case 'md':
        return [ReaderSection('المحتوى', utf8.decode(bytes, allowMalformed: true))];
      case 'html':
      case 'htm':
        return [ReaderSection('المحتوى', _htmlText(utf8.decode(bytes, allowMalformed: true)))];
      case 'docx':
        return [_docx(bytes)];
      case 'epub':
        return _epub(bytes);
      default:
        throw const FormatException('صيغة الملف غير مدعومة');
    }
  }

  static ReaderSection _docx(List<int> bytes) {
    final archive = _decodeZip(bytes);
    final documentFile = archive.findFile('word/document.xml');
    if (documentFile == null) throw const FormatException('ملف DOCX غير صالح');
    final xml = XmlDocument.parse(utf8.decode(documentFile.content as List<int>, allowMalformed: true));
    final paragraphs = _elements(xml, 'p').map(_xmlText).where((s) => s.trim().isNotEmpty).toList();
    if (paragraphs.isEmpty) throw const FormatException('لا يوجد نص قابل للقراءة داخل المستند');
    return ReaderSection('المستند', paragraphs.join('\n\n'));
  }

  static List<ReaderSection> _epub(List<int> bytes) {
    final archive = ZipDecoder().decodeBytes(bytes);
    final container = archive.findFile('META-INF/container.xml');
    if (container == null) throw const FormatException('ملف EPUB غير صالح');
    final containerXml = XmlDocument.parse(utf8.decode(container.content as List<int>, allowMalformed: true));
    final rootfiles = _elements(containerXml, 'rootfile');
    final rootfile = rootfiles.isEmpty ? null : rootfiles.first;
    final packagePath = rootfile?.getAttribute('full-path');
    if (packagePath == null || packagePath.isEmpty) {
      throw const FormatException('تعذر العثور على فهرس الكتاب');
    }

    final packageFile = archive.findFile(packagePath);
    if (packageFile == null) throw const FormatException('فهرس الكتاب غير مكتمل');
    final packageXml = XmlDocument.parse(utf8.decode(packageFile.content as List<int>, allowMalformed: true));
    final base = packagePath.contains('/') ? packagePath.substring(0, packagePath.lastIndexOf('/') + 1) : '';
    final manifest = <String, String>{};
    for (final item in _elements(packageXml, 'item')) {
      final id = item.getAttribute('id');
      final href = item.getAttribute('href');
      if (id != null && href != null) manifest[id] = href;
    }

    final sections = <ReaderSection>[];
    for (final itemRef in _elements(packageXml, 'itemref')) {
      final id = itemRef.getAttribute('idref');
      final href = id == null ? null : manifest[id];
      if (href == null) continue;
      final chapterPath = _zipPath('$base$href');
      final chapter = archive.findFile(chapterPath);
      if (chapter == null) continue;
      final document = XmlDocument.parse(utf8.decode(chapter.content as List<int>, allowMalformed: true));
      final titles = _elements(document, 'title');
      final title = titles.isEmpty ? null : titles.first.innerText.trim();
      final text = _xmlText(document.rootElement);
      if (text.trim().isNotEmpty) {
        sections.add(ReaderSection(title?.isNotEmpty == true ? title! : 'الفصل ${sections.length + 1}', text));
      }
      if (sections.length >= 300) break;
    }
    if (sections.isEmpty) throw const FormatException('لم يتم العثور على فصول قابلة للقراءة في الكتاب');
    return sections;
  }

  static Archive _decodeZip(List<int> bytes) {
    final archive = ZipDecoder().decodeBytes(bytes);
    if (archive.files.length > 500 || archive.files.fold<int>(0, (total, file) => total + file.size) > 100 * 1024 * 1024) {
      throw const FormatException('محتويات الأرشيف أكبر من الحد الآمن للقراءة');
    }
    return archive;
  }

  static Iterable<XmlElement> _elements(XmlNode node, String localName) =>
      node.descendants.whereType<XmlElement>().where((element) => element.name.local == localName);

  static String _zipPath(String value) {
    final parts = <String>[];
    for (final part in value.replaceAll(String.fromCharCode(92), '/').split('/')) {
      if (part.isEmpty || part == '.') continue;
      if (part == '..') {
        if (parts.isNotEmpty) parts.removeLast();
      } else {
        parts.add(part);
      }
    }
    return parts.join('/');
  }

  static String _htmlText(String source) {
    try {
      return _xmlText(XmlDocument.parse(source).rootElement);
    } catch (_) {
      return source
          .replaceAll(RegExp(r'<(script|style)[^>]*>[\s\S]*?</\1>', caseSensitive: false), ' ')
          .replaceAll(RegExp(r'<[^>]+>'), ' ')
          .replaceAll('&nbsp;', ' ')
          .replaceAll('&amp;', '&')
          .replaceAll('&lt;', '<')
          .replaceAll('&gt;', '>')
          .replaceAll('&quot;', '"')
          .replaceAll(RegExp(r'[ \t]+'), ' ')
          .replaceAll(RegExp(r'\n{3,}'), '\n\n')
          .trim();
    }
  }

  static String _xmlText(XmlNode node) {
    final out = StringBuffer();
    void visit(XmlNode current) {
      if (current is XmlText) {
        out.write(current.value);
      } else if (current is XmlElement) {
        final name = current.name.local.toLowerCase();
        if (name == 'script' || name == 'style') return;
        for (final child in current.children) {
          visit(child);
        }
        if (const {'p', 'div', 'br', 'li', 'h1', 'h2', 'h3', 'h4', 'section'}.contains(name)) {
          out.write('\n');
        }
      } else {
        for (final child in current.children) {
          visit(child);
        }
      }
    }

    visit(node);
    return out
        .toString()
        .replaceAll(RegExp(r'[ \t]+'), ' ')
        .replaceAll(RegExp(r' *\n *'), '\n')
        .replaceAll(RegExp(r'\n{3,}'), '\n\n')
        .trim();
  }
}
