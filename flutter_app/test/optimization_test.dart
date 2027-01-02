import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';
import 'package:flutter_test/flutter_test.dart';
import 'package:liltorch_flutter/app_controller.dart';
import 'package:liltorch_flutter/models/app_models.dart';
import 'package:liltorch_flutter/services/document_intelligence.dart';
import 'package:liltorch_flutter/services/model_downloader.dart';
import 'package:liltorch_flutter/services/runtime_policy.dart';
import 'package:liltorch_native/liltorch_native.dart';

class _FakeRuntime implements LocalRuntime {
  final List<String> calls = [];
  bool failNext = false;
  int loadCount = 0;
  int configureCount = 0;
  int resetCount = 0;
  int nextRemaining = 1;

  @override
  Future<void> begin(List<Map<String, String>> messages, int maxTokens) async {
    calls.add('begin');
    nextRemaining = 1;
  }

  @override
  Future<void> cancel() async => calls.add('cancel');

  @override
  Future<void> configure({
    int contextLength = 1024,
    int threads = 2,
    double temperature = 0.2,
    double topP = 0.9,
  }) async {
    calls.add('configure');
    configureCount++;
  }

  @override
  Future<PdfExtractionResult> extractPdfText(String path) async =>
      const PdfExtractionResult(supported: false, pages: []);

  @override
  Future<Map<String, dynamic>> getCapabilities() async => {
        'platform': 'android',
        'cpuCores': 8,
        'totalRamBytes': 8 * 1024 * 1024 * 1024,
        'availableRamBytes': 5 * 1024 * 1024 * 1024,
      };

  @override
  Future<Map<String, String>> getDirectories() async => {};

  @override
  Future<NativeRuntimeStats> getStats() async => const NativeRuntimeStats(
        loadMs: 320,
        prefillMs: 40,
        decodeMs: 100,
        promptTokens: 12,
        generatedTokens: 4,
        contextUsed: 16,
        contextLimit: 1024,
        kvReusedTokens: 10,
        ctxReused: true,
      );

  @override
  Future<Map<String, dynamic>> getTelemetry() async => {
        'totalRamBytes': 8 * 1024 * 1024 * 1024,
        'availableRamBytes': 5 * 1024 * 1024 * 1024,
        'thermalCode': 0,
        'thermalLabel': 'Nominal',
        'batteryPercent': 80,
      };

  @override
  Future<String> load(
    String path, {
    required bool metal,
    bool useMmap = true,
  }) async {
    calls.add('load');
    loadCount++;
    return 'CPU (ARM64)';
  }

  @override
  Future<Uint8List?> next() async {
    if (failNext) throw StateError('boom');
    if (nextRemaining <= 0) return null;
    nextRemaining--;
    return Uint8List.fromList(utf8.encode('ok'));
  }

  @override
  Future<List<PickedFileInfo>> pickFiles({
    List<String> allowedExtensions = const [],
    bool allowMultiple = false,
    int maxFileSizeMb = 4096,
  }) async =>
      const [];

  @override
  Future<List<PickedFileInfo>> pickImages({bool allowMultiple = false}) async =>
      const [];

  @override
  Future<OcrResult> recognizeImageText(String path) async => const OcrResult(
        available: false,
        isOcrBased: true,
        text: '',
        blocks: 0,
        note: 'N/A',
      );

  @override
  Future<void> reset() async {
    calls.add('reset');
    resetCount++;
  }

  @override
  Future<String> sha256File(String path) async => 'a' * 64;

  @override
  Future<void> trimMemory() async => calls.add('trimMemory');

  @override
  Future<void> unload() async => calls.add('unload');
}

void main() {
  group('ContentRangeInfo', () {
    test('parses valid partial and unsatisfied headers and rejects bad ranges',
        () {
      final partial = ContentRangeInfo.parse('bytes 100-199/500');
      expect(partial, isNotNull);
      expect(partial!.start, 100);
      expect(partial.end, 199);
      expect(partial.total, 500);

      final star = ContentRangeInfo.parse('bytes 0-9/*');
      expect(star!.total, isNull);

      final unsat = ContentRangeInfo.parse('bytes */500');
      expect(unsat!.start, isNull);
      expect(unsat.total, 500);

      expect(ContentRangeInfo.parse('bytes 200-100/500'), isNull);
      expect(ContentRangeInfo.parse('bytes 0-500/500'), isNull);
      expect(ContentRangeInfo.parse('invalid'), isNull);
    });
  });

  group('ModelDownloader hardened resume', () {
    test('resumes via If-Range/Content-Range, restarts on ETag change, checks SHA',
        () async {
      final tmp = await Directory.systemTemp.createTemp('liltorch_dl_');
      addTearDown(() => tmp.delete(recursive: true));

      final payload = utf8.encode('0123456789ABCDEF');
      var etag = '"v1"';
      String? lastIfRange;
      final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
      addTearDown(() => server.close(force: true));

      server.listen((req) async {
        lastIfRange = req.headers.value(HttpHeaders.ifRangeHeader);
        final rangeHdr = req.headers.value(HttpHeaders.rangeHeader);
        req.response.headers.set(HttpHeaders.etagHeader, etag);
        if (req.uri.path == '/downgrade') {
          req.response.statusCode = HttpStatus.found;
          req.response.headers
              .set(HttpHeaders.locationHeader, 'http://example.com/evil.gguf');
          await req.response.close();
          return;
        }
        if (rangeHdr != null && rangeHdr.startsWith('bytes=')) {
          final start = int.parse(rangeHdr.substring(6).split('-').first);
          if (req.uri.path == '/bad-range') {
            req.response.statusCode = HttpStatus.partialContent;
            req.response.headers.set(
              HttpHeaders.contentRangeHeader,
              'bytes 0-${payload.length - 1}/${payload.length}',
            );
            req.response.add(payload);
            await req.response.close();
            return;
          }
          if (start == payload.length) {
            req.response.statusCode = HttpStatus.requestedRangeNotSatisfiable;
            req.response.headers.set(
              HttpHeaders.contentRangeHeader,
              'bytes */${payload.length}',
            );
            await req.response.close();
            return;
          }
          if (lastIfRange == etag) {
            req.response.statusCode = HttpStatus.partialContent;
            req.response.headers.set(
              HttpHeaders.contentRangeHeader,
              'bytes $start-${payload.length - 1}/${payload.length}',
            );
            req.response.add(payload.sublist(start));
            await req.response.close();
            return;
          }
        }
        req.response.statusCode = HttpStatus.ok;
        req.response.headers.contentLength = payload.length;
        req.response.add(payload);
        await req.response.close();
      });

      final base = 'http://127.0.0.1:${server.port}';
      final dl = ModelDownloader();

      // 1) Normal resume with matching ETag and valid SHA-256.
      final dest1 = File('${tmp.path}/m1.gguf');
      await File('${dest1.path}.part').writeAsBytes(payload.sublist(0, 6));
      await File('${dest1.path}.part.meta').writeAsString(
        jsonEncode({'url': '$base/model.gguf', 'etag': '"v1"'}),
      );
      await dl.downloadResumable(
        uri: Uri.parse('$base/model.gguf'),
        destination: dest1,
        onProgress: (_, _) {},
        expectedSha256: 'a' * 64,
        sha256Hasher: (_) async => 'a' * 64,
        allowLoopbackHttpForTesting: true,
      );
      expect(lastIfRange, '"v1"');
      expect(await dest1.readAsBytes(), payload);
      expect(await File('${dest1.path}.part.meta').exists(), isFalse);

      // 2) Mismatched ETag triggers clean restart from byte 0.
      etag = '"v2"';
      final dest2 = File('${tmp.path}/m2.gguf');
      await File('${dest2.path}.part').writeAsBytes(utf8.encode('XXXXXX'));
      await File('${dest2.path}.part.meta').writeAsString(
        jsonEncode({'url': '$base/model.gguf', 'etag': '"v1"'}),
      );
      await dl.downloadResumable(
        uri: Uri.parse('$base/model.gguf'),
        destination: dest2,
        onProgress: (_, _) {},
        allowLoopbackHttpForTesting: true,
      );
      expect(await dest2.readAsBytes(), payload);

      // 3) SHA-256 mismatch rejects and deletes partial file.
      final dest3 = File('${tmp.path}/m3.gguf');
      await expectLater(
        dl.downloadResumable(
          uri: Uri.parse('$base/model.gguf'),
          destination: dest3,
          onProgress: (_, _) {},
          expectedSha256: 'b' * 64,
          sha256Hasher: (_) async => 'a' * 64,
          allowLoopbackHttpForTesting: true,
        ),
        throwsFormatException,
      );
      expect(await dest3.exists(), isFalse);
      expect(await File('${dest3.path}.part').exists(), isFalse);

      // 4) Non-loopback HTTP redirect rejected.
      final dest4 = File('${tmp.path}/m4.gguf');
      await expectLater(
        dl.downloadResumable(
          uri: Uri.parse('$base/downgrade'),
          destination: dest4,
          onProgress: (_, _) {},
          allowLoopbackHttpForTesting: true,
        ),
        throwsArgumentError,
      );
    });
  });

  group('Streaming DocumentIntelligence & isolate parser', () {
    test('streams multi-line CSV and text files with exact O(1) stats',
        () async {
      final tmp = await Directory.systemTemp.createTemp('liltorch_stream_');
      addTearDown(() => tmp.delete(recursive: true));

      final csvFile = File('${tmp.path}/sales.csv');
      await csvFile.writeAsString(
        'Name,Value\n"Line1\nLine2",10.0\nBeta,20.5\nGamma,9.5\n',
      );
      final csvDoc = await DocumentIntelligence.parseFileOffUiThread(
        id: 'c1',
        name: 'sales.csv',
        extension: 'csv',
        path: csvFile.path,
      );
      final stats = csvDoc.summaries.single.columnSummaries['Value']!;
      expect(stats.count, 3);
      expect(stats.sum, closeTo(40.0, 1e-6));
      expect(stats.min, closeTo(9.5, 1e-6));
      expect(stats.max, closeTo(20.5, 1e-6));

      final txtFile = File('${tmp.path}/notes.md');
      await txtFile.writeAsString('# Intro\nStreaming parse works offline.\n');
      final txtDoc = await DocumentIntelligence.parseFileOffUiThread(
        id: 't1',
        name: 'notes.md',
        extension: 'md',
        path: txtFile.path,
      );
      expect(txtDoc.chunks.single.reference, contains('Intro'));

      // Enforces bounded file size limit.
      await expectLater(
        DocumentIntelligence.indexPlainTextFileStream(
          id: 'big',
          name: 'big.txt',
          format: 'TXT',
          path: txtFile.path,
          maxFileBytes: 4,
        ),
        throwsFormatException,
      );
    });
  });

  group('Adaptive RuntimePolicy & AppController reuse', () {
    test('caps context on low-RAM devices and allows charging low-battery', () {
      const settings = AppSettings(
        profile: PerformanceProfile.balanced,
        contextLength: 2048,
        maxTokens: 512,
      );
      final lowRam = RuntimePolicy.planExecution(
        settings: settings,
        capabilities: {
          'platform': 'android',
          'cpuCores': 8,
          'totalRamBytes': 4 * 1024 * 1024 * 1024,
        },
        telemetry: {'thermalCode': 0, 'batteryPercent': 80},
      );
      expect(lowRam.contextLength, 1024);
      expect(lowRam.maxTokens, 256);

      final charging = RuntimePolicy.planExecution(
        settings: settings,
        capabilities: {'platform': 'android', 'cpuCores': 8},
        telemetry: {'thermalCode': 0, 'batteryPercent': 10, 'isCharging': true},
      );
      expect(charging.threads, 4);

      final simEff = RuntimePolicy.planExecution(
        settings: const AppSettings(
          profile: PerformanceProfile.efficiency,
          requestMetalOnIos: true,
        ),
        capabilities: {
          'platform': 'ios',
          'cpuCores': 6,
          'metalSupported': true,
          'isSimulator': true,
        },
        telemetry: {'thermalCode': 0},
      );
      expect(simEff.requestMetal, isFalse);
    });

    test('reuses loaded model, skips duplicate configure, and keeps KV on clean turns',
        () async {
      final rt = _FakeRuntime();
      final c = AppController(runtime: rt);
      addTearDown(c.dispose);
      await c.initialize();

      const m = ModelRecord(
        id: 'm1',
        name: 'test.gguf',
        path: '/tmp/test.gguf',
        sizeBytes: 100 * 1024 * 1024,
        importedAtMs: 1,
      );
      await c.loadModel(m);
      expect(rt.loadCount, 1);
      expect(rt.configureCount, 1);

      // Re-loading identical model + flags must NOT call native load again.
      await c.loadModel(m);
      expect(rt.loadCount, 1);
      expect(rt.configureCount, 1);

      // Clean turn must NOT wipe KV cache via reset() or re-send configure().
      await c.sendMessage('Hello');
      expect(rt.configureCount, 1);
      expect(rt.resetCount, 0);
      expect(c.lastStats.kvReusedTokens, 10);
      expect(c.lastStats.ctxReused, isTrue);

      // Failed turn MUST reset KV cache safely.
      rt.failNext = true;
      await c.sendMessage('Trigger error');
      expect(rt.resetCount, 1);
    });
  });
}
