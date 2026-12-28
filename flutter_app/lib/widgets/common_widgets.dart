import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import '../models/app_models.dart';
import '../services/markdown_parser.dart';
import '../theme/liltorch_theme.dart';

class GlassCard extends StatelessWidget {
  const GlassCard({
    super.key,
    required this.child,
    this.padding = const EdgeInsets.all(14),
    this.borderColor,
    this.radius = 20,
    this.onTap,
  });

  final Widget child;
  final EdgeInsetsGeometry padding;
  final Color? borderColor;
  final double radius;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final tokens = LilTorchSurfaceTokens.of(context);
    final shape = BorderRadius.circular(radius);
    final card = DecoratedBox(
      decoration: BoxDecoration(
        borderRadius: shape,
        gradient: LinearGradient(
          begin: Alignment.topCenter,
          end: Alignment.bottomCenter,
          colors: [tokens.cardTop, tokens.cardBottom],
        ),
        border: Border.all(color: borderColor ?? tokens.hairlineBorder),
      ),
      child: Padding(padding: padding, child: child),
    );
    if (onTap == null) return card;
    return Material(
      color: Colors.transparent,
      borderRadius: shape,
      child: InkWell(borderRadius: shape, onTap: onTap, child: card),
    );
  }
}

class BrandEmblem extends StatelessWidget {
  const BrandEmblem({super.key, this.size = 36, this.iconSize = 20});

  final double size;
  final double iconSize;

  @override
  Widget build(BuildContext context) => Container(
        width: size,
        height: size,
        decoration: BoxDecoration(
          shape: BoxShape.circle,
          gradient: const LinearGradient(
            colors: [LilTorchPalette.indigo, LilTorchPalette.violet],
          ),
          border: Border.all(
            color: LilTorchPalette.periwinkle.withValues(alpha: 0.35),
          ),
        ),
        child: Icon(
          Icons.local_fire_department_rounded,
          color: Colors.white,
          size: iconSize,
        ),
      );
}

class CircleIconBtn extends StatelessWidget {
  const CircleIconBtn({
    super.key,
    required this.icon,
    required this.tooltip,
    required this.onPressed,
    this.size = 36,
  });

  final IconData icon;
  final String tooltip;
  final VoidCallback? onPressed;
  final double size;

  @override
  Widget build(BuildContext context) {
    final tokens = LilTorchSurfaceTokens.of(context);
    return Tooltip(
      message: tooltip,
      child: InkWell(
        onTap: onPressed,
        borderRadius: BorderRadius.circular(size),
        child: Container(
          width: size,
          height: size,
          decoration: BoxDecoration(
            shape: BoxShape.circle,
            color: tokens.cardTop,
            border: Border.all(color: tokens.hairlineBorder),
          ),
          child: Icon(
            icon,
            size: 18,
            color: onPressed == null
                ? Theme.of(context).colorScheme.onSurfaceVariant.withValues(alpha: 0.4)
                : Theme.of(context).colorScheme.onSurface,
          ),
        ),
      ),
    );
  }
}

class StatusPill extends StatelessWidget {
  const StatusPill({
    super.key,
    required this.label,
    required this.color,
    this.showDot = true,
  });

  final String label;
  final Color color;
  final bool showDot;

  @override
  Widget build(BuildContext context) => Container(
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
        decoration: BoxDecoration(
          borderRadius: BorderRadius.circular(999),
          color: color.withValues(alpha: 0.14),
          border: Border.all(color: color.withValues(alpha: 0.34)),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            if (showDot) ...[
              Container(
                width: 6,
                height: 6,
                decoration: BoxDecoration(shape: BoxShape.circle, color: color),
              ),
              const SizedBox(width: 6),
            ],
            Flexible(
              child: Text(
                label,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: Theme.of(context)
                    .textTheme
                    .labelSmall
                    ?.copyWith(color: color, fontWeight: FontWeight.w600),
              ),
            ),
          ],
        ),
      );
}

class MetricTile extends StatelessWidget {
  const MetricTile({
    super.key,
    required this.label,
    required this.value,
    this.detail,
    this.accent = LilTorchPalette.periwinkle,
  });

  final String label;
  final String value;
  final String? detail;
  final Color accent;

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    final muted = Theme.of(context).colorScheme.onSurfaceVariant;
    return GlassCard(
      padding: const EdgeInsets.all(12),
      borderColor: accent.withValues(alpha: 0.28),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Container(
                width: 6,
                height: 6,
                decoration: BoxDecoration(shape: BoxShape.circle, color: accent),
              ),
              const SizedBox(width: 5),
              Expanded(
                child: Text(
                  label,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: text.labelSmall?.copyWith(color: muted),
                ),
              ),
            ],
          ),
          const SizedBox(height: 6),
          Text(
            value,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: text.titleLarge
                ?.copyWith(color: accent, fontWeight: FontWeight.w700),
          ),
          if (detail != null && detail!.isNotEmpty) ...[
            const SizedBox(height: 2),
            Text(
              detail!,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: text.labelSmall?.copyWith(color: muted),
            ),
          ],
        ],
      ),
    );
  }
}

class ProfileSelectorBar extends StatelessWidget {
  const ProfileSelectorBar({
    super.key,
    required this.selected,
    required this.onSelect,
    required this.reducedMotion,
  });

  final PerformanceProfile selected;
  final ValueChanged<PerformanceProfile> onSelect;
  final bool reducedMotion;

  @override
  Widget build(BuildContext context) {
    final tokens = LilTorchSurfaceTokens.of(context);
    final duration =
        reducedMotion ? Duration.zero : const Duration(milliseconds: 180);
    return SingleChildScrollView(
      scrollDirection: Axis.horizontal,
      child: Row(
        children: PerformanceProfile.values.map((profile) {
          final active = profile == selected;
          return Padding(
            padding: const EdgeInsets.only(right: 8),
            child: GestureDetector(
              onTap: () => onSelect(profile),
              child: AnimatedContainer(
                duration: duration,
                padding:
                    const EdgeInsets.symmetric(horizontal: 15, vertical: 8),
                decoration: BoxDecoration(
                  borderRadius: BorderRadius.circular(999),
                  gradient: active
                      ? const LinearGradient(
                          colors: [
                            LilTorchPalette.indigo,
                            LilTorchPalette.violet,
                          ],
                        )
                      : LinearGradient(
                          colors: [tokens.cardTop, tokens.cardBottom],
                        ),
                  border: Border.all(
                    color: active
                        ? LilTorchPalette.periwinkle.withValues(alpha: 0.72)
                        : tokens.hairlineBorder,
                  ),
                ),
                child: Text(
                  profile.label,
                  style: Theme.of(context).textTheme.labelLarge?.copyWith(
                        color: active
                            ? Colors.white
                            : Theme.of(context).colorScheme.onSurfaceVariant,
                      ),
                ),
              ),
            ),
          );
        }).toList(),
      ),
    );
  }
}

class MarkdownMessageView extends StatelessWidget {
  const MarkdownMessageView({super.key, required this.text});

  final String text;

  @override
  Widget build(BuildContext context) {
    final blocks = MarkdownParser.parse(text);
    final onSurface = Theme.of(context).colorScheme.onSurface;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: blocks.map((block) {
        if (block is HeadingBlock) {
          final style = block.level == 1
              ? Theme.of(context).textTheme.titleLarge
              : Theme.of(context).textTheme.titleMedium;
          return Padding(
            padding: const EdgeInsets.only(bottom: 6),
            child: SelectableText.rich(
              _inlineSpan(block.text, context, onSurface),
              style: style?.copyWith(fontWeight: FontWeight.w700),
            ),
          );
        }
        if (block is BulletBlock) {
          return Padding(
            padding: const EdgeInsets.only(bottom: 4),
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  '${block.marker} ',
                  style: const TextStyle(
                    color: LilTorchPalette.periwinkle,
                    fontWeight: FontWeight.w700,
                  ),
                ),
                Expanded(
                  child: SelectableText.rich(
                    _inlineSpan(block.text, context, onSurface),
                    style: const TextStyle(height: 1.45),
                  ),
                ),
              ],
            ),
          );
        }
        if (block is CodeBlock) {
          return Padding(
            padding: const EdgeInsets.symmetric(vertical: 6),
            child: _CodeCard(language: block.language, code: block.code),
          );
        }
        final p = block as ParagraphBlock;
        return Padding(
          padding: const EdgeInsets.only(bottom: 6),
          child: SelectableText.rich(
            _inlineSpan(p.text, context, onSurface),
            style: const TextStyle(height: 1.48),
          ),
        );
      }).toList(),
    );
  }

  TextSpan _inlineSpan(String input, BuildContext context, Color baseColor) {
    final spans = <InlineSpan>[];
    final codeBg = Theme.of(context).colorScheme.surfaceContainerHighest;
    var i = 0;
    while (i < input.length) {
      if (input.startsWith('**', i)) {
        final end = input.indexOf('**', i + 2);
        if (end > i + 2) {
          spans.add(
            TextSpan(
              text: input.substring(i + 2, end),
              style: const TextStyle(fontWeight: FontWeight.w700),
            ),
          );
          i = end + 2;
          continue;
        }
      }
      if (input[i] == '`') {
        final end = input.indexOf('`', i + 1);
        if (end > i + 1) {
          spans.add(
            TextSpan(
              text: ' ${input.substring(i + 1, end)} ',
              style: TextStyle(
                fontFamily: 'monospace',
                fontSize: 12.5,
                backgroundColor: codeBg,
                color: LilTorchPalette.periwinkleGlow,
              ),
            ),
          );
          i = end + 1;
          continue;
        }
      }
      final nextStar = input.indexOf('**', i);
      final nextTick = input.indexOf('`', i);
      var next = input.length;
      if (nextStar >= 0 && nextStar < next) next = nextStar;
      if (nextTick >= 0 && nextTick < next) next = nextTick;
      if (next == i) {
        spans.add(TextSpan(text: input[i]));
        i++;
      } else {
        spans.add(TextSpan(text: input.substring(i, next)));
        i = next;
      }
    }
    return TextSpan(style: TextStyle(color: baseColor), children: spans);
  }
}

class _CodeCard extends StatefulWidget {
  const _CodeCard({required this.language, required this.code});

  final String language;
  final String code;

  @override
  State<_CodeCard> createState() => _CodeCardState();
}

class _CodeCardState extends State<_CodeCard> {
  bool _copied = false;

  Future<void> _copy() async {
    await Clipboard.setData(ClipboardData(text: widget.code));
    if (!mounted) return;
    setState(() => _copied = true);
    await Future<void>.delayed(const Duration(milliseconds: 1400));
    if (mounted) setState(() => _copied = false);
  }

  @override
  Widget build(BuildContext context) {
    final tokens = LilTorchSurfaceTokens.of(context);
    return Container(
      width: double.infinity,
      decoration: BoxDecoration(
        color: tokens.codeBackground,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(
          color: LilTorchPalette.indigo.withValues(alpha: 0.30),
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 4),
            decoration: BoxDecoration(
              color: LilTorchPalette.indigo.withValues(alpha: 0.14),
              borderRadius:
                  const BorderRadius.vertical(top: Radius.circular(13)),
            ),
            child: Row(
              mainAxisAlignment: MainAxisAlignment.spaceBetween,
              children: [
                Text(
                  widget.language.toLowerCase(),
                  style: const TextStyle(
                    fontFamily: 'monospace',
                    fontSize: 11,
                    color: LilTorchPalette.periwinkle,
                  ),
                ),
                InkWell(
                  onTap: _copy,
                  child: Padding(
                    padding: const EdgeInsets.all(4),
                    child: Icon(
                      _copied ? Icons.check_rounded : Icons.copy_rounded,
                      size: 16,
                      color: _copied
                          ? LilTorchPalette.emerald
                          : LilTorchPalette.periwinkle,
                    ),
                  ),
                ),
              ],
            ),
          ),
          SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            padding: const EdgeInsets.all(12),
            child: SelectableText(
              widget.code,
              style: const TextStyle(
                fontFamily: 'monospace',
                fontSize: 12.5,
                height: 1.45,
                color: Color(0xFFF4F6FC),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class TypingDots extends StatefulWidget {
  const TypingDots({super.key, required this.reducedMotion});
  final bool reducedMotion;

  @override
  State<TypingDots> createState() => _TypingDotsState();
}

class _TypingDotsState extends State<TypingDots>
    with SingleTickerProviderStateMixin {
  late final AnimationController _controller;

  @override
  void initState() {
    super.initState();
    _controller = AnimationController(
      vsync: this,
      duration: const Duration(milliseconds: 900),
    );
    if (!widget.reducedMotion) {
      _controller.repeat();
    }
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (widget.reducedMotion) {
      return const Text(
        'Generating…',
        style: TextStyle(color: LilTorchPalette.periwinkle, fontSize: 12),
      );
    }
    return AnimatedBuilder(
      animation: _controller,
      builder: (_, _) => Row(
        mainAxisSize: MainAxisSize.min,
        children: List.generate(3, (i) {
          final phase = (_controller.value + (i * 0.25)) % 1.0;
          final alpha = 0.25 + (phase < 0.5 ? phase : 1.0 - phase) * 1.5;
          return Container(
            margin: const EdgeInsets.only(right: 5),
            width: 6,
            height: 6,
            decoration: BoxDecoration(
              shape: BoxShape.circle,
              color: LilTorchPalette.periwinkle.withValues(
                alpha: alpha.clamp(0.25, 1.0),
              ),
            ),
          );
        }),
      ),
    );
  }
}

class BenchmarkBars extends StatelessWidget {
  const BenchmarkBars({super.key, required this.entries});

  final List<BenchmarkEntry> entries;

  @override
  Widget build(BuildContext context) {
    if (entries.isEmpty) {
      return const Text('No benchmark data recorded yet.');
    }
    final maxTps = entries
        .map((e) => e.decodeTokPerSec)
        .fold<double>(1.0, (a, b) => b > a ? b : a);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        ...entries.map((e) {
          final frac = (e.decodeTokPerSec / maxTps).clamp(0.03, 1.0);
          final color = e.isReferenceTermux
              ? LilTorchPalette.indigoSoft
              : LilTorchPalette.emerald;
          return Padding(
            padding: const EdgeInsets.only(bottom: 10),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  children: [
                    Expanded(
                      child: Text(
                        e.label,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: Theme.of(context).textTheme.labelSmall,
                      ),
                    ),
                    Text(
                      '${e.decodeTokPerSec.toStringAsFixed(2)} tok/s',
                      style: Theme.of(context)
                          .textTheme
                          .labelSmall
                          ?.copyWith(color: color, fontWeight: FontWeight.w700),
                    ),
                  ],
                ),
                const SizedBox(height: 4),
                ClipRRect(
                  borderRadius: BorderRadius.circular(6),
                  child: LinearProgressIndicator(
                    value: frac,
                    minHeight: 10,
                    backgroundColor:
                        Theme.of(context).colorScheme.surfaceContainerHighest,
                    valueColor: AlwaysStoppedAnimation<Color>(color),
                  ),
                ),
              ],
            ),
          );
        }),
        const Row(
          children: [
            _LegendChip(color: LilTorchPalette.indigoSoft, label: 'Termux Ref'),
            SizedBox(width: 14),
            _LegendChip(color: LilTorchPalette.emerald, label: 'Measured App'),
          ],
        ),
      ],
    );
  }
}

class _LegendChip extends StatelessWidget {
  const _LegendChip({required this.color, required this.label});
  final Color color;
  final String label;

  @override
  Widget build(BuildContext context) => Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Container(
            width: 10,
            height: 10,
            decoration: BoxDecoration(
              color: color,
              borderRadius: BorderRadius.circular(3),
            ),
          ),
          const SizedBox(width: 6),
          Text(label, style: Theme.of(context).textTheme.labelSmall),
        ],
      );
}
