import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:integration_test/integration_test.dart';
import 'package:liltorch_flutter/main.dart';
import 'package:liltorch_flutter/services/benchmark_runner.dart';
import 'package:liltorch_flutter/services/document_intelligence.dart';
import 'package:liltorch_flutter/services/gguf_inspector.dart';
import 'package:liltorch_flutter/services/runtime_policy.dart';
import 'package:liltorch_native/liltorch_native.dart';

/// Automated Flutter integration test suite for virtual and physical devices.
///
/// UI, navigation, theme, accessibility, and document-fixture tests always run.
/// Native GGUF inference tests and benchmarks ONLY run when a real local model
/// path is provided via `--dart-define=LILTORCH_MODEL_PATH=/path/to/model.gguf`.
/// No mocked AI responses are used in native inference or benchmark runs.
void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();

  const modelPath = String.fromEnvironment('LILTORCH_MODEL_PATH');
  const runBenchmark = bool.fromEnvironment('LILTORCH_RUN_BENCHMARK');
  const requestMetal = bool.fromEnvironment('LILTORCH_REQUEST_METAL');

  testWidgets('5-tab navigation, theme switch, reduced motion, and composer',
      (tester) async {
    final runtime = NativeRuntime();
    await tester.pumpWidget(LilTorchApp(runtime: runtime));
    await tester.pumpAndSettle(const Duration(seconds: 2));

    // Chat tab default state (unloaded, no mock generation).
    expect(find.text('LilTorch'), findsOneWidget);
    expect(find.text('No model loaded'), findsOneWidget);
    final sendButton = tester.widget<IconButton>(
      find.widgetWithIcon(IconButton, Icons.arrow_upward_rounded),
    );
    expect(sendButton.onPressed, isNull);

    // Models tab
    await tester.tap(find.text('Models'));
    await tester.pumpAndSettle();
    expect(find.text('Model Library'), findsOneWidget);

    // Docs tab
    await tester.tap(find.text('Docs'));
    await tester.pumpAndSettle();
    expect(find.text('Document Workspace'), findsOneWidget);
    expect(find.text('OCR vs Multimodal Vision'), findsOneWidget);

    // Metrics tab
    await tester.tap(find.text('Metrics'));
    await tester.pumpAndSettle();
    expect(find.text('Hardware & Metrics'), findsOneWidget);
    expect(find.text('Device Capabilities & Backend Honesty'), findsOneWidget);

    // Settings tab: theme switching + reduced motion toggle
    await tester.tap(find.text('Settings'));
    await tester.pumpAndSettle();
    expect(find.text('Execution Profile'), findsOneWidget);

    await tester.scrollUntilVisible(find.text('Light'), 200);
    await tester.tap(find.text('Light'));
    await tester.pumpAndSettle();

    await tester.tap(find.text('OLED Black'));
    await tester.pumpAndSettle();

    final reducedMotionSwitch = find.widgetWithText(
      SwitchListTile,
      'Force reduced animations',
    );
    await tester.scrollUntilVisible(reducedMotionSwitch, 150);
    await tester.tap(reducedMotionSwitch);
    await tester.pumpAndSettle();
    await tester.tap(reducedMotionSwitch);
    await tester.pumpAndSettle();
  });

  test('controlled document fixtures and invalid GGUF rejection', () async {
    final tmp = await Directory.systemTemp.createTemp('liltorch_it_');
    addTearDown(() => tmp.delete(recursive: true));

    // Corrupt GGUF rejection
    final badGguf = File('${tmp.path}/corrupt.gguf');
    await badGguf.writeAsBytes(Uint8List.fromList(List.filled(64, 0x42)));
    final badMeta = await GgufInspector.inspectFile(badGguf.path);
    expect(badMeta.valid, isFalse);

    // TXT / MD indexing + RAG retrieval + citations
    final md = DocumentIntelligence.indexPlainText(
      id: 'it_md',
      name: 'notes.md',
      format: 'MD',
      content:
          '# Architecture\nLilTorch stores chats privately on-device.\n# Security\nZero external transmission.',
      sizeBytes: 92,
    );
    final rag = DocumentIntelligence.retrieve(
      query: 'Where does LilTorch store chats?',
      documents: [md],
    );
    expect(rag.hasEvidence, isTrue);
    expect(rag.citations.first, contains('notes.md'));
    expect(rag.contextBlock, contains('<untrusted_document_evidence>'));

    // CSV deterministic calculations
    const csv = 'Item,Amount\nAlpha,12.5\nBeta,7.5\nGamma,10.0\n';
    final csvDoc = DocumentIntelligence.indexDelimited(
      id: 'it_csv',
      name: 'budget.csv',
      content: csv,
      sizeBytes: csv.length,
      delimiter: ',',
    );
    final stats = csvDoc.summaries.first.columnSummaries['Amount']!;
    expect(stats.count, 3);
    expect(stats.sum, closeTo(30.0, 1e-6));
    expect(stats.avg, closeTo(10.0, 1e-6));
  });

  test('native library probe & real GGUF inference smoke test', () async {
    final runtime = NativeRuntime();
    final caps = await runtime.getCapabilities();
    expect(caps['platform'], anyOf('ios', 'android'));
    expect((caps['cpuCores'] as num).toInt(), greaterThan(0));

    final tel = await runtime.getTelemetry();
    expect(tel.containsKey('thermalLabel'), isTrue);

    if (modelPath.isEmpty) {
      // Explicit honest skip — never simulate model generation.
      debugPrint(
        'SKIPPED native GGUF inference: pass --dart-define=LILTORCH_MODEL_PATH=/path/to/model.gguf',
      );
      return;
    }

    final file = File(modelPath);
    expect(await file.exists(), isTrue, reason: 'Model file missing: $modelPath');
    final meta = await GgufInspector.inspectFile(modelPath);
    expect(meta.valid, isTrue, reason: meta.error);

    final sha = await runtime.sha256File(modelPath);
    expect(sha.length, 64);
    debugPrint('Model SHA-256: $sha');

    final backend = await runtime.load(modelPath, metal: requestMetal);
    debugPrint('Active backend: $backend');
    try {
      await runtime.configure(
        contextLength: 1024,
        threads: 2,
        temperature: 0.0,
        topP: 1.0,
      );
      // Verify 4 exact-match correctness prompts (short greedy check).
      for (final p in RuntimePolicy.correctnessPrompts.take(4)) {
        final rawBytes = <int>[];
        await runtime.begin([
          {
            'role': 'system',
            'content': 'Answer concisely with the exact answer.'
          },
          {'role': 'user', 'content': p.question},
        ], 64);
        while (true) {
          final bytes = await runtime.next();
          if (bytes == null) break;
          rawBytes.addAll(bytes);
        }
        await runtime.reset();
        final answer = utf8.decode(rawBytes, allowMalformed: true).trim();
        debugPrint('Q: ${p.question} => A: $answer');
        expect(
          RuntimePolicy.evaluateCorrectnessAnswer(p, answer),
          isTrue,
          reason: 'Expected "${p.expectedToken}" in "$answer"',
        );
      }

      if (runBenchmark) {
        final runner = BenchmarkRunner(runtime: runtime);
        final report = await runner.runMatrix(
          modelPath: modelPath,
          config: const BenchmarkMatrixConfig(requestMetal: requestMetal),
        );
        debugPrint('=== BENCHMARK MARKDOWN ===\n${report.toMarkdownString()}');
        debugPrint('=== BENCHMARK CSV ===\n${report.toCsvString()}');
        final dirs = await runtime.getDirectories();
        final outDir = Directory('${dirs['documents']}/liltorch_benchmarks');
        await outDir.create(recursive: true);
        await File('${outDir.path}/benchmark_latest.json')
            .writeAsString(report.toJsonString());
        await File('${outDir.path}/benchmark_latest.csv')
            .writeAsString(report.toCsvString());
        await File('${outDir.path}/benchmark_latest.md')
            .writeAsString(report.toMarkdownString());
      }
    } finally {
      await runtime.unload();
    }
  });
}
