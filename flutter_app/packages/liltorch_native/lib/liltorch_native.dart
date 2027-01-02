import 'package:flutter/services.dart';

class PickedFileInfo {
  const PickedFileInfo({
    required this.path,
    required this.name,
    required this.sizeBytes,
    required this.extension,
  });

  final String path;
  final String name;
  final int sizeBytes;
  final String extension;

  factory PickedFileInfo.fromMap(Map<dynamic, dynamic> m) => PickedFileInfo(
        path: m['path'] as String? ?? '',
        name: m['name'] as String? ?? 'file',
        sizeBytes: (m['sizeBytes'] as num?)?.toInt() ?? 0,
        extension: (m['extension'] as String? ?? '').toLowerCase(),
      );
}

class NativeRuntimeStats {
  const NativeRuntimeStats({
    this.loadMs = 0,
    this.prefillMs = 0,
    this.decodeMs = 0,
    this.promptTokens = 0,
    this.generatedTokens = 0,
    this.contextUsed = 0,
    this.contextLimit = 1024,
    this.modelLayers = 0,
    this.modelSizeBytes = 0,
    this.gpuLayersRequested = 0,
    this.gpuOffloadSupported = false,
    this.kvReusedTokens = 0,
    this.ctxReused = false,
  });

  final int loadMs;
  final int prefillMs;
  final int decodeMs;
  final int promptTokens;
  final int generatedTokens;
  final int contextUsed;
  final int contextLimit;
  final int modelLayers;
  final int modelSizeBytes;
  final int gpuLayersRequested;
  final bool gpuOffloadSupported;
  final int kvReusedTokens;
  final bool ctxReused;

  double get prefillTokPerSec =>
      prefillMs > 0 ? promptTokens / (prefillMs / 1000.0) : 0.0;

  double get decodeTokPerSec =>
      decodeMs > 0 ? generatedTokens / (decodeMs / 1000.0) : 0.0;

  factory NativeRuntimeStats.fromMap(Map<dynamic, dynamic> m) =>
      NativeRuntimeStats(
        loadMs: (m['loadMs'] as num?)?.toInt() ?? 0,
        prefillMs: (m['prefillMs'] as num?)?.toInt() ?? 0,
        decodeMs: (m['decodeMs'] as num?)?.toInt() ?? 0,
        promptTokens: (m['promptTokens'] as num?)?.toInt() ?? 0,
        generatedTokens: (m['generatedTokens'] as num?)?.toInt() ?? 0,
        contextUsed: (m['contextUsed'] as num?)?.toInt() ?? 0,
        contextLimit: (m['contextLimit'] as num?)?.toInt() ?? 1024,
        modelLayers: (m['modelLayers'] as num?)?.toInt() ?? 0,
        modelSizeBytes: (m['modelSizeBytes'] as num?)?.toInt() ?? 0,
        gpuLayersRequested: (m['gpuLayersRequested'] as num?)?.toInt() ?? 0,
        gpuOffloadSupported: m['gpuOffloadSupported'] as bool? ?? false,
        kvReusedTokens: (m['kvReusedTokens'] as num?)?.toInt() ?? 0,
        ctxReused: m['ctxReused'] as bool? ?? false,
      );
}

class PdfPageText {
  const PdfPageText({
    required this.page,
    required this.text,
    required this.isScanned,
  });

  final int page;
  final String text;
  final bool isScanned;
}

class PdfExtractionResult {
  const PdfExtractionResult({
    required this.supported,
    required this.pages,
    this.error = '',
  });

  final bool supported;
  final List<PdfPageText> pages;
  final String error;
}

class OcrResult {
  const OcrResult({
    required this.available,
    required this.isOcrBased,
    required this.text,
    required this.blocks,
    required this.note,
  });

  final bool available;
  final bool isOcrBased;
  final String text;
  final int blocks;
  final String note;
}

abstract interface class LocalRuntime {
  Future<String> load(
    String path, {
    required bool metal,
    bool useMmap = true,
  });
  Future<void> configure({
    int contextLength = 1024,
    int threads = 2,
    double temperature = 0.2,
    double topP = 0.9,
  });
  Future<void> begin(List<Map<String, String>> messages, int maxTokens);
  Future<Uint8List?> next();
  Future<void> cancel();
  Future<NativeRuntimeStats> getStats();
  Future<void> reset();
  Future<void> trimMemory();
  Future<void> unload();
  Future<Map<String, dynamic>> getCapabilities();
  Future<Map<String, dynamic>> getTelemetry();
  Future<Map<String, String>> getDirectories();
  Future<List<PickedFileInfo>> pickFiles({
    List<String> allowedExtensions = const [],
    bool allowMultiple = false,
    int maxFileSizeMb = 4096,
  });
  Future<List<PickedFileInfo>> pickImages({bool allowMultiple = false});
  Future<PdfExtractionResult> extractPdfText(String path);
  Future<OcrResult> recognizeImageText(String path);
  Future<String> sha256File(String path);
}

class NativeRuntime implements LocalRuntime {
  static const _channel = MethodChannel('dev.liltorch/runtime.v1');

  @override
  Future<String> load(
    String path, {
    required bool metal,
    bool useMmap = true,
  }) async =>
      (await _channel.invokeMethod<String>('load', {
        'path': path,
        'metal': metal,
        'gpuLayers': metal ? 99 : 0,
        'useMmap': useMmap,
      })) ??
      (throw StateError('Native runtime returned no backend'));

  @override
  Future<void> configure({
    int contextLength = 1024,
    int threads = 2,
    double temperature = 0.2,
    double topP = 0.9,
  }) =>
      _channel.invokeMethod<void>('configure', {
        'contextLength': contextLength,
        'threads': threads,
        'temperature': temperature,
        'topP': topP,
      });

  @override
  Future<void> begin(List<Map<String, String>> messages, int maxTokens) =>
      _channel.invokeMethod<void>('begin', {
        'messages': messages,
        'maxTokens': maxTokens,
      });

  @override
  Future<Uint8List?> next() => _channel.invokeMethod<Uint8List>('next');

  @override
  Future<void> cancel() => _channel.invokeMethod<void>('cancel');

  @override
  Future<NativeRuntimeStats> getStats() async {
    final map = await _channel.invokeMethod<Map<dynamic, dynamic>>('getStats');
    return map == null
        ? const NativeRuntimeStats()
        : NativeRuntimeStats.fromMap(map);
  }

  @override
  Future<void> reset() => _channel.invokeMethod<void>('reset');

  @override
  Future<void> trimMemory() => _channel.invokeMethod<void>('trimMemory');

  @override
  Future<void> unload() => _channel.invokeMethod<void>('unload');

  @override
  Future<Map<String, dynamic>> getCapabilities() async {
    final map =
        await _channel.invokeMethod<Map<dynamic, dynamic>>('getCapabilities');
    return map?.map((k, v) => MapEntry(k.toString(), v)) ??
        <String, dynamic>{};
  }

  @override
  Future<Map<String, dynamic>> getTelemetry() async {
    final map =
        await _channel.invokeMethod<Map<dynamic, dynamic>>('getTelemetry');
    return map?.map((k, v) => MapEntry(k.toString(), v)) ??
        <String, dynamic>{};
  }

  @override
  Future<Map<String, String>> getDirectories() async {
    final map =
        await _channel.invokeMethod<Map<dynamic, dynamic>>('getDirectories');
    return map?.map((k, v) => MapEntry(k.toString(), v.toString())) ??
        <String, String>{};
  }

  @override
  Future<List<PickedFileInfo>> pickFiles({
    List<String> allowedExtensions = const [],
    bool allowMultiple = false,
    int maxFileSizeMb = 4096,
  }) async {
    final list = await _channel.invokeMethod<List<dynamic>>('pickFiles', {
      'allowedExtensions': allowedExtensions,
      'allowMultiple': allowMultiple,
      'maxFileSizeMb': maxFileSizeMb,
    });
    if (list == null) return const [];
    return list
        .whereType<Map<dynamic, dynamic>>()
        .map(PickedFileInfo.fromMap)
        .toList();
  }

  @override
  Future<List<PickedFileInfo>> pickImages({bool allowMultiple = false}) async {
    final list = await _channel.invokeMethod<List<dynamic>>('pickImages', {
      'allowMultiple': allowMultiple,
    });
    if (list == null) return const [];
    return list
        .whereType<Map<dynamic, dynamic>>()
        .map(PickedFileInfo.fromMap)
        .toList();
  }

  @override
  Future<PdfExtractionResult> extractPdfText(String path) async {
    final map = await _channel
        .invokeMethod<Map<dynamic, dynamic>>('extractPdfText', {'path': path});
    if (map == null) {
      return const PdfExtractionResult(
        supported: false,
        pages: [],
        error: 'No response from native PDF extractor.',
      );
    }
    final rawPages = map['pages'] as List<dynamic>? ?? const [];
    final pages = rawPages
        .whereType<Map<dynamic, dynamic>>()
        .map(
          (p) => PdfPageText(
            page: (p['page'] as num?)?.toInt() ?? 0,
            text: p['text'] as String? ?? '',
            isScanned: p['isScanned'] as bool? ?? false,
          ),
        )
        .toList();
    return PdfExtractionResult(
      supported: map['supported'] as bool? ?? false,
      pages: pages,
      error: map['error'] as String? ?? '',
    );
  }

  @override
  Future<OcrResult> recognizeImageText(String path) async {
    final map = await _channel.invokeMethod<Map<dynamic, dynamic>>(
        'recognizeImageText', {'path': path});
    if (map == null) {
      return const OcrResult(
        available: false,
        isOcrBased: true,
        text: '',
        blocks: 0,
        note: 'No response from native OCR bridge.',
      );
    }
    return OcrResult(
      available: map['available'] as bool? ?? false,
      isOcrBased: map['isOcrBased'] as bool? ?? true,
      text: map['text'] as String? ?? '',
      blocks: (map['blocks'] as num?)?.toInt() ?? 0,
      note: map['note'] as String? ?? '',
    );
  }

  @override
  Future<String> sha256File(String path) async =>
      (await _channel.invokeMethod<String>('sha256File', {'path': path})) ?? '';
}
