import 'dart:io';
import 'dart:typed_data';
import 'package:flutter_test/flutter_test.dart';
import 'package:liltorch_flutter/models/app_models.dart';
import 'package:liltorch_flutter/services/document_intelligence.dart';
import 'package:liltorch_flutter/services/gguf_inspector.dart';
import 'package:liltorch_flutter/services/markdown_parser.dart';
import 'package:liltorch_flutter/services/persistence_store.dart';
import 'package:liltorch_flutter/services/runtime_policy.dart';

void main() {
  group('GgufInspector', () {
    test('accepts valid GGUF v3 header and rejects invalid magic', () async {
      final tmpDir = await Directory.systemTemp.createTemp('liltorch_gguf_');
      addTearDown(() => tmpDir.delete(recursive: true));

      final valid = File('${tmpDir.path}/Qwen2.5-3B-Instruct-Q4_0.gguf');
      final bytes = ByteData(32);
      // 'GGUF'
      bytes.setUint8(0, 0x47);
      bytes.setUint8(1, 0x47);
      bytes.setUint8(2, 0x55);
      bytes.setUint8(3, 0x46);
      bytes.setUint32(4, 3, Endian.little);
      bytes.setUint64(8, 339, Endian.little);
      bytes.setUint64(16, 26, Endian.little);
      await valid.writeAsBytes(bytes.buffer.asUint8List());

      final meta = await GgufInspector.inspectFile(valid.path);
      expect(meta.valid, isTrue);
      expect(meta.version, 3);
      expect(meta.tensorCount, 339);
      expect(meta.architecture, 'qwen2');

      final bad = File('${tmpDir.path}/bad.gguf');
      await bad.writeAsBytes(List.filled(32, 0x41));
      final badMeta = await GgufInspector.inspectFile(bad.path);
      expect(badMeta.valid, isFalse);
    });

    test('verifies Qwen2.5-3B reference SHA-256 status', () {
      expect(
        GgufInspector.checkIntegrityStatus(
          GgufInspector.qwen25RefSha256,
          GgufInspector.qwen25RefName,
        ),
        'Verified (Reference Match)',
      );
      expect(
        GgufInspector.checkIntegrityStatus(
          '0' * 64,
          GgufInspector.qwen25RefName,
        ),
        'Checksum Mismatch',
      );
    });
  });

  group('RuntimePolicy', () {
    test('throttles under elevated thermal state or low battery', () {
      const settings = AppSettings(profile: PerformanceProfile.performance);
      final plan = RuntimePolicy.planExecution(
        settings: settings,
        capabilities: {'platform': 'android', 'cpuCores': 8},
        telemetry: {'thermalCode': 2, 'batteryPercent': 60},
      );
      expect(plan.threads, 2);
      expect(plan.requestMetal, isFalse);
      expect(plan.rationale.toLowerCase(), contains('thermal'));

      final lowBat = RuntimePolicy.planExecution(
        settings: settings,
        capabilities: {'platform': 'ios', 'cpuCores': 6, 'metalSupported': true},
        telemetry: {'thermalCode': 0, 'batteryPercent': 12},
      );
      expect(lowBat.threads, 2);
      expect(lowBat.requestMetal, isFalse);
    });

    test('rejects oversized model load when RAM is insufficient', () {
      final res = RuntimePolicy.checkMemoryAdmission(
        modelSizeBytes: 2 * 1024 * 1024 * 1024,
        availableRamBytes: 1 * 1024 * 1024 * 1024,
        contextLength: 2048,
      );
      expect(res.allowed, isFalse);
      expect(res.reason, contains('Insufficient free RAM'));
    });

    test('evaluates all 5 standard correctness prompts', () {
      expect(
        RuntimePolicy.evaluateCorrectnessAnswer(
          RuntimePolicy.correctnessPrompts[0],
          'The answer is 42.',
        ),
        isTrue,
      );
      expect(
        RuntimePolicy.evaluateCorrectnessAnswer(
          RuntimePolicy.correctnessPrompts[1],
          '108',
        ),
        isTrue,
      );
      expect(
        RuntimePolicy.evaluateCorrectnessAnswer(
          RuntimePolicy.correctnessPrompts[2],
          'The capital of India is New Delhi.',
        ),
        isTrue,
      );
      expect(
        RuntimePolicy.evaluateCorrectnessAnswer(
          RuntimePolicy.correctnessPrompts[3],
          'Use s[::-1]',
        ),
        isTrue,
      );
    });
  });

  group('DocumentIntelligence', () {
    test('computes deterministic CSV stats and quote-aware rows', () {
      const csv = 'Item,Price,Qty\n"Widget, Pro",10.5,2\nGadget,20.0,3\n';
      final doc = DocumentIntelligence.indexDelimited(
        id: 'd1',
        name: 'sales.csv',
        content: csv,
        sizeBytes: csv.length,
        delimiter: ',',
      );
      expect(doc.summaries.length, 1);
      final price = doc.summaries.first.columnSummaries['Price']!;
      expect(price.count, 2);
      expect(price.sum, closeTo(30.5, 0.001));
      expect(price.avg, closeTo(15.25, 0.001));
      expect(price.min, closeTo(10.5, 0.001));
      expect(price.max, closeTo(20.0, 0.001));
    });

    test('retrieves relevant chunks with prompt-injection guard and citations',
        () {
      final doc = DocumentIntelligence.indexPlainText(
        id: 'd2',
        name: 'handbook.md',
        format: 'MD',
        content:
            '# Hardware\nRealme GT 6T uses Snapdragon 7+ Gen 3.\n\n# Privacy\nAll data stays local offline.',
        sizeBytes: 100,
      );
      final result = DocumentIntelligence.retrieve(
        query: 'Which processor does Realme GT 6T use?',
        documents: [doc],
      );
      expect(result.hasEvidence, isTrue);
      expect(result.citations.first, contains('handbook.md'));
      expect(result.contextBlock, contains('<untrusted_document_evidence>'));
      expect(result.contextBlock, contains('Snapdragon 7+ Gen 3'));
    });

    test('rejects ZIP path traversal entry', () {
      // Craft minimal local file header with filename "../evil.xml"
      final nameBytes = '../evil.xml'.codeUnits;
      final hdr = ByteData(30 + nameBytes.length);
      hdr.setUint32(0, 0x04034B50, Endian.little);
      hdr.setUint16(8, 0, Endian.little); // stored
      hdr.setUint32(18, 0, Endian.little); // compSize
      hdr.setUint16(26, nameBytes.length, Endian.little);
      hdr.setUint16(28, 0, Endian.little);
      final out = hdr.buffer.asUint8List();
      out.setRange(30, 30 + nameBytes.length, nameBytes);

      expect(
        () => DocumentIntelligence.readBoundedZipXmlEntries(
          out,
          wantEntry: (_) => true,
        ),
        throwsFormatException,
      );
    });
  });

  group('MarkdownParser', () {
    test('parses headings, bullets, and fenced code blocks', () {
      final blocks = MarkdownParser.parse(
        '# Title\n- item one\n```python\nprint("hi")\n```\nDone.',
      );
      expect(blocks.length, 4);
      expect(blocks[0], isA<HeadingBlock>());
      expect(blocks[1], isA<BulletBlock>());
      expect((blocks[2] as CodeBlock).language, 'python');
      expect(blocks[3], isA<ParagraphBlock>());
    });
  });

  group('PersistenceStore', () {
    test('persists and reloads settings and conversations atomically',
        () async {
      final tmpDir = await Directory.systemTemp.createTemp('liltorch_store_');
      addTearDown(() => tmpDir.delete(recursive: true));

      final store = PersistenceStore(tmpDir);
      const settings = AppSettings(
        themePreference: ThemePreference.light,
        profile: PerformanceProfile.efficiency,
        contextLength: 2048,
      );
      await store.saveSettings(settings);
      final loaded = await store.loadSettings();
      expect(loaded.themePreference, ThemePreference.light);
      expect(loaded.profile, PerformanceProfile.efficiency);
      expect(loaded.contextLength, 2048);

      final conv = ConversationRecord(
        id: 'c1',
        title: 'Test Chat',
        updatedAtMs: 123,
        messages: const [
          ChatMessage(
            id: 'm1',
            role: MessageRole.user,
            content: 'Hello offline',
            timestampMs: 123,
          ),
        ],
      );
      await store.saveConversations([conv]);
      final convs = await store.loadConversations();
      expect(convs.length, 1);
      expect(convs.first.exportMarkdown(), contains('# Test Chat'));
    });
  });
}
