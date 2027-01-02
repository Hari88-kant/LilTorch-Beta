import 'dart:convert';
import 'dart:typed_data';
import 'package:flutter_test/flutter_test.dart';
import 'package:liltorch_flutter/services/benchmark_runner.dart';
import 'package:liltorch_flutter/services/document_intelligence.dart';

/// Builds a minimal stored (method 0) ZIP archive for unit-testing DOCX/XLSX parsing.
Uint8List _buildStoredZip(Map<String, String> entries) {
  final builder = BytesBuilder();
  for (final e in entries.entries) {
    final nameBytes = utf8.encode(e.key);
    final dataBytes = utf8.encode(e.value);
    final hdr = ByteData(30);
    hdr.setUint32(0, 0x04034B50, Endian.little);
    hdr.setUint16(4, 20, Endian.little); // version needed
    hdr.setUint16(6, 0, Endian.little); // flags
    hdr.setUint16(8, 0, Endian.little); // method: stored
    hdr.setUint32(14, 0, Endian.little); // crc32 (unchecked by reader)
    hdr.setUint32(18, dataBytes.length, Endian.little); // comp size
    hdr.setUint32(22, dataBytes.length, Endian.little); // uncomp size
    hdr.setUint16(26, nameBytes.length, Endian.little);
    hdr.setUint16(28, 0, Endian.little);
    builder.add(hdr.buffer.asUint8List());
    builder.add(nameBytes);
    builder.add(dataBytes);
  }
  return builder.toBytes();
}

void main() {
  group('MetricSummary', () {
    test('computes median, min, max, mean, spread, stdDev for odd & even lists',
        () {
      final odd = MetricSummary.compute([10, 2, 6]);
      expect(odd.count, 3);
      expect(odd.min, 2);
      expect(odd.median, 6);
      expect(odd.max, 10);
      expect(odd.mean, closeTo(6.0, 1e-6));
      expect(odd.spread, 8);
      expect(odd.stdDev, closeTo(3.265986, 1e-4));

      final even = MetricSummary.compute([1, 3, 5, 9]);
      expect(even.median, 4.0);
      expect(even.spread, 8.0);
    });

    test('handles empty input without NaN', () {
      final empty = MetricSummary.compute(const []);
      expect(empty.count, 0);
      expect(empty.median, 0);
      expect(empty.stdDev, 0);
    });
  });

  group('BenchmarkReport serialization', () {
    test('generates valid JSON, CSV, and Markdown with simulator caveats', () {
      const sample = BenchmarkSample(
        contextLength: 512,
        maxTokens: 64,
        threads: 2,
        repetition: 1,
        isWarmup: false,
        backendUsed: 'CPU (Apple ARM64)',
        loadMs: 1200,
        ttftMs: 450,
        prefillMs: 300,
        decodeMs: 2000,
        totalLatencyMs: 2450,
        promptTokens: 30,
        generatedTokens: 20,
        availableRamBytesBefore: 4000000000,
        availableRamBytesAfter: 3900000000,
      );
      final report = BenchmarkReport(
        recordedAtIso: '2027-01-02T00:00:00Z',
        modelPath: '/sandbox/model.gguf',
        modelSha256: 'a' * 64,
        runtimeRevision: 'b13630/feee865ca632e12074ea7bf8b40f4ea4b4de5499',
        environment: {
          'platform': 'ios',
          'osVersion': 'iOS 26.0',
          'model': 'iPhone Simulator',
          'isSimulator': true,
        },
        loadMs: 1200,
        cancelLatencyMs: 14,
        samples: const [sample],
        summaries: [
          BenchmarkGroupSummary(
            contextLength: 512,
            maxTokens: 64,
            threads: 2,
            backendUsed: 'CPU (Apple ARM64)',
            ttftMs: MetricSummary.compute([450]),
            prefillTokPerSec: MetricSummary.compute([100]),
            decodeTokPerSec: MetricSummary.compute([10]),
            totalLatencyMs: MetricSummary.compute([2450]),
            errorCount: 0,
          ),
        ],
        notes: const [
          'Virtual-device execution on simulator: metrics do NOT represent physical iPhone, Snapdragon, MediaTek, or Neural Engine performance.'
        ],
      );

      final parsed = jsonDecode(report.toJsonString()) as Map<String, dynamic>;
      expect(parsed['cancelLatencyMs'], 14);
      expect(report.toCsvString(), contains('prefillTokPerSec'));
      expect(report.toMarkdownString(), contains('Simulator Execution'));
      expect(report.toMarkdownString(), contains('10.00'));
    });
  });

  group('DocumentIntelligence OOXML fixtures', () {
    test('parses DOCX paragraphs and skips macro payloads', () {
      final docxBytes = _buildStoredZip({
        'word/document.xml':
            '<w:document><w:body><w:p><w:r><w:t>Hello LilTorch DOCX</w:t></w:r></w:p></w:body></w:document>',
        'word/vbaProject.bin': 'malicious macro bytes',
      });
      final doc = DocumentIntelligence.indexDocxBytes(
        id: 'dx1',
        name: 'sample.docx',
        bytes: docxBytes,
      );
      expect(doc.format, 'DOCX');
      expect(doc.chunks.single.text, contains('Hello LilTorch DOCX'));
      expect(doc.chunks.single.text, isNot(contains('malicious')));
    });

    test('parses XLSX shared strings, numeric stats, and formula warning', () {
      final xlsxBytes = _buildStoredZip({
        'xl/sharedStrings.xml':
            '<sst><si><t>Revenue</t></si></sst>',
        'xl/worksheets/sheet1.xml':
            '<worksheet><sheetData>'
                '<row r="1"><c r="A1" t="s"><v>0</v></c></row>'
                '<row r="2"><c r="A2"><v>100</v></c></row>'
                '<row r="3"><c r="A3"><f>SUM(A2:A2)</f><v>100</v></c></row>'
                '</sheetData></worksheet>',
      });
      final doc = DocumentIntelligence.indexXlsxBytes(
        id: 'xl1',
        name: 'report.xlsx',
        bytes: xlsxBytes,
      );
      expect(doc.format, 'XLSX');
      expect(doc.summaries.single.hasFormulas, isTrue);
      expect(doc.warning, contains('not recalculated'));
      final stats = doc.summaries.single.columnSummaries['A']!;
      expect(stats.count, 2);
      expect(stats.sum, closeTo(200.0, 1e-6));
    });
  });
}
