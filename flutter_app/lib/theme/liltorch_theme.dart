import 'package:flutter/material.dart';
import '../models/app_models.dart';

class LilTorchPalette {
  static const indigo = Color(0xFF6366F1);
  static const indigoSoft = Color(0xFF818CF8);
  static const violet = Color(0xFF8B5CF6);
  static const periwinkle = Color(0xFFA5B4FC);
  static const periwinkleGlow = Color(0xFFC7D2FE);

  static const emerald = Color(0xFF34D399);
  static const amber = Color(0xFFFBBF24);
  static const rose = Color(0xFFF87171);
  static const sky = Color(0xFF38BDF8);

  static const oledBg = Color(0xFF07080D);
  static const oledSurface = Color(0xFF0F111A);
  static const oledElevated = Color(0xFF141724);
  static const oledVariant = Color(0xFF181C2B);
  static const oledBorder = Color(0x28A5B4FC);
  static const oledCodeBg = Color(0xFF080A10);

  static const charcoalBg = Color(0xFF101219);
  static const charcoalSurface = Color(0xFF171A24);
  static const charcoalElevated = Color(0xFF1D212E);
  static const charcoalVariant = Color(0xFF232838);
  static const charcoalBorder = Color(0x28CBD5E1);
  static const charcoalCodeBg = Color(0xFF0C0E14);

  static const lightBg = Color(0xFFF5F6FC);
  static const lightSurface = Color(0xFFFFFFFF);
  static const lightElevated = Color(0xFFF8F9FE);
  static const lightVariant = Color(0xFFEBEEF9);
  static const lightBorder = Color(0x244F46E5);
  static const lightCodeBg = Color(0xFF131624);
}

@immutable
class LilTorchSurfaceTokens extends ThemeExtension<LilTorchSurfaceTokens> {
  const LilTorchSurfaceTokens({
    required this.cardTop,
    required this.cardBottom,
    required this.hairlineBorder,
    required this.codeBackground,
    required this.isDark,
  });

  final Color cardTop;
  final Color cardBottom;
  final Color hairlineBorder;
  final Color codeBackground;
  final bool isDark;

  @override
  LilTorchSurfaceTokens copyWith({
    Color? cardTop,
    Color? cardBottom,
    Color? hairlineBorder,
    Color? codeBackground,
    bool? isDark,
  }) =>
      LilTorchSurfaceTokens(
        cardTop: cardTop ?? this.cardTop,
        cardBottom: cardBottom ?? this.cardBottom,
        hairlineBorder: hairlineBorder ?? this.hairlineBorder,
        codeBackground: codeBackground ?? this.codeBackground,
        isDark: isDark ?? this.isDark,
      );

  @override
  LilTorchSurfaceTokens lerp(
    ThemeExtension<LilTorchSurfaceTokens>? other,
    double t,
  ) {
    if (other is! LilTorchSurfaceTokens) return this;
    return LilTorchSurfaceTokens(
      cardTop: Color.lerp(cardTop, other.cardTop, t) ?? cardTop,
      cardBottom: Color.lerp(cardBottom, other.cardBottom, t) ?? cardBottom,
      hairlineBorder:
          Color.lerp(hairlineBorder, other.hairlineBorder, t) ?? hairlineBorder,
      codeBackground:
          Color.lerp(codeBackground, other.codeBackground, t) ?? codeBackground,
      isDark: t < 0.5 ? isDark : other.isDark,
    );
  }

  static LilTorchSurfaceTokens of(BuildContext context) =>
      Theme.of(context).extension<LilTorchSurfaceTokens>() ??
      const LilTorchSurfaceTokens(
        cardTop: LilTorchPalette.oledElevated,
        cardBottom: LilTorchPalette.oledSurface,
        hairlineBorder: LilTorchPalette.oledBorder,
        codeBackground: LilTorchPalette.oledCodeBg,
        isDark: true,
      );
}

ThemeData buildLilTorchTheme(ThemePreference pref, Brightness platform) {
  final bool useDark = switch (pref) {
    ThemePreference.oledBlack || ThemePreference.charcoal => true,
    ThemePreference.light => false,
    ThemePreference.system => platform == Brightness.dark,
  };
  final bool isCharcoal = pref == ThemePreference.charcoal;

  if (!useDark) {
    return ThemeData(
      useMaterial3: true,
      brightness: Brightness.light,
      scaffoldBackgroundColor: LilTorchPalette.lightBg,
      colorScheme: const ColorScheme.light(
        primary: LilTorchPalette.indigo,
        onPrimary: Colors.white,
        secondary: LilTorchPalette.violet,
        onSecondary: Colors.white,
        surface: LilTorchPalette.lightSurface,
        onSurface: Color(0xFF121423),
        surfaceContainerHighest: LilTorchPalette.lightVariant,
        onSurfaceVariant: Color(0xFF474E6B),
        outline: LilTorchPalette.lightBorder,
        error: Color(0xFFDC2626),
      ),
      extensions: const [
        LilTorchSurfaceTokens(
          cardTop: LilTorchPalette.lightSurface,
          cardBottom: LilTorchPalette.lightElevated,
          hairlineBorder: LilTorchPalette.lightBorder,
          codeBackground: LilTorchPalette.lightCodeBg,
          isDark: false,
        ),
      ],
    );
  }

  return ThemeData(
    useMaterial3: true,
    brightness: Brightness.dark,
    scaffoldBackgroundColor:
        isCharcoal ? LilTorchPalette.charcoalBg : LilTorchPalette.oledBg,
    colorScheme: ColorScheme.dark(
      primary: LilTorchPalette.indigo,
      onPrimary: Colors.white,
      secondary: LilTorchPalette.violet,
      onSecondary: Colors.white,
      surface: isCharcoal
          ? LilTorchPalette.charcoalSurface
          : LilTorchPalette.oledSurface,
      onSurface: const Color(0xFFF4F6FC),
      surfaceContainerHighest: isCharcoal
          ? LilTorchPalette.charcoalVariant
          : LilTorchPalette.oledVariant,
      onSurfaceVariant: const Color(0xFFB5BDD6),
      outline: isCharcoal
          ? LilTorchPalette.charcoalBorder
          : LilTorchPalette.oledBorder,
      error: LilTorchPalette.rose,
    ),
    extensions: [
      LilTorchSurfaceTokens(
        cardTop: isCharcoal
            ? LilTorchPalette.charcoalElevated
            : LilTorchPalette.oledElevated,
        cardBottom: isCharcoal
            ? LilTorchPalette.charcoalSurface
            : LilTorchPalette.oledSurface,
        hairlineBorder: isCharcoal
            ? LilTorchPalette.charcoalBorder
            : LilTorchPalette.oledBorder,
        codeBackground: isCharcoal
            ? LilTorchPalette.charcoalCodeBg
            : LilTorchPalette.oledCodeBg,
        isDark: true,
      ),
    ],
  );
}
