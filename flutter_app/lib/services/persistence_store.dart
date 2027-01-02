import 'dart:convert';
import 'dart:io';
import 'dart:isolate';
import '../models/app_models.dart';
import 'document_intelligence.dart';

class PersistenceStore {
  PersistenceStore(this.baseDir);
  final Directory baseDir;

  static const int _isolateThresholdBytes = 64 * 1024;

  File get _settingsFile => File('${baseDir.path}/liltorch_settings.json');
  File get _conversationsFile =>
      File('${baseDir.path}/liltorch_conversations.json');
  File get _modelsFile => File('${baseDir.path}/liltorch_models.json');
  File get _docsFile => File('${baseDir.path}/liltorch_docs.json');
  File get _benchmarksFile => File('${baseDir.path}/liltorch_benchmarks.json');

  Future<void> _atomicWrite(File file, String content) async {
    await baseDir.create(recursive: true);
    final tmp = File('${file.path}.tmp');
    await tmp.writeAsString(content, flush: true);
    await tmp.rename(file.path);
  }

  Future<void> _atomicWriteJson(File file, Object payload) async {
    final encoded = payload is List && payload.length > 4
        ? await Isolate.run(() => jsonEncode(payload))
        : jsonEncode(payload);
    await _atomicWrite(file, encoded);
  }

  Future<Object?> _readJson(File file) async {
    if (!await file.exists()) return null;
    final len = await file.length();
    final raw = await file.readAsString();
    if (len > _isolateThresholdBytes) {
      return Isolate.run(() => jsonDecode(raw));
    }
    return jsonDecode(raw);
  }

  Future<AppSettings> loadSettings() async {
    try {
      final map = await _readJson(_settingsFile);
      if (map is Map<String, dynamic>) return AppSettings.fromJson(map);
    } catch (_) {}
    return const AppSettings();
  }

  Future<void> saveSettings(AppSettings settings) =>
      _atomicWrite(_settingsFile, jsonEncode(settings.toJson()));

  Future<List<ConversationRecord>> loadConversations() async {
    try {
      final raw = await _readJson(_conversationsFile);
      if (raw is List) {
        return raw
            .whereType<Map<String, dynamic>>()
            .map(ConversationRecord.fromJson)
            .toList();
      }
    } catch (_) {}
    return [];
  }

  Future<void> saveConversations(List<ConversationRecord> list) =>
      _atomicWriteJson(
        _conversationsFile,
        list.map((c) => c.toJson()).toList(),
      );

  Future<List<ModelRecord>> loadModels() async {
    try {
      final raw = await _readJson(_modelsFile);
      if (raw is List) {
        return raw
            .whereType<Map<String, dynamic>>()
            .map(ModelRecord.fromJson)
            .toList();
      }
    } catch (_) {}
    return [];
  }

  Future<void> saveModels(List<ModelRecord> list) => _atomicWriteJson(
        _modelsFile,
        list.map((m) => m.toJson()).toList(),
      );

  Future<List<IndexedDocument>> loadDocuments() async {
    try {
      final raw = await _readJson(_docsFile);
      if (raw is List) {
        return raw
            .whereType<Map<String, dynamic>>()
            .map(IndexedDocument.fromJson)
            .toList();
      }
    } catch (_) {}
    return [];
  }

  Future<void> saveDocuments(List<IndexedDocument> list) => _atomicWriteJson(
        _docsFile,
        list.map((d) => d.toJson()).toList(),
      );

  Future<List<BenchmarkEntry>> loadBenchmarks() async {
    try {
      final raw = await _readJson(_benchmarksFile);
      if (raw is List) {
        return raw
            .whereType<Map<String, dynamic>>()
            .map(BenchmarkEntry.fromJson)
            .toList();
      }
    } catch (_) {}
    return [];
  }

  Future<void> saveBenchmarks(List<BenchmarkEntry> list) => _atomicWriteJson(
        _benchmarksFile,
        list.map((b) => b.toJson()).toList(),
      );

  Future<void> clearChatsAndDocs() async {
    for (final f in [_conversationsFile, _docsFile]) {
      if (await f.exists()) await f.delete();
    }
  }
}
