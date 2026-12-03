import 'dart:convert';

import 'package:archive/archive.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tahmeel/reader/reader_parser.dart';

void main() {
  group('ReaderParser', () {
    test('reads UTF-8 text and markdown without altering Arabic text', () {
      final sections = ReaderParser.parse('txt', utf8.encode('مرحبا بالعالم'));
      expect(sections.single.text, 'مرحبا بالعالم');
    });

    test('extracts readable HTML and excludes script content', () {
      const html = '<html><body><h1>عنوان</h1><p>نص مفيد</p><script>secret()</script></body></html>';
      final sections = ReaderParser.parse('html', utf8.encode(html));
      expect(sections.single.text, contains('عنوان'));
      expect(sections.single.text, contains('نص مفيد'));
      expect(sections.single.text, isNot(contains('secret')));
    });

    test('extracts DOCX paragraphs from the document body', () {
      final archive = Archive();
      final xml = utf8.encode(
        '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">'
        '<w:body><w:p><w:r><w:t>First paragraph</w:t></w:r></w:p>'
        '<w:p><w:r><w:t>Second paragraph</w:t></w:r></w:p></w:body></w:document>',
      );
      archive.addFile(ArchiveFile('word/document.xml', xml.length, xml));
      final bytes = ZipEncoder().encode(archive);
      final sections = ReaderParser.parse('docx', bytes);
      expect(sections.single.text, contains('First paragraph'));
      expect(sections.single.text, contains('Second paragraph'));
    });

    test('follows EPUB spine order and extracts chapters', () {
      final archive = Archive();
      void add(String path, String value) {
        final bytes = utf8.encode(value);
        archive.addFile(ArchiveFile(path, bytes.length, bytes));
      }

      add('META-INF/container.xml',
          '<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container">'
          '<rootfiles><rootfile full-path="OEBPS/book.opf"/></rootfiles></container>');
      add('OEBPS/book.opf',
          '<package xmlns="http://www.idpf.org/2007/opf"><manifest>'
          '<item id="c1" href="chapter1.xhtml"/><item id="c2" href="chapter2.xhtml"/>'
          '</manifest><spine><itemref idref="c2"/><itemref idref="c1"/></spine></package>');
      add('OEBPS/chapter1.xhtml', '<html><head><title>One</title></head><body><p>First</p></body></html>');
      add('OEBPS/chapter2.xhtml', '<html><head><title>Two</title></head><body><p>Second</p></body></html>');

      final bytes = ZipEncoder().encode(archive);
      final sections = ReaderParser.parse('epub', bytes);
      expect(sections.map((s) => s.title), ['Two', 'One']);
      expect(sections.first.text, contains('Second'));
    });

    test('reads CBZ image pages in natural filename order and ignores non-images', () {
      final archive = Archive();
      final png = <int>[0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3];
      archive.addFile(ArchiveFile('chapter/page10.png', png.length, png));
      archive.addFile(ArchiveFile('chapter/page2.png', png.length, png));
      final avif = <int>[0, 0, 0, 0, 0x66, 0x74, 0x79, 0x70, 0x61, 0x76, 0x69, 0x66];
      archive.addFile(ArchiveFile('chapter/page3.avif', avif.length, avif));
      archive.addFile(ArchiveFile('chapter/readme.txt', 4, [116, 101, 115, 116]));
      final bytes = ZipEncoder().encode(archive);
      final pages = ReaderParser.extractComicPages(bytes);
      expect(pages.map((page) => page.name), ['chapter/page2.png', 'chapter/page3.avif', 'chapter/page10.png']);
      expect(pages.first.bytes, png);
    });

    test('rejects comic archives without supported image pages', () {
      final archive = Archive();
      archive.addFile(ArchiveFile('notes.txt', 4, [116, 101, 115, 116]));
      expect(() => ReaderParser.extractComicPages(ZipEncoder().encode(archive)), throwsFormatException);
    });

    test('rejects unsupported and oversized structured files', () {
      expect(() => ReaderParser.parse('exe', [1]), throwsFormatException);
      expect(
        () => ReaderParser.parse('txt', List<int>.filled(ReaderParser.maxStructuredFileBytes + 1, 65)),
        throwsFormatException,
      );
    });
  });
}
