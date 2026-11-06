import 'package:flutter/material.dart';

@immutable
class NzPalette extends ThemeExtension<NzPalette> {
  const NzPalette({
    required this.bg,
    required this.surface,
    required this.raise,
    required this.text,
    required this.mute,
    required this.line,
    required this.accent,
    required this.onAccent,
    required this.ok,
    required this.bad,
  });

  final Color bg, surface, raise, text, mute, line, accent, onAccent, ok, bad;

  static const light = NzPalette(
    bg: Color(0xFFFBF6F1),
    surface: Color(0xFFF3E9E1),
    raise: Color(0xFFEADBD0),
    text: Color(0xFF1A0A0C),
    mute: Color(0xFF7A5F5A),
    line: Color(0xFFE0CFC4),
    accent: Color(0xFFA81520),
    onAccent: Color(0xFFFFFFFF),
    ok: Color(0xFF8A6A1F),
    bad: Color(0xFFC2410C),
  );

  static const dark = NzPalette(
    bg: Color(0xFF0A0405),
    surface: Color(0xFF14080A),
    raise: Color(0xFF230C10),
    text: Color(0xFFF2E9E4),
    mute: Color(0xFFA08A86),
    line: Color(0xFF3A1519),
    accent: Color(0xFFC8202C),
    onAccent: Color(0xFFFFFFFF),
    ok: Color(0xFFD4AF6A),
    bad: Color(0xFFFF7A59),
  );

  @override
  NzPalette copyWith() => this;

  @override
  NzPalette lerp(ThemeExtension<NzPalette>? other, double t) => t < 0.5 ? this : (other as NzPalette? ?? this);
}

extension NzContext on BuildContext {
  NzPalette get nz => Theme.of(this).extension<NzPalette>()!;
}

const displayFont = 'ReadexPro';

// Small-capital letters are missing from the Arabic fonts; Noto Sans is Android's own fallback for them.
const fontFallback = ['NotoSans'];

TextStyle display(NzPalette p, double size, {double weight = 700}) => TextStyle(
  fontFamily: displayFont,
  fontFamilyFallback: fontFallback,
  fontSize: size,
  color: p.text,
  fontVariations: [FontVariation('wght', weight)],
  height: 1.3,
);

ThemeData buildTheme(NzPalette p, Brightness brightness) {
  final scheme = ColorScheme.fromSeed(
    seedColor: p.accent,
    brightness: brightness,
  ).copyWith(primary: p.accent, onPrimary: p.onAccent, surface: p.bg, onSurface: p.text, error: p.bad);
  return ThemeData(
    useMaterial3: true,
    brightness: brightness,
    colorScheme: scheme,
    scaffoldBackgroundColor: p.bg,
    fontFamily: 'IBMPlexSansArabic',
    fontFamilyFallback: fontFallback,
    extensions: [p],
    textTheme: ThemeData(brightness: brightness).textTheme.apply(
      fontFamily: 'IBMPlexSansArabic',
      fontFamilyFallback: fontFallback,
      bodyColor: p.text,
      displayColor: p.text,
    ),
    dividerColor: p.line,
    snackBarTheme: SnackBarThemeData(
      backgroundColor: p.raise,
      contentTextStyle: TextStyle(color: p.text, fontFamily: 'IBMPlexSansArabic', fontSize: 14),
      behavior: SnackBarBehavior.floating,
    ),
    dialogTheme: DialogThemeData(backgroundColor: p.bg, surfaceTintColor: Colors.transparent),
  );
}
