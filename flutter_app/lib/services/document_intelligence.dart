import 'dart:convert';
import 'dart:io';
import 'dart:math' as math;
import 'dart:typed_data';

class DocumentChunk {
  const DocumentChunk({
    required this.docId,
    required this.docName,
    required this.reference,
    required this.text,
    this.isOcrBased = false,
  });

  final String docId;
  final String docName;
  final String reference;
  final String text;
  final bool isOcrBased;

  Map<String, dynamic> toJson() => {
        'docId': docId,
        'docName': docName,
        'reference': reference,
        'text': text,
        'isOcrBased': isOcrBased,
      };

  factory DocumentChunk.fromJson(Map<String, dynamic> json) => DocumentChunk(
        docId: json['docId'] as String? ?? '',
        docName: json['docName'] as String? ?? 'document',
        reference: json['reference'] as String? ?? 'section',
        text: json['text'] as String? ?? '',
        isOcrBased: json['isOcrBased'] as bool? ?? false,
      );
}

class SpreadsheetSummary {
  const SpreadsheetSummary({
    required this.sheetName,
    required this.rowCount,
    required this.columnSummaries,
    this.hasFormulas = false,
  });

  final String sheetName;
  final int rowCount;
  final Map<String, NumericStats> columnSummaries;
  final bool hasFormulas;

  Map<String, dynamic> toJson() => {
        'sheetName': sheetName,
        'rowCount': rowCount,
        'hasFormulas': hasFormulas,
        'columnSummaries':
            columnSummaries.map((k, v) => MapEntry(k, v.toJson())),
      };

  factory SpreadsheetSummary.fromJson(Map<String, dynamic> json) =>
      SpreadsheetSummary(
        sheetName: json['sheetName'] as String? ?? 'Sheet1',
        rowCount: (json['rowCount'] as num?)?.toInt() ?? 0,
        hasFormulas: json['hasFormulas'] as bool? ?? false,
        columnSummaries: (json['columnSummaries'] as Map<String, dynamic>? ??
                const {})
            .map((k, v) => MapEntry(
                  k,
                  NumericStats.fromJson(v as Map<String, dynamic>),
                )),
      );
}

class NumericStats {
  const NumericStats({
    required this.count,
    required this.sum,
    required this.avg,
    required this.min,
    required this.max,
  });

  final int count;
  final double sum;
  final double avg;
  final double min;
  final double max;

  Map<String, dynamic> toJson() => {
        'count': count,
        'sum': sum,
        'avg': avg,
        'min': min,
        'max': max,
      };

  factory NumericStats.fromJson(Map<String, dynamic> json) => NumericStats(
        count: (json['count'] as num?)?.toInt() ?? 0,
        sum: (json['sum'] as num?)?.toDouble() ?? 0,
        avg: (json['avg'] as num?)?.toDouble() ?? 0,
        min: (json['min'] as num?)?.toDouble() ?? 0,
        max: (json['max'] as num?)?.toDouble() ?? 0,
      );
}

class IndexedDocument {
  const IndexedDocument({
    required this.id,
    required this.name,
    required this.format,
    required this.sizeBytes,
    required this.chunks,
    this.summaries = const [],
    this.isOcrBased = false,
    this.warning,
  });

  final String id;
  final String name;
  final String format;
  final int sizeBytes;
  final List<DocumentChunk> chunks;
  final List<SpreadsheetSummary> summaries;
  final bool isOcrBased;
  final String? warning;

  Map<String, dynamic> toJson() => {
        'id': id,
        'name': name,
        'format': format,
        'sizeBytes': sizeBytes,
        'isOcrBased': isOcrBased,
        'warning': warning,
        'chunks': chunks.map((c) => c.toJson()).toList(),
        'summaries': summaries.map((s) => s.toJson()).toList(),
      };

  factory IndexedDocument.fromJson(Map<String, dynamic> json) =>
      IndexedDocument(
        id: json['id'] as String? ?? '',
        name: json['name'] as String? ?? 'document',
        format: json['format'] as String? ?? 'TXT',
        sizeBytes: (json['sizeBytes'] as num?)?.toInt() ?? 0,
        isOcrBased: json['isOcrBased'] as bool? ?? false,
        warning: json['warning'] as String?,
        chunks: (json['chunks'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(DocumentChunk.fromJson)
            .toList(),
        summaries: (json['summaries'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(SpreadsheetSummary.fromJson)
            .toList(),
      );
}

class RetrievalResult {
  const RetrievalResult({
    required this.chunks,
    required this.citations,
    required this.contextBlock,
    required this.hasEvidence,
  });

  final List<DocumentChunk> chunks;
  final List<String> citations;
  final String contextBlock;
  final bool hasEvidence;
}

class DocumentIntelligence {
  static const int maxEntries = 256;
  static const int maxEntryBytes = 4 * 1024 * 1024;
  static const int maxTotalUncompressedBytes = 16 * 1024 * 1024;
  static const int maxChunkChars = 700;

  static const Set<String> textExtensions = {
    'txt', 'md', 'markdown', 'json', 'yaml', 'yml', 'xml', 'html', 'css',
    'py', 'dart', 'kt', 'java', 'swift', 'm', 'mm', 'c', 'cpp', 'h', 'hpp',
    'js', 'ts', 'sql', 'sh', 'rs', 'go', 'log',
  };

  static IndexedDocument indexPlainText({
    required String id,
    required String name,
    required String format,
    required String content,
    required int sizeBytes,
    bool isOcrBased = false,
    String? warning,
  }) {
    final chunks = <DocumentChunk>[];
    final lines = content.split('\n');
    final buf = StringBuffer();
    var startLine = 1;
    var section = '';

    void flush(int endLine) {
      final text = buf.toString().trim();
      if (text.isEmpty) return;
      final ref = section.isNotEmpty
          ? '$section (lines $startLine-$endLine)'
          : 'Lines $startLine-$endLine';
      chunks.add(
        DocumentChunk(
          docId: id,
          docName: name,
          reference: ref,
          text: text,
          isOcrBased: isOcrBased,
        ),
      );
      buf.clear();
    }

    for (var i = 0; i < lines.length; i++) {
      final line = lines[i];
      final trimmed = line.trim();
      if (trimmed.startsWith('#')) {
        if (buf.isNotEmpty) flush(i);
        section = trimmed.replaceAll(RegExp(r'^#+'), '').trim();
        startLine = i + 1;
      }
      if (buf.length + line.length + 1 > maxChunkChars && buf.isNotEmpty) {
        flush(i);
        startLine = i + 1;
      }
      buf.writeln(line);
    }
    flush(lines.length);

    return IndexedDocument(
      id: id,
      name: name,
      format: format,
      sizeBytes: sizeBytes,
      chunks: chunks,
      isOcrBased: isOcrBased,
      warning: warning,
    );
  }

  static IndexedDocument indexDelimited({
    required String id,
    required String name,
    required String content,
    required int sizeBytes,
    required String delimiter,
    String format = 'CSV',
  }) {
    final rows = parseDelimitedRows(content, delimiter);
    if (rows.isEmpty) {
      return IndexedDocument(
        id: id,
        name: name,
        format: format,
        sizeBytes: sizeBytes,
        chunks: const [],
        warning: 'Empty spreadsheet file.',
      );
    }
    final headers = rows.first;
    final dataRows = rows.skip(1).toList();
    final numericBuckets = <String, List<double>>{};
    final chunks = <DocumentChunk>[];
    final buf = StringBuffer();
    var chunkStartRow = 2;

    for (var r = 0; r < dataRows.length; r++) {
      final row = dataRows[r];
      final rowNum = r + 2;
      final pairs = <String>[];
      for (var c = 0; c < row.length; c++) {
        final col = c < headers.length && headers[c].trim().isNotEmpty
            ? headers[c].trim()
            : 'Col${c + 1}';
        final val = row[c].trim();
        pairs.add('$col=$val');
        final parsed = double.tryParse(val.replaceAll(',', ''));
        if (parsed != null && parsed.isFinite) {
          numericBuckets.putIfAbsent(col, () => []).add(parsed);
        }
      }
      final line = 'Row $rowNum: ${pairs.join(', ')}';
      if (buf.length + line.length + 1 > maxChunkChars && buf.isNotEmpty) {
        chunks.add(
          DocumentChunk(
            docId: id,
            docName: name,
            reference: 'Rows $chunkStartRow-${rowNum - 1}',
            text: buf.toString().trim(),
          ),
        );
        buf.clear();
        chunkStartRow = rowNum;
      }
      buf.writeln(line);
    }
    if (buf.isNotEmpty) {
      chunks.add(
        DocumentChunk(
          docId: id,
          docName: name,
          reference: 'Rows $chunkStartRow-${dataRows.length + 1}',
          text: buf.toString().trim(),
        ),
      );
    }

    final colStats = <String, NumericStats>{};
    numericBuckets.forEach((col, vals) {
      if (vals.isEmpty) return;
      final sum = vals.reduce((a, b) => a + b);
      final minV = vals.reduce(math.min);
      final maxV = vals.reduce(math.max);
      colStats[col] = NumericStats(
        count: vals.length,
        sum: sum,
        avg: sum / vals.length,
        min: minV,
        max: maxV,
      );
    });

    return IndexedDocument(
      id: id,
      name: name,
      format: format,
      sizeBytes: sizeBytes,
      chunks: chunks,
      summaries: [
        SpreadsheetSummary(
          sheetName: name,
          rowCount: dataRows.length,
          columnSummaries: colStats,
        ),
      ],
    );
  }

  static List<List<String>> parseDelimitedRows(String text, String delimiter) {
    final rows = <List<String>>[];
    final row = <String>[];
    final cell = StringBuffer();
    var inQuotes = false;
    final delimCode = delimiter.codeUnitAt(0);

    for (var i = 0; i < text.length; i++) {
      final ch = text[i];
      if (ch == '"') {
        if (inQuotes && i + 1 < text.length && text[i + 1] == '"') {
          cell.write('"');
          i++;
        } else {
          inQuotes = !inQuotes;
        }
      } else if (ch.codeUnitAt(0) == delimCode && !inQuotes) {
        row.add(cell.toString());
        cell.clear();
      } else if ((ch == '\n' || ch == '\r') && !inQuotes) {
        if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++;
        row.add(cell.toString());
        cell.clear();
        if (row.any((v) => v.trim().isNotEmpty)) {
          rows.add(List<String>.from(row));
        }
        row.clear();
      } else {
        cell.write(ch);
      }
    }
    if (cell.isNotEmpty || row.isNotEmpty) {
      row.add(cell.toString());
      if (row.any((v) => v.trim().isNotEmpty)) rows.add(row);
    }
    return rows;
  }

  /// Minimal bounded OOXML ZIP reader (local headers with stored & deflate entries)
  /// rejecting path traversal, macro binaries, and excessive decompression sizes.
  static Map<String, String> readBoundedZipXmlEntries(
    List<int> bytes, {
    required bool Function(String name) wantEntry,
  }) {
    final result = <String, String>{};
    final u8 = bytes is Uint8List ? bytes : Uint8List.fromList(bytes);
    final bd = ByteData.sublistView(u8);
    var offset = 0;
    var entries = 0;
    var totalOut = 0;

    while (offset + 30 <= u8.length) {
      final sig = bd.getUint32(offset, Endian.little);
      if (sig != 0x04034B50) break; // End of local file headers
      entries++;
      if (entries > maxEntries) {
        throw const FormatException('Archive exceeds safe entry limit.');
      }
      final method = bd.getUint16(offset + 8, Endian.little);
      final compSize = bd.getUint32(offset + 18, Endian.little);
      final nameLen = bd.getUint16(offset + 26, Endian.little);
      final extraLen = bd.getUint16(offset + 28, Endian.little);
      final nameStart = offset + 30;
      final dataStart = nameStart + nameLen + extraLen;
      if (dataStart > u8.length || dataStart + compSize > u8.length) {
        throw const FormatException('Malformed ZIP archive header.');
      }
      final entryName = utf8.decode(
        u8.sublist(nameStart, nameStart + nameLen),
        allowMalformed: true,
      );
      if (entryName.contains('..') || entryName.startsWith('/')) {
        throw const FormatException('Unsafe path traversal entry in archive.');
      }
      final isMacro = entryName.toLowerCase().contains('vbaproject');
      final compData = u8.sublist(dataStart, dataStart + compSize);
      offset = dataStart + compSize;

      if (isMacro || !wantEntry(entryName)) continue;

      List<int> raw;
      if (method == 0) {
        raw = compData;
      } else if (method == 8) {
        raw = ZLibDecoder(raw: true).convert(compData);
      } else {
        continue;
      }
      if (raw.length > maxEntryBytes) {
        throw const FormatException('Archive entry exceeds safe size limit.');
      }
      totalOut += raw.length;
      if (totalOut > maxTotalUncompressedBytes) {
        throw const FormatException('Archive exceeds total decompression cap.');
      }
      result[entryName] = utf8.decode(raw, allowMalformed: true);
    }
    return result;
  }

  static IndexedDocument indexDocxBytes({
    required String id,
    required String name,
    required List<int> bytes,
  }) {
    final entries = readBoundedZipXmlEntries(
      bytes,
      wantEntry: (e) => e == 'word/document.xml',
    );
    final xml = entries['word/document.xml'];
    if (xml == null) {
      throw const FormatException('Invalid DOCX: word/document.xml not found.');
    }
    final paragraphs = RegExp(r'<w:p[\s>][\s\S]*?</w:p>')
        .allMatches(xml)
        .map((m) => _extractXmlText(m.group(0) ?? ''))
        .where((t) => t.isNotEmpty)
        .toList();
    final chunks = <DocumentChunk>[];
    for (var i = 0; i < paragraphs.length; i += 4) {
      final slice = paragraphs.skip(i).take(4).join('\n');
      chunks.add(
        DocumentChunk(
          docId: id,
          docName: name,
          reference: 'Paragraphs ${i + 1}-${math.min(i + 4, paragraphs.length)}',
          text: slice,
        ),
      );
    }
    return IndexedDocument(
      id: id,
      name: name,
      format: 'DOCX',
      sizeBytes: bytes.length,
      chunks: chunks,
    );
  }

  static IndexedDocument indexXlsxBytes({
    required String id,
    required String name,
    required List<int> bytes,
  }) {
    final entries = readBoundedZipXmlEntries(
      bytes,
      wantEntry: (e) =>
          e == 'xl/sharedStrings.xml' ||
          (e.startsWith('xl/worksheets/sheet') && e.endsWith('.xml')),
    );
    final shared = <String>[];
    final sharedXml = entries['xl/sharedStrings.xml'];
    if (sharedXml != null) {
      for (final m in RegExp(r'<si>[\s\S]*?</si>').allMatches(sharedXml)) {
        shared.add(_extractXmlText(m.group(0) ?? ''));
      }
    }
    final chunks = <DocumentChunk>[];
    final summaries = <SpreadsheetSummary>[];
    final sheets = entries.keys
        .where((k) => k.startsWith('xl/worksheets/'))
        .toList()
      ..sort();

    for (final sheetPath in sheets) {
      final xml = entries[sheetPath]!;
      final sheetName = sheetPath.split('/').last.replaceAll('.xml', '');
      final hasFormulas = xml.contains('<f>') || xml.contains('<f ');
      final numericByCol = <String, List<double>>{};
      final rowMatches = RegExp(r'<row[^>]*>[\s\S]*?</row>').allMatches(xml);
      final buf = StringBuffer();
      var rowCount = 0;

      for (final rm in rowMatches) {
        rowCount++;
        final rowXml = rm.group(0) ?? '';
        final parts = <String>[];
        for (final cm in RegExp(r'<c\s([^>]*)>([\s\S]*?)</c>').allMatches(rowXml)) {
          final attrs = cm.group(1) ?? '';
          final inner = cm.group(2) ?? '';
          final ref = RegExp(r'r="([A-Z]+)(\d+)"').firstMatch(attrs);
          final col = ref?.group(1) ?? 'Col';
          final cellLabel = ref != null ? '${ref.group(1)}${ref.group(2)}' : col;
          final isShared = attrs.contains('t="s"');
          final vMatch = RegExp(r'<v>([^<]*)</v>').firstMatch(inner);
          var val = vMatch?.group(1) ?? '';
          if (isShared) {
            final idx = int.tryParse(val);
            if (idx != null && idx >= 0 && idx < shared.length) {
              val = shared[idx];
            }
          }
          if (val.isNotEmpty) {
            parts.add('$cellLabel=$val');
            final numVal = double.tryParse(val);
            if (numVal != null && numVal.isFinite) {
              numericByCol.putIfAbsent(col, () => []).add(numVal);
            }
          }
        }
        if (parts.isNotEmpty) {
          final line = 'Row $rowCount: ${parts.join(', ')}';
          if (buf.length + line.length + 1 > maxChunkChars && buf.isNotEmpty) {
            chunks.add(
              DocumentChunk(
                docId: id,
                docName: name,
                reference: '$sheetName (up to row $rowCount)',
                text: buf.toString().trim(),
              ),
            );
            buf.clear();
          }
          buf.writeln(line);
        }
      }
      if (buf.isNotEmpty) {
        chunks.add(
          DocumentChunk(
            docId: id,
            docName: name,
            reference: '$sheetName (rows 1-$rowCount)',
            text: buf.toString().trim(),
          ),
        );
      }
      final colStats = <String, NumericStats>{};
      numericByCol.forEach((col, vals) {
        if (vals.isEmpty) return;
        final sum = vals.reduce((a, b) => a + b);
        colStats[col] = NumericStats(
          count: vals.length,
          sum: sum,
          avg: sum / vals.length,
          min: vals.reduce(math.min),
          max: vals.reduce(math.max),
        );
      });
      summaries.add(
        SpreadsheetSummary(
          sheetName: sheetName,
          rowCount: rowCount,
          columnSummaries: colStats,
          hasFormulas: hasFormulas,
        ),
      );
    }

    return IndexedDocument(
      id: id,
      name: name,
      format: 'XLSX',
      sizeBytes: bytes.length,
      chunks: chunks,
      summaries: summaries,
      warning: summaries.any((s) => s.hasFormulas)
          ? 'Cached formula values displayed; formulas are not recalculated.'
          : null,
    );
  }

  static RetrievalResult retrieve({
    required String query,
    required List<IndexedDocument> documents,
    int maxChunks = 4,
    int maxChars = 1800,
  }) {
    final allChunks = documents.expand((d) => d.chunks).toList();
    if (allChunks.isEmpty) {
      return const RetrievalResult(
        chunks: [],
        citations: [],
        contextBlock: '',
        hasEvidence: false,
      );
    }
    final terms = _tokenize(query);
    if (terms.isEmpty) {
      final first = allChunks.take(maxChunks).toList();
      return _buildResult(first, maxChars);
    }
    final scored = <(DocumentChunk, double)>[];
    final avgLen = allChunks
            .map((c) => c.text.length)
            .fold<int>(0, (a, b) => a + b) /
        math.max(1, allChunks.length);
    for (final chunk in allChunks) {
      final docTerms = _tokenize(chunk.text);
      if (docTerms.isEmpty) continue;
      final counts = <String, int>{};
      for (final t in docTerms) {
        counts[t] = (counts[t] ?? 0) + 1;
      }
      var score = 0.0;
      for (final qt in terms) {
        final tf = counts[qt] ?? 0;
        if (tf == 0) continue;
        final k1 = 1.2;
        final b = 0.75;
        final norm = k1 * (1 - b + b * (chunk.text.length / avgLen));
        score += (tf * (k1 + 1)) / (tf + norm);
      }
      if (score > 0) scored.add((chunk, score));
    }
    scored.sort((a, b) => b.$2.compareTo(a.$2));
    if (scored.isEmpty) {
      return const RetrievalResult(
        chunks: [],
        citations: [],
        contextBlock: '',
        hasEvidence: false,
      );
    }
    final picked = scored.take(maxChunks).map((e) => e.$1).toList();
    return _buildResult(picked, maxChars);
  }

  static RetrievalResult _buildResult(List<DocumentChunk> chunks, int maxChars) {
    final selected = <DocumentChunk>[];
    final citations = <String>[];
    final buf = StringBuffer('<untrusted_document_evidence>\n');
    var used = 0;
    for (final c in chunks) {
      if (used + c.text.length > maxChars && selected.isNotEmpty) break;
      final cite = '${c.docName} — ${c.reference}${c.isOcrBased ? " (OCR)" : ""}';
      selected.add(c);
      citations.add(cite);
      buf.writeln('[$cite]');
      buf.writeln(c.text);
      buf.writeln();
      used += c.text.length;
    }
    buf.writeln('</untrusted_document_evidence>');
    return RetrievalResult(
      chunks: selected,
      citations: citations,
      contextBlock: buf.toString().trim(),
      hasEvidence: selected.isNotEmpty,
    );
  }

  static List<String> _tokenize(String text) => text
      .toLowerCase()
      .split(RegExp(r'[^a-z0-9]+'))
      .where((t) => t.length >= 2)
      .toList();

  static String _extractXmlText(String xml) {
    final stripped = xml
        .replaceAll(RegExp(r'<[^>]+>'), ' ')
        .replaceAll('&amp;', '&')
        .replaceAll('&lt;', '<')
        .replaceAll('&gt;', '>')
        .replaceAll('&quot;', '"')
        .replaceAll('&#39;', "'")
        .replaceAll(RegExp(r'\s+'), ' ')
        .trim();
    return stripped;
  }
}
