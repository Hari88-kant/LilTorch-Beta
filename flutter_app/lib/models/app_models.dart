import 'dart:convert';

enum ThemePreference {
  oledBlack('OLED Black'),
  charcoal('Charcoal'),
  light('Light'),
  system('System');

  const ThemePreference(this.label);
  final String label;
}

enum PerformanceProfile {
  efficiency('Efficiency', 'Conservative threads & power; ideal for sustained offline chat.'),
  balanced('Balanced', 'Default blend of responsiveness, memory budget, and thermals.'),
  performance('Performance', 'Prioritizes throughput while still obeying OS thermal limits.');

  const PerformanceProfile(this.label, this.description);
  final String label;
  final String description;
}

enum MessageRole { system, user, assistant }

class InferenceMetrics {
  const InferenceMetrics({
    this.backendUsed = '',
    this.requestedBackend = '',
    this.loadMs = 0,
    this.ttftMs = 0,
    this.prefillMs = 0,
    this.decodeMs = 0,
    this.promptTokens = 0,
    this.generatedTokens = 0,
    this.usedOcrMode = false,
    this.citations = const [],
  });

  final String backendUsed;
  final String requestedBackend;
  final int loadMs;
  final int ttftMs;
  final int prefillMs;
  final int decodeMs;
  final int promptTokens;
  final int generatedTokens;
  final bool usedOcrMode;
  final List<String> citations;

  double get prefillTokPerSec =>
      prefillMs > 0 ? promptTokens / (prefillMs / 1000.0) : 0.0;

  double get decodeTokPerSec =>
      decodeMs > 0 ? generatedTokens / (decodeMs / 1000.0) : 0.0;

  Map<String, dynamic> toJson() => {
        'backendUsed': backendUsed,
        'requestedBackend': requestedBackend,
        'loadMs': loadMs,
        'ttftMs': ttftMs,
        'prefillMs': prefillMs,
        'decodeMs': decodeMs,
        'promptTokens': promptTokens,
        'generatedTokens': generatedTokens,
        'usedOcrMode': usedOcrMode,
        'citations': citations,
      };

  factory InferenceMetrics.fromJson(Map<String, dynamic> json) =>
      InferenceMetrics(
        backendUsed: json['backendUsed'] as String? ?? '',
        requestedBackend: json['requestedBackend'] as String? ?? '',
        loadMs: (json['loadMs'] as num?)?.toInt() ?? 0,
        ttftMs: (json['ttftMs'] as num?)?.toInt() ?? 0,
        prefillMs: (json['prefillMs'] as num?)?.toInt() ?? 0,
        decodeMs: (json['decodeMs'] as num?)?.toInt() ?? 0,
        promptTokens: (json['promptTokens'] as num?)?.toInt() ?? 0,
        generatedTokens: (json['generatedTokens'] as num?)?.toInt() ?? 0,
        usedOcrMode: json['usedOcrMode'] as bool? ?? false,
        citations: (json['citations'] as List<dynamic>? ?? const [])
            .map((e) => e.toString())
            .toList(),
      );
}

class AttachmentRef {
  const AttachmentRef({
    required this.id,
    required this.name,
    required this.path,
    required this.extension,
    required this.sizeBytes,
    this.isOcrBased = false,
    this.stageLabel = 'Ready',
  });

  final String id;
  final String name;
  final String path;
  final String extension;
  final int sizeBytes;
  final bool isOcrBased;
  final String stageLabel;

  Map<String, dynamic> toJson() => {
        'id': id,
        'name': name,
        'path': path,
        'extension': extension,
        'sizeBytes': sizeBytes,
        'isOcrBased': isOcrBased,
        'stageLabel': stageLabel,
      };

  factory AttachmentRef.fromJson(Map<String, dynamic> json) => AttachmentRef(
        id: json['id'] as String? ?? '',
        name: json['name'] as String? ?? 'file',
        path: json['path'] as String? ?? '',
        extension: json['extension'] as String? ?? '',
        sizeBytes: (json['sizeBytes'] as num?)?.toInt() ?? 0,
        isOcrBased: json['isOcrBased'] as bool? ?? false,
        stageLabel: json['stageLabel'] as String? ?? 'Ready',
      );
}

class ChatMessage {
  const ChatMessage({
    required this.id,
    required this.role,
    required this.content,
    required this.timestampMs,
    this.attachments = const [],
    this.metrics,
    this.isError = false,
  });

  final String id;
  final MessageRole role;
  final String content;
  final int timestampMs;
  final List<AttachmentRef> attachments;
  final InferenceMetrics? metrics;
  final bool isError;

  ChatMessage copyWith({
    String? content,
    InferenceMetrics? metrics,
    bool? isError,
  }) =>
      ChatMessage(
        id: id,
        role: role,
        content: content ?? this.content,
        timestampMs: timestampMs,
        attachments: attachments,
        metrics: metrics ?? this.metrics,
        isError: isError ?? this.isError,
      );

  Map<String, dynamic> toJson() => {
        'id': id,
        'role': role.name,
        'content': content,
        'timestampMs': timestampMs,
        'attachments': attachments.map((a) => a.toJson()).toList(),
        'metrics': metrics?.toJson(),
        'isError': isError,
      };

  factory ChatMessage.fromJson(Map<String, dynamic> json) => ChatMessage(
        id: json['id'] as String? ?? '',
        role: MessageRole.values.firstWhere(
          (r) => r.name == json['role'],
          orElse: () => MessageRole.user,
        ),
        content: json['content'] as String? ?? '',
        timestampMs: (json['timestampMs'] as num?)?.toInt() ?? 0,
        attachments: (json['attachments'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(AttachmentRef.fromJson)
            .toList(),
        metrics: json['metrics'] is Map<String, dynamic>
            ? InferenceMetrics.fromJson(json['metrics'] as Map<String, dynamic>)
            : null,
        isError: json['isError'] as bool? ?? false,
      );
}

class ConversationRecord {
  const ConversationRecord({
    required this.id,
    required this.title,
    required this.updatedAtMs,
    this.messages = const [],
  });

  final String id;
  final String title;
  final int updatedAtMs;
  final List<ChatMessage> messages;

  ConversationRecord copyWith({
    String? title,
    int? updatedAtMs,
    List<ChatMessage>? messages,
  }) =>
      ConversationRecord(
        id: id,
        title: title ?? this.title,
        updatedAtMs: updatedAtMs ?? this.updatedAtMs,
        messages: messages ?? this.messages,
      );

  Map<String, dynamic> toJson() => {
        'id': id,
        'title': title,
        'updatedAtMs': updatedAtMs,
        'messages': messages.map((m) => m.toJson()).toList(),
      };

  factory ConversationRecord.fromJson(Map<String, dynamic> json) =>
      ConversationRecord(
        id: json['id'] as String? ?? '',
        title: json['title'] as String? ?? 'New Chat',
        updatedAtMs: (json['updatedAtMs'] as num?)?.toInt() ?? 0,
        messages: (json['messages'] as List<dynamic>? ?? const [])
            .whereType<Map<String, dynamic>>()
            .map(ChatMessage.fromJson)
            .toList(),
      );

  String exportMarkdown() {
    final buf = StringBuffer('# $title\n\n');
    for (final m in messages) {
      final who = m.role == MessageRole.user ? 'User' : 'LilTorch AI';
      buf.writeln('## $who\n');
      buf.writeln('${m.content}\n');
      final cites = m.metrics?.citations ?? const [];
      if (cites.isNotEmpty) {
        buf.writeln('Sources:');
        for (final c in cites) {
          buf.writeln('- $c');
        }
        buf.writeln();
      }
    }
    return buf.toString();
  }
}

class ModelRecord {
  const ModelRecord({
    required this.id,
    required this.name,
    required this.path,
    required this.sizeBytes,
    this.ggufVersion,
    this.architecture,
    this.sha256,
    this.verificationStatus = 'Unverified',
    this.importedAtMs = 0,
  });

  final String id;
  final String name;
  final String path;
  final int sizeBytes;
  final int? ggufVersion;
  final String? architecture;
  final String? sha256;
  final String verificationStatus;
  final int importedAtMs;

  double get sizeGiB => sizeBytes / 1073741824.0;

  ModelRecord copyWith({
    String? sha256,
    String? verificationStatus,
  }) =>
      ModelRecord(
        id: id,
        name: name,
        path: path,
        sizeBytes: sizeBytes,
        ggufVersion: ggufVersion,
        architecture: architecture,
        sha256: sha256 ?? this.sha256,
        verificationStatus: verificationStatus ?? this.verificationStatus,
        importedAtMs: importedAtMs,
      );

  Map<String, dynamic> toJson() => {
        'id': id,
        'name': name,
        'path': path,
        'sizeBytes': sizeBytes,
        'ggufVersion': ggufVersion,
        'architecture': architecture,
        'sha256': sha256,
        'verificationStatus': verificationStatus,
        'importedAtMs': importedAtMs,
      };

  factory ModelRecord.fromJson(Map<String, dynamic> json) => ModelRecord(
        id: json['id'] as String? ?? '',
        name: json['name'] as String? ?? 'model.gguf',
        path: json['path'] as String? ?? '',
        sizeBytes: (json['sizeBytes'] as num?)?.toInt() ?? 0,
        ggufVersion: (json['ggufVersion'] as num?)?.toInt(),
        architecture: json['architecture'] as String?,
        sha256: json['sha256'] as String?,
        verificationStatus:
            json['verificationStatus'] as String? ?? 'Unverified',
        importedAtMs: (json['importedAtMs'] as num?)?.toInt() ?? 0,
      );
}

class BenchmarkEntry {
  const BenchmarkEntry({
    required this.id,
    required this.label,
    required this.backend,
    required this.decodeTokPerSec,
    this.prefillTokPerSec = 0,
    this.ttftMs = 0,
    this.loadMs = 0,
    this.isReferenceTermux = false,
    this.notes = '',
    this.recordedAtMs = 0,
  });

  final String id;
  final String label;
  final String backend;
  final double decodeTokPerSec;
  final double prefillTokPerSec;
  final int ttftMs;
  final int loadMs;
  final bool isReferenceTermux;
  final String notes;
  final int recordedAtMs;

  Map<String, dynamic> toJson() => {
        'id': id,
        'label': label,
        'backend': backend,
        'decodeTokPerSec': decodeTokPerSec,
        'prefillTokPerSec': prefillTokPerSec,
        'ttftMs': ttftMs,
        'loadMs': loadMs,
        'isReferenceTermux': isReferenceTermux,
        'notes': notes,
        'recordedAtMs': recordedAtMs,
      };

  factory BenchmarkEntry.fromJson(Map<String, dynamic> json) => BenchmarkEntry(
        id: json['id'] as String? ?? '',
        label: json['label'] as String? ?? '',
        backend: json['backend'] as String? ?? '',
        decodeTokPerSec: (json['decodeTokPerSec'] as num?)?.toDouble() ?? 0.0,
        prefillTokPerSec: (json['prefillTokPerSec'] as num?)?.toDouble() ?? 0.0,
        ttftMs: (json['ttftMs'] as num?)?.toInt() ?? 0,
        loadMs: (json['loadMs'] as num?)?.toInt() ?? 0,
        isReferenceTermux: json['isReferenceTermux'] as bool? ?? false,
        notes: json['notes'] as String? ?? '',
        recordedAtMs: (json['recordedAtMs'] as num?)?.toInt() ?? 0,
      );
}

class AppSettings {
  const AppSettings({
    this.themePreference = ThemePreference.oledBlack,
    this.profile = PerformanceProfile.balanced,
    this.contextLength = 1024,
    this.maxTokens = 384,
    this.temperature = 0.2,
    this.topP = 0.9,
    this.useMmap = true,
    this.requestMetalOnIos = false,
    this.reducedMotionOverride = false,
    this.thermalGuardEnabled = true,
    this.stopOnBackground = true,
    this.idleUnloadMinutes = 10,
    this.activeModelId,
  });

  final ThemePreference themePreference;
  final PerformanceProfile profile;
  final int contextLength;
  final int maxTokens;
  final double temperature;
  final double topP;
  final bool useMmap;
  final bool requestMetalOnIos;
  final bool reducedMotionOverride;
  final bool thermalGuardEnabled;
  final bool stopOnBackground;
  final int idleUnloadMinutes;
  final String? activeModelId;

  AppSettings copyWith({
    ThemePreference? themePreference,
    PerformanceProfile? profile,
    int? contextLength,
    int? maxTokens,
    double? temperature,
    double? topP,
    bool? useMmap,
    bool? requestMetalOnIos,
    bool? reducedMotionOverride,
    bool? thermalGuardEnabled,
    bool? stopOnBackground,
    int? idleUnloadMinutes,
    String? activeModelId,
    bool clearActiveModel = false,
  }) =>
      AppSettings(
        themePreference: themePreference ?? this.themePreference,
        profile: profile ?? this.profile,
        contextLength: contextLength ?? this.contextLength,
        maxTokens: maxTokens ?? this.maxTokens,
        temperature: temperature ?? this.temperature,
        topP: topP ?? this.topP,
        useMmap: useMmap ?? this.useMmap,
        requestMetalOnIos: requestMetalOnIos ?? this.requestMetalOnIos,
        reducedMotionOverride:
            reducedMotionOverride ?? this.reducedMotionOverride,
        thermalGuardEnabled: thermalGuardEnabled ?? this.thermalGuardEnabled,
        stopOnBackground: stopOnBackground ?? this.stopOnBackground,
        idleUnloadMinutes: idleUnloadMinutes ?? this.idleUnloadMinutes,
        activeModelId:
            clearActiveModel ? null : (activeModelId ?? this.activeModelId),
      );

  Map<String, dynamic> toJson() => {
        'themePreference': themePreference.name,
        'profile': profile.name,
        'contextLength': contextLength,
        'maxTokens': maxTokens,
        'temperature': temperature,
        'topP': topP,
        'useMmap': useMmap,
        'requestMetalOnIos': requestMetalOnIos,
        'reducedMotionOverride': reducedMotionOverride,
        'thermalGuardEnabled': thermalGuardEnabled,
        'stopOnBackground': stopOnBackground,
        'idleUnloadMinutes': idleUnloadMinutes,
        'activeModelId': activeModelId,
      };

  factory AppSettings.fromJson(Map<String, dynamic> json) => AppSettings(
        themePreference: ThemePreference.values.firstWhere(
          (t) => t.name == json['themePreference'],
          orElse: () => ThemePreference.oledBlack,
        ),
        profile: PerformanceProfile.values.firstWhere(
          (p) => p.name == json['profile'],
          orElse: () => PerformanceProfile.balanced,
        ),
        contextLength: (json['contextLength'] as num?)?.toInt() ?? 1024,
        maxTokens: (json['maxTokens'] as num?)?.toInt() ?? 384,
        temperature: (json['temperature'] as num?)?.toDouble() ?? 0.2,
        topP: (json['topP'] as num?)?.toDouble() ?? 0.9,
        useMmap: json['useMmap'] as bool? ?? true,
        requestMetalOnIos: json['requestMetalOnIos'] as bool? ?? false,
        reducedMotionOverride: json['reducedMotionOverride'] as bool? ?? false,
        thermalGuardEnabled: json['thermalGuardEnabled'] as bool? ?? true,
        stopOnBackground: json['stopOnBackground'] as bool? ?? true,
        idleUnloadMinutes: (json['idleUnloadMinutes'] as num?)?.toInt() ?? 10,
        activeModelId: json['activeModelId'] as String?,
      );

  String toPrettyJson() => const JsonEncoder.withIndent('  ').convert(toJson());
}

String formatBytes(int bytes) {
  if (bytes < 1024) return '$bytes B';
  if (bytes < 1024 * 1024) return '${(bytes / 1024).toStringAsFixed(1)} KB';
  if (bytes < 1024 * 1024 * 1024) {
    return '${(bytes / (1024 * 1024)).toStringAsFixed(1)} MB';
  }
  return '${(bytes / (1024 * 1024 * 1024)).toStringAsFixed(2)} GB';
}
