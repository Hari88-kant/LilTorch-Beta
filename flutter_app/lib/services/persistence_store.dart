import 'dart:convert';
import 'dart:io';
import '../models/app_models.dart';
import 'document_intelligence.dart';

class PersistenceStore {
  PersistenceStore(this.baseDir);
  final Directory baseDir;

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

  Future<AppSettings> loadSettings() async {
    try {
      if (!await _settingsFile.exists()) return const AppSettings();
      final map = jsonDecode(await _settingsFile.readAsString());
      if (map is Map<String, dynamic>) return AppSettings.fromJson(map);
    } catch (_) {}
    return const AppSettings();
  }

  Future<void> saveSettings(AppSettings settings) =>
      _atomicWrite(_settingsFile, jsonEncode(settings.toJson()));

  Future<List<ConversationRecord>> loadConversations() async {
    try {
      if (!await _conversationsFile.exists()) return [];
      final raw = jsonDecode(await _conversationsFile.readAsString());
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
      _atomicWrite(
        _conversationsFile,
        jsonEncode(list.map((c) => c.toJson()).toList()),
      );

  Future<List<ModelRecord>> loadModels() async {
    try {
      if (!await _modelsFile.exists()) return [];
      final raw = jsonDecode(await _modelsFile.readAsString());
      if (raw is List) {
        return raw
            .whereType<Map<String, dynamic>>()
            .map(ModelRecord.fromJson)
            .toList();
      }
    } catch (_) {}
    return [];
  }

  Future<void> saveModels(List<ModelRecord> list) => _atomicWrite(
        _modelsFile,
        jsonEncode(list.map((m) => m.toJson()).toList()),
      );

  Future<List<IndexedDocument>> loadDocuments() async {
    try {
      if (!await _docsFile.exists()) return [];
      final raw = jsonDecode(await _docsFile.readAsString());
      if (raw is List) {
        return raw
            .whereType<Map<String, dynamic>>()
            .map(IndexedDocument.fromJson)
            .toList();
      }
    } catch (_) {}
    return [];
  }

  Future<void> saveDocuments(List<IndexedDocument> list) => _atomicWrite(
        _docsFile,
        jsonEncode(list.map((d) => d.toJson()).toList()),
      );

  Future<List<BenchmarkEntry>> loadBenchmarks() async {
    try {
      if (!await _benchmarksFile.exists()) return [];
      final raw = jsonDecode(await _benchmarksFile.readAsString());
      if (raw is List) {
        return raw
            .whereType<Map<String, dynamic>>()
            .map(BenchmarkEntry.fromJson)
            .toList();
      }
    } catch (_) {}
    return [];
  }

  Future<void> saveBenchmarks(List<BenchmarkEntry> list) => _atomicWrite(
        _benchmarksFile,
        jsonEncode(list.map((b) => b.toJson()).toList()),
      );

  Future<void> clearChatsAndDocs() async {
    for (final f in [_conversationsFile, _docsFile]) {
      if (await f.exists()) await f.delete();
    }
  }
}
