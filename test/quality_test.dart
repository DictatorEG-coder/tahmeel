import 'package:flutter_test/flutter_test.dart';
import 'package:tahmeel/engine/models.dart';
import 'package:tahmeel/ui/quality.dart';

QualityOption video(String id, int q) => QualityOption(id: id, kind: 'video', quality: q, label: '${q}p');
const audio = QualityOption(id: 'audio', kind: 'audio', quality: 0, label: 'audio');

void main() {
  group('extractUrl', () {
    test('finds the first link inside shared text', () {
      expect(extractUrl('Watch this https://www.facebook.com/share/r/1M abc'), 'https://www.facebook.com/share/r/1M');
    });
    test('drops trailing punctuation', () {
      expect(extractUrl('(https://youtu.be/x).'), 'https://youtu.be/x');
    });
    test('returns null without a link', () {
      expect(extractUrl('no link here'), isNull);
    });
  });

  group('pickQuality', () {
    final options = [video('q1080', 1080), video('q720', 720), video('q480', 480), audio];
    test('selects the first listed torrent file by default', () => expect(pickQuality([
      const QualityOption(id: 'torrent:2', kind: 'file', quality: 0, label: 'episode.mkv'),
      const QualityOption(id: 'torrent:3', kind: 'archive', quality: 0, label: 'extras.zip'),
    ], null).id, 'torrent:2'));
    test('defaults to 720p instead of downloading the largest file', () => expect(pickQuality(options, null).id, 'q720'));
    test('falls back to 480p when 720p is unavailable', () => expect(pickQuality([video('q480', 480), audio], null).id, 'q480'));
    test('uses the lowest available video when only qualities exceed 720p', () => expect(pickQuality([video('q1080', 1080), audio], null).id, 'q1080'));
    test('respects the saved limit', () => expect(pickQuality(options, '720').id, 'q720'));
    test('never goes above the limit', () => expect(pickQuality(options, '600').id, 'q480'));
    test('falls back to audio when there is no video', () => expect(pickQuality([audio], '720').id, 'audio'));
  });

  test('playlist items retain their season grouping', () {
    final item = PlaylistItem.fromJson({
      'url': 'https://site.test/s1/e1',
      'title': 'Episode 1',
      'groupTitle': 'Season 1',
      'optionId': 'torrent:4',
      'size': 123456,
    });
    expect(item.groupTitle, 'Season 1');
    expect(item.optionId, 'torrent:4');
    expect(item.size, 123456);
  });

  test('qualityLabel names ranked options without a size', () {
    expect(qualityLabel(const QualityOption(id: 'f2', kind: 'video', quality: 0, label: 'tier1')), 'الأعلى');
    expect(qualityLabel(const QualityOption(id: 'f1', kind: 'video', quality: 0, label: 'tier2')), 'متوسطة');
    expect(qualityLabel(const QualityOption(id: 'f3', kind: 'video', quality: 0, label: 'tier3')), 'أقل');
  });

  test('qualityLabel names options for people', () {
    expect(qualityLabel(audio), 'صوت فقط');
    expect(qualityLabel(const QualityOption(id: 'best', kind: 'video', quality: 0, label: 'best')), 'الأعلى');
    expect(qualityLabel(video('q720', 720)), '720ᴘ');
  });
  test('extracts Magnet links', () {
    const magnet = 'magnet:?xt=urn:btih:0123456789012345678901234567890123456789&dn=episode';
    expect(extractUrl('download this $magnet now'), magnet);
  });

  test('extracts Magnet links case-insensitively', () {
    const magnet = 'MAGNET:?xt=urn:btih:0123456789012345678901234567890123456789';
    expect(extractUrl(magnet), magnet);
  });

}
