import 'dart:convert';
import 'dart:math' as math;
import 'package:liltorch_native/liltorch_native.dart';

class BenchmarkMatrixConfig {
  const BenchmarkMatrixConfig({
    this.contextDepths = const [128, 512, 1024, 2048],
    this.maxTokenLimits = const [64, 128, 256],
    this.threadCounts = const [1, 2, 4, 8],
    this.warmupRuns = 1,
    this.measuredRuns = 3,
    this.temperature = 0.0,
    this.topP = 1.0,
    this.requestMetal = false,
    this.prompt =
        'Explain how RAM and storage differ in four short sentences.',
    this.systemPrompt =
        'You are LilTorch, a concise offline assistant. Answer directly.',
  });

  final List<int> contextDepths;
  final List<int> maxTokenLimits;
  final List<int> threadCounts;
  final int warmupRuns;
  final int measuredRuns;
  final double temperature;
  final double topP;
  final bool requestMetal;
  final String prompt;
  final String systemPrompt;
}

class BenchmarkSample {
  const BenchmarkSample({
    required this.contextLength,
    required this.maxTokens,
    required this.threads,
    required this.repetition,
    required this.isWarmup,
    required this.backendUsed,
    required this.loadMs,
    required this.ttftMs,
    required this.prefillMs,
    required this.decodeMs,
    required this.totalLatencyMs,
    required this.promptTokens,
    required this.generatedTokens,
    required this.availableRamBytesBefore,
    required this.availableRamBytesAfter,
    this.error,
  });

  final int contextLength;
  final int maxTokens;
  final int threads;
  final int repetition;
  final bool isWarmup;
  final String backendUsed;
  final int loadMs;
  final int ttftMs;
  final int prefillMs;
  final int decodeMs;
  final int totalLatencyMs;
  final int promptTokens;
  final int generatedTokens;
  final int availableRamBytesBefore;
  final int availableRamBytesAfter;
  final String? error;

  double get prefillTokPerSec =>
      prefillMs > 0 ? promptTokens / (prefillMs / 1000.0) : 0.0;

  double get decodeTokPerSec =>
      decodeMs > 0 ? generatedTokens / (decodeMs / 1000.0) : 0.0;

  Map<String, dynamic> toJson() => {
        'contextLength': contextLength,
        'maxTokens': maxTokens,
        'threads': threads,
        'repetition': repetition,
        'isWarmup': isWarmup,
        'backendUsed': backendUsed,
        'loadMs': loadMs,
        'ttftMs': ttftMs,
        'prefillMs': prefillMs,
        'decodeMs': decodeMs,
        'totalLatencyMs': totalLatencyMs,
        'promptTokens': promptTokens,
        'generatedTokens': generatedTokens,
        'prefillTokPerSec': prefillTokPerSec,
        'decodeTokPerSec': decodeTokPerSec,
        'availableRamBytesBefore': availableRamBytesBefore,
        'availableRamBytesAfter': availableRamBytesAfter,
        'error': error,
      };

  static String csvHeader() =>
      'contextLength,maxTokens,threads,repetition,isWarmup,backendUsed,'
      'loadMs,ttftMs,prefillMs,decodeMs,totalLatencyMs,promptTokens,'
      'generatedTokens,prefillTokPerSec,decodeTokPerSec,'
      'availableRamBytesBefore,availableRamBytesAfter,error';

  String toCsvRow() => [
        contextLength,
        maxTokens,
        threads,
        repetition,
        isWarmup,
        '"${backendUsed.replaceAll('"', '""')}"',
        loadMs,
        ttftMs,
        prefillMs,
        decodeMs,
        totalLatencyMs,
        promptTokens,
        generatedTokens,
        prefillTokPerSec.toStringAsFixed(3),
        decodeTokPerSec.toStringAsFixed(3),
        availableRamBytesBefore,
        availableRamBytesAfter,
        '"${(error ?? '').replaceAll('"', '""')}"',
      ].join(',');
}

class MetricSummary {
  const MetricSummary({
    required this.count,
    required this.min,
    required this.median,
    required this.max,
    required this.mean,
    required this.stdDev,
  });

  final int count;
  final double min;
  final double median;
  final double max;
  final double mean;
  final double stdDev;

  double get spread => max - min;

  static MetricSummary compute(List<double> values) {
    if (values.isEmpty) {
      return const MetricSummary(
        count: 0,
        min: 0,
        median: 0,
        max: 0,
        mean: 0,
        stdDev: 0,
      );
    }
    final sorted = List<double>.from(values)..sort();
    final n = sorted.length;
    final median = n.isOdd
        ? sorted[n ~/ 2]
        : (sorted[(n ~/ 2) - 1] + sorted[n ~/ 2]) / 2.0;
    final mean = sorted.reduce((a, b) => a + b) / n;
    final variance = n > 1
        ? sorted
                .map((v) => (v - mean) * (v - mean))
                .reduce((a, b) => a + b) /
            n
        : 0.0;
    return MetricSummary(
      count: n,
      min: sorted.first,
      median: median,
      max: sorted.last,
      mean: mean,
      stdDev: math.sqrt(variance),
    );
  }

  Map<String, dynamic> toJson() => {
        'count': count,
        'min': min,
        'median': median,
        'max': max,
        'mean': mean,
        'stdDev': stdDev,
        'spread': spread,
      };
}

class BenchmarkGroupSummary {
  const BenchmarkGroupSummary({
    required this.contextLength,
    required this.maxTokens,
    required this.threads,
    required this.backendUsed,
    required this.ttftMs,
    required this.prefillTokPerSec,
    required this.decodeTokPerSec,
    required this.totalLatencyMs,
    required this.errorCount,
  });

  final int contextLength;
  final int maxTokens;
  final int threads;
  final String backendUsed;
  final MetricSummary ttftMs;
  final MetricSummary prefillTokPerSec;
  final MetricSummary decodeTokPerSec;
  final MetricSummary totalLatencyMs;
  final int errorCount;

  Map<String, dynamic> toJson() => {
        'contextLength': contextLength,
        'maxTokens': maxTokens,
        'threads': threads,
        'backendUsed': backendUsed,
        'ttftMs': ttftMs.toJson(),
        'prefillTokPerSec': prefillTokPerSec.toJson(),
        'decodeTokPerSec': decodeTokPerSec.toJson(),
        'totalLatencyMs': totalLatencyMs.toJson(),
        'errorCount': errorCount,
      };
}

class BenchmarkReport {
  const BenchmarkReport({
    required this.recordedAtIso,
    required this.modelPath,
    required this.modelSha256,
    required this.runtimeRevision,
    required this.environment,
    required this.loadMs,
    required this.cancelLatencyMs,
    this.kvColdPrefillMs,
    this.kvWarmPrefillMs,
    this.kvWarmReusedTokens,
    this.ctxReusedOnWarm,
    required this.samples,
    required this.summaries,
    required this.notes,
  });

  final String recordedAtIso;
  final String modelPath;
  final String modelSha256;
  final String runtimeRevision;
  final Map<String, dynamic> environment;
  final int loadMs;
  final int? cancelLatencyMs;
  final int? kvColdPrefillMs;
  final int? kvWarmPrefillMs;
  final int? kvWarmReusedTokens;
  final bool? ctxReusedOnWarm;
  final List<BenchmarkSample> samples;
  final List<BenchmarkGroupSummary> summaries;
  final List<String> notes;

  String toJsonString() => const JsonEncoder.withIndent('  ').convert({
        'recordedAtIso': recordedAtIso,
        'modelPath': modelPath,
        'modelSha256': modelSha256,
        'runtimeRevision': runtimeRevision,
        'environment': environment,
        'loadMs': loadMs,
        'cancelLatencyMs': cancelLatencyMs,
        'kvReuseProbe': {
          'coldPrefillMs': kvColdPrefillMs,
          'warmPrefillMs': kvWarmPrefillMs,
          'warmReusedTokens': kvWarmReusedTokens,
          'ctxReusedOnWarm': ctxReusedOnWarm,
        },
        'notes': notes,
        'summaries': summaries.map((s) => s.toJson()).toList(),
        'samples': samples.map((s) => s.toJson()).toList(),
      });

  String toCsvString() {
    final buf = StringBuffer()..writeln(BenchmarkSample.csvHeader());
    for (final s in samples) {
      buf.writeln(s.toCsvRow());
    }
    return buf.toString();
  }

  String toMarkdownString() {
    final buf = StringBuffer()
      ..writeln('# LilTorch Virtual-Device Benchmark Report')
      ..writeln()
      ..writeln('- **Recorded:** `$recordedAtIso`')
      ..writeln('- **Runtime Revision:** `$runtimeRevision`')
      ..writeln('- **Model SHA-256:** `$modelSha256`')
      ..writeln('- **Model Load Time:** `${loadMs} ms`')
      ..writeln(
        '- **Cancellation Latency:** '
        '${cancelLatencyMs != null ? "`$cancelLatencyMs ms`" : "Not measured"}',
      )
      ..writeln(
        '- **KV-Cache Reuse Probe (cold → warm):** '
        '${kvColdPrefillMs != null && kvWarmPrefillMs != null ? "`${kvColdPrefillMs} ms → ${kvWarmPrefillMs} ms` (`${kvWarmReusedTokens ?? 0}` tokens reused, ctxReused=`${ctxReusedOnWarm ?? false}`)" : "Not measured"}',
      )
      ..writeln('- **Platform:** `${environment['platform'] ?? "unknown"}`')
      ..writeln('- **OS:** `${environment['osVersion'] ?? "unknown"}`')
      ..writeln('- **Device / Model:** `${environment['model'] ?? "unknown"}`')
      ..writeln(
        '- **Simulator Execution:** `${environment['isSimulator'] == true}`',
      )
      ..writeln();

    if (notes.isNotEmpty) {
      buf.writeln('## Notes & Caveats');
      for (final n in notes) {
        buf.writeln('- $n');
      }
      buf.writeln();
    }

    buf
      ..writeln('## Aggregated Measurements (Warm-up Excluded)')
      ..writeln()
      ..writeln(
        '| Ctx | Max Tok | Threads | Backend | TTFT ms (med / min-max / sd) | '
        'Prefill tok/s (med) | Decode tok/s (med / min-max / sd) | Latency ms (med) | Errors |',
      )
      ..writeln('|---:|---:|---:|---|---:|---:|---:|---:|---:|');

    for (final g in summaries) {
      buf.writeln(
        '| ${g.contextLength} | ${g.maxTokens} | ${g.threads} | ${g.backendUsed} | '
        '${g.ttftMs.median.toStringAsFixed(0)} / '
        '${g.ttftMs.min.toStringAsFixed(0)}-${g.ttftMs.max.toStringAsFixed(0)} / '
        '${g.ttftMs.stdDev.toStringAsFixed(1)} | '
        '${g.prefillTokPerSec.median.toStringAsFixed(2)} | '
        '${g.decodeTokPerSec.median.toStringAsFixed(2)} / '
        '${g.decodeTokPerSec.min.toStringAsFixed(2)}-${g.decodeTokPerSec.max.toStringAsFixed(2)} / '
        '${g.decodeTokPerSec.stdDev.toStringAsFixed(2)} | '
        '${g.totalLatencyMs.median.toStringAsFixed(0)} | '
        '${g.errorCount} |',
      );
    }
    return buf.toString();
  }
}

class BenchmarkRunner {
  BenchmarkRunner({required this.runtime});

  final LocalRuntime runtime;

  /// Runs real native inference across the configured matrix (never mocked).
  Future<BenchmarkReport> runMatrix({
    required String modelPath,
    required BenchmarkMatrixConfig config,
    String runtimeRevision = 'b13630/feee865ca632e12074ea7bf8b40f4ea4b4de5499',
  }) async {
    final caps = await runtime.getCapabilities();
    final sha256 = await runtime.sha256File(modelPath);
    final hostCores = (caps['cpuCores'] as num?)?.toInt() ?? 4;
    final threadSet =
        config.threadCounts.where((t) => t >= 1 && t <= hostCores).toList();
    if (threadSet.isEmpty) threadSet.add(1);

    final notes = <String>[
      if (caps['isSimulator'] == true)
        'Virtual-device execution on simulator: metrics do NOT represent physical iPhone, Snapdragon, MediaTek, or Neural Engine performance.',
      if (config.requestMetal && caps['isSimulator'] == true)
        'Metal request on simulator runs host-backed.',
    ];

    final backendUsed = await runtime.load(
      modelPath,
      metal: config.requestMetal,
      useMmap: true,
    );
    final loadStats = await runtime.getStats();
    final samples = <BenchmarkSample>[];
    final summaries = <BenchmarkGroupSummary>[];

    try {
      for (final ctx in config.contextDepths) {
        for (final maxTok in config.maxTokenLimits) {
          if (maxTok + 48 >= ctx) continue;
          for (final threads in threadSet) {
            await runtime.configure(
              contextLength: ctx,
              threads: threads,
              temperature: config.temperature,
              topP: config.topP,
            );
            final measured = <BenchmarkSample>[];
            final totalRuns = config.warmupRuns + config.measuredRuns;
            for (var i = 0; i < totalRuns; i++) {
              final isWarmup = i < config.warmupRuns;
              final sample = await _runSingle(
                contextLength: ctx,
                maxTokens: maxTok,
                threads: threads,
                repetition: isWarmup ? i + 1 : (i - config.warmupRuns + 1),
                isWarmup: isWarmup,
                backendUsed: backendUsed,
                systemPrompt: config.systemPrompt,
                prompt: config.prompt,
              );
              samples.add(sample);
              if (!isWarmup) measured.add(sample);
            }
            final ok = measured.where((s) => s.error == null).toList();
            summaries.add(
              BenchmarkGroupSummary(
                contextLength: ctx,
                maxTokens: maxTok,
                threads: threads,
                backendUsed: backendUsed,
                ttftMs: MetricSummary.compute(
                  ok.map((s) => s.ttftMs.toDouble()).toList(),
                ),
                prefillTokPerSec: MetricSummary.compute(
                  ok.map((s) => s.prefillTokPerSec).toList(),
                ),
                decodeTokPerSec: MetricSummary.compute(
                  ok.map((s) => s.decodeTokPerSec).toList(),
                ),
                totalLatencyMs: MetricSummary.compute(
                  ok.map((s) => s.totalLatencyMs.toDouble()).toList(),
                ),
                errorCount: measured.length - ok.length,
              ),
            );
          }
        }
      }

      // Measure real cancellation latency during token decoding.
      int? cancelLatencyMs;
      await runtime.configure(
        contextLength: 512,
        threads: threadSet.first,
        temperature: 0.0,
        topP: 1.0,
      );
      await runtime.begin([
        {'role': 'system', 'content': config.systemPrompt},
        {
          'role': 'user',
          'content': 'Write a detailed numbered list of 50 engineering tips.'
        },
      ], 128);
      final first = await runtime.next();
      if (first != null) {
        final csw = Stopwatch()..start();
        await runtime.cancel();
        final after = await runtime.next();
        csw.stop();
        if (after == null) {
          cancelLatencyMs = csw.elapsedMilliseconds;
        }
      }
      await runtime.reset();

      // Measure real cold-vs-warm multi-turn KV-cache prefix reuse.
      int? kvColdPrefillMs;
      int? kvWarmPrefillMs;
      int? kvWarmReusedTokens;
      bool? ctxReusedOnWarm;
      await runtime.reset();
      final sharedSystem =
          '${config.systemPrompt} Reference context: ${List.filled(18, 'offline privacy on device').join(' ')}.';
      await runtime.begin([
        {'role': 'system', 'content': sharedSystem},
        {'role': 'user', 'content': 'Summarize this in one short sentence.'},
      ], 16);
      final coldBytes = <int>[];
      while (true) {
        final chunk = await runtime.next();
        if (chunk == null) break;
        coldBytes.addAll(chunk);
      }
      final coldStats = await runtime.getStats();
      kvColdPrefillMs = coldStats.prefillMs;

      await runtime.begin([
        {'role': 'system', 'content': sharedSystem},
        {'role': 'user', 'content': 'Summarize this in one short sentence.'},
        {
          'role': 'assistant',
          'content': utf8.decode(coldBytes, allowMalformed: true).trim(),
        },
        {'role': 'user', 'content': 'Repeat your answer in five words.'},
      ], 16);
      while (await runtime.next() != null) {}
      final warmStats = await runtime.getStats();
      kvWarmPrefillMs = warmStats.prefillMs;
      kvWarmReusedTokens = warmStats.kvReusedTokens;
      ctxReusedOnWarm = warmStats.ctxReused;
      await runtime.reset();

      return BenchmarkReport(
        recordedAtIso: DateTime.now().toUtc().toIso8601String(),
        modelPath: modelPath,
        modelSha256: sha256,
        runtimeRevision: runtimeRevision,
        environment: caps,
        loadMs: loadStats.loadMs,
        cancelLatencyMs: cancelLatencyMs,
        kvColdPrefillMs: kvColdPrefillMs,
        kvWarmPrefillMs: kvWarmPrefillMs,
        kvWarmReusedTokens: kvWarmReusedTokens,
        ctxReusedOnWarm: ctxReusedOnWarm,
        samples: samples,
        summaries: summaries,
        notes: notes,
      );
    } finally {
      await runtime.unload();
    }
  }

  Future<BenchmarkSample> _runSingle({
    required int contextLength,
    required int maxTokens,
    required int threads,
    required int repetition,
    required bool isWarmup,
    required String backendUsed,
    required String systemPrompt,
    required String prompt,
  }) async {
    final beforeTel = await runtime.getTelemetry();
    final ramBefore = (beforeTel['availableRamBytes'] as num?)?.toInt() ?? 0;
    final sw = Stopwatch()..start();
    var ttftMs = 0;
    String? err;
    NativeRuntimeStats stats = const NativeRuntimeStats();
    try {
      await runtime.begin([
        {'role': 'system', 'content': systemPrompt},
        {'role': 'user', 'content': prompt},
      ], maxTokens);
      while (true) {
        final chunk = await runtime.next();
        if (chunk == null) break;
        if (ttftMs == 0) ttftMs = sw.elapsedMilliseconds;
      }
      stats = await runtime.getStats();
    } catch (e) {
      err = e.toString();
    } finally {
      sw.stop();
      await runtime.reset();
    }
    final afterTel = await runtime.getTelemetry();
    final ramAfter = (afterTel['availableRamBytes'] as num?)?.toInt() ?? 0;

    return BenchmarkSample(
      contextLength: contextLength,
      maxTokens: maxTokens,
      threads: threads,
      repetition: repetition,
      isWarmup: isWarmup,
      backendUsed: backendUsed,
      loadMs: stats.loadMs,
      ttftMs: ttftMs,
      prefillMs: stats.prefillMs,
      decodeMs: stats.decodeMs,
      totalLatencyMs: sw.elapsedMilliseconds,
      promptTokens: stats.promptTokens,
      generatedTokens: stats.generatedTokens,
      availableRamBytesBefore: ramBefore,
      availableRamBytesAfter: ramAfter,
      error: err,
    );
  }
}
