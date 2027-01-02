sealed class MarkdownBlock {
  const MarkdownBlock();
}

class HeadingBlock extends MarkdownBlock {
  const HeadingBlock(this.level, this.text);
  final int level;
  final String text;
}

class ParagraphBlock extends MarkdownBlock {
  const ParagraphBlock(this.text);
  final String text;
}

class BulletBlock extends MarkdownBlock {
  const BulletBlock(this.text, {this.marker = '•'});
  final String text;
  final String marker;
}

class CodeBlock extends MarkdownBlock {
  const CodeBlock(this.language, this.code);
  final String language;
  final String code;
}

class MarkdownParser {
  static List<MarkdownBlock> parse(String raw) {
    final blocks = <MarkdownBlock>[];
    final lines = raw.split('\n');
    final buffer = <String>[];

    void flushParagraph() {
      if (buffer.isNotEmpty) {
        blocks.add(ParagraphBlock(buffer.join('\n')));
        buffer.clear();
      }
    }

    var i = 0;
    while (i < lines.length) {
      final line = lines[i];
      final trimmed = line.trimLeft();

      if (trimmed.startsWith('```')) {
        flushParagraph();
        final lang = trimmed.substring(3).trim();
        final codeLines = <String>[];
        i++;
        while (i < lines.length && !lines[i].trimLeft().startsWith('```')) {
          codeLines.add(lines[i]);
          i++;
        }
        blocks.add(
          CodeBlock(lang.isEmpty ? 'code' : lang, codeLines.join('\n')),
        );
      } else if (trimmed.startsWith('### ')) {
        flushParagraph();
        blocks.add(HeadingBlock(3, trimmed.substring(4).trim()));
      } else if (trimmed.startsWith('## ')) {
        flushParagraph();
        blocks.add(HeadingBlock(2, trimmed.substring(3).trim()));
      } else if (trimmed.startsWith('# ')) {
        flushParagraph();
        blocks.add(HeadingBlock(1, trimmed.substring(2).trim()));
      } else if (trimmed.startsWith('- ') || trimmed.startsWith('* ')) {
        flushParagraph();
        blocks.add(BulletBlock(trimmed.substring(2).trim()));
      } else if (RegExp(r'^\d+\.\s+').hasMatch(trimmed)) {
        flushParagraph();
        final m = RegExp(r'^(\d+\.)\s+(.*)$').firstMatch(trimmed);
        blocks.add(
          BulletBlock(
            m?.group(2) ?? trimmed,
            marker: m?.group(1) ?? '•',
          ),
        );
      } else if (trimmed.trim().isEmpty) {
        flushParagraph();
      } else {
        buffer.add(line);
      }
      i++;
    }
    flushParagraph();
    return blocks;
  }
}
