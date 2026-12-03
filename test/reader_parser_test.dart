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
      final bytes = ZipEncoder().encode(archive)!;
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

      final bytes = ZipEncoder().encode(archive)!;
      final sections = ReaderParser.parse('epub', bytes);
      expect(sections.map((s) => s.title), ['Two', 'One']);
      expect(sections.first.text, contains('Second'));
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
