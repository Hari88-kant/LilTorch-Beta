import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

class GgufMetadata {
  const GgufMetadata({
    required this.valid,
    this.version,
    this.tensorCount,
    this.metadataKvCount,
    this.architecture,
    this.error,
  });

  final bool valid;
  final int? version;
  final int? tensorCount;
  final int? metadataKvCount;
  final String? architecture;
  final String? error;
}

class GgufInspector {
  static const qwen25RefName = 'Qwen2.5-3B-Instruct-Q4_0.gguf';
  static const qwen25RefSha256 =
      '670d82d0fbee6289b661eb323612c65bd2e97ec8c65cdbd9131aa44d30e9816a';
  static const llamaCppTag = 'b13630';
  static const llamaCppCommit = 'feee865ca632e12074ea7bf8b40f4ea4b4de5499';

  static Future<GgufMetadata> inspectFile(String path) async {
    final file = File(path);
    if (!await file.exists()) {
      return const GgufMetadata(valid: false, error: 'Model file not found.');
    }
    final raf = await file.open();
    try {
      final length = await raf.length();
      if (length < 24) {
        return const GgufMetadata(
          valid: false,
          error: 'File is too small to contain a valid GGUF header.',
        );
      }
      final header = await raf.read(24);
      final magic = ascii.decode(header.sublist(0, 4), allowInvalid: true);
      if (magic != 'GGUF') {
        return const GgufMetadata(
          valid: false,
          error: 'Missing GGUF magic header. Only GGUF models are supported.',
        );
      }
      final bd = header.buffer.asByteData();
      final version = bd.getUint32(4, Endian.little);
      if (version < 2 || version > 4) {
        return GgufMetadata(
          valid: false,
          version: version,
          error: 'Unsupported GGUF format version ($version).',
        );
      }
      final tensorCount = bd.getUint64(8, Endian.little);
      final kvCount = bd.getUint64(16, Endian.little);
      return GgufMetadata(
        valid: true,
        version: version,
        tensorCount: tensorCount,
        metadataKvCount: kvCount,
        architecture: _inferArchitectureHint(path),
      );
    } catch (e) {
      return GgufMetadata(valid: false, error: 'Header read error: $e');
    } finally {
      await raf.close();
    }
  }

  static String? _inferArchitectureHint(String path) {
    final lower = path.toLowerCase();
    if (lower.contains('qwen')) return 'qwen2';
    if (lower.contains('llama')) return 'llama';
    if (lower.contains('gemma')) return 'gemma';
    if (lower.contains('mistral')) return 'mistral';
    if (lower.contains('phi')) return 'phi';
    return null;
  }

  static String checkIntegrityStatus(String computedSha256, String fileName) {
    final normalized = computedSha256.trim().toLowerCase();
    if (normalized.length != 64) return 'Invalid hash';
    if (fileName.toLowerCase().contains('qwen2.5-3b-instruct-q4_0')) {
      return normalized == qwen25RefSha256
          ? 'Verified (Reference Match)'
          : 'Checksum Mismatch';
    }
    return 'Computed';
  }
}
