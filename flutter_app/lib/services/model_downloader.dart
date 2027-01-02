import 'dart:convert';
import 'dart:io';

class ContentRangeInfo {
  const ContentRangeInfo({
    required this.start,
    required this.end,
    required this.total,
  });

  final int? start;
  final int? end;
  final int? total;

  /// Parses `bytes <start>-<end>/<total|*>`, `bytes */<total>`, or returns null if invalid.
  static ContentRangeInfo? parse(String? header) {
    if (header == null) return null;
    final trimmed = header.trim();
    final unsatisfied = RegExp(r'^bytes\s+\*/(\d+)$').firstMatch(trimmed);
    if (unsatisfied != null) {
      final total = int.tryParse(unsatisfied.group(1)!);
      return ContentRangeInfo(start: null, end: null, total: total);
    }
    final range = RegExp(r'^bytes\s+(\d+)-(\d+)/(\d+|\*)$').firstMatch(trimmed);
    if (range == null) return null;
    final start = int.tryParse(range.group(1)!);
    final end = int.tryParse(range.group(2)!);
    final totalStr = range.group(3)!;
    final total = totalStr == '*' ? null : int.tryParse(totalStr);
    if (start == null || end == null || end < start) return null;
    if (total != null && end >= total) return null;
    return ContentRangeInfo(start: start, end: end, total: total);
  }
}

class ModelDownloader {
  bool _cancelled = false;
  static const int maxRedirects = 5;
  static const int defaultMaxBytes = 8 * 1024 * 1024 * 1024; // 8 GiB cap

  void cancel() {
    _cancelled = true;
  }

  /// User-initiated resumable HTTPS download hardened with:
  /// - sidecar `.part.meta` (`url`, `etag`, `lastModified`, `totalBytes`)
  /// - `Range` + `If-Range` verification
  /// - strict `Content-Range` bounds validation on `206` & `416`
  /// - HTTPS-only redirect validation (no downgrade to HTTP)
  /// - throttled progress callbacks (>= 150 ms or >= 1 MiB)
  /// - optional streaming SHA-256 verification before atomic promotion
  Future<File> downloadResumable({
    required Uri uri,
    required File destination,
    required void Function(int receivedBytes, int totalBytes) onProgress,
    String? expectedSha256,
    Future<String> Function(String path)? sha256Hasher,
    int maxDownloadBytes = defaultMaxBytes,
    bool allowLoopbackHttpForTesting = false,
  }) async {
    _validateUri(uri, allowLoopbackHttpForTesting);
    final normalizedSha = expectedSha256?.trim().toLowerCase();
    if (normalizedSha != null &&
        normalizedSha.isNotEmpty &&
        !RegExp(r'^[0-9a-f]{64}$').hasMatch(normalizedSha)) {
      throw ArgumentError('Expected SHA-256 must be 64 hexadecimal characters.');
    }

    _cancelled = false;
    await destination.parent.create(recursive: true);
    final partFile = File('${destination.path}.part');
    final metaFile = File('${destination.path}.part.meta');

    for (var attempt = 0; attempt < 2; attempt++) {
      final meta = await _readMeta(metaFile);
      var existingBytes = await partFile.exists() ? await partFile.length() : 0;
      if (meta != null && meta['url'] != uri.toString()) {
        // Different source URL: discard stale partial file safely.
        await _cleanupPart(partFile, metaFile);
        existingBytes = 0;
      }

      final client = HttpClient();
      client.connectionTimeout = const Duration(seconds: 20);
      try {
        final response = await _openWithRedirects(
          client: client,
          uri: uri,
          existingBytes: existingBytes,
          savedEtag: meta?['etag'] as String?,
          savedLastModified: meta?['lastModified'] as String?,
          allowLoopbackHttpForTesting: allowLoopbackHttpForTesting,
        );

        final status = response.statusCode;
        final responseEtag = response.headers.value(HttpHeaders.etagHeader);
        final responseLastMod =
            response.headers.value(HttpHeaders.lastModifiedHeader);
        final contentRange = ContentRangeInfo.parse(
          response.headers.value(HttpHeaders.contentRangeHeader),
        );

        if (status == HttpStatus.requestedRangeNotSatisfiable) {
          await response.drain<void>();
          if (contentRange?.total != null &&
              contentRange!.total == existingBytes &&
              existingBytes > 0) {
            await _verifyAndPromote(
              partFile: partFile,
              metaFile: metaFile,
              destination: destination,
              expectedSha256: normalizedSha,
              sha256Hasher: sha256Hasher,
            );
            onProgress(existingBytes, existingBytes);
            return destination;
          }
          await _cleanupPart(partFile, metaFile);
          if (attempt == 0) continue;
          throw const HttpException(
            'Server returned HTTP 416 and clean restart failed.',
          );
        }

        if (status != HttpStatus.ok && status != HttpStatus.partialContent) {
          await response.drain<void>();
          throw HttpException(
            'Server returned HTTP $status while downloading model.',
          );
        }

        var append = false;
        var totalBytes = response.contentLength > 0 ? response.contentLength : 0;

        if (status == HttpStatus.partialContent && existingBytes > 0) {
          final savedEtag = meta?['etag'] as String?;
          final etagMismatch = savedEtag != null &&
              responseEtag != null &&
              savedEtag != responseEtag;
          final rangeMismatch =
              contentRange == null || contentRange.start != existingBytes;
          if (etagMismatch || rangeMismatch) {
            await response.drain<void>();
            await _cleanupPart(partFile, metaFile);
            if (attempt == 0) continue;
            throw const HttpException(
              'Server returned inconsistent Content-Range or changed ETag.',
            );
          }
          append = true;
          totalBytes = contentRange.total ??
              (existingBytes +
                  (response.contentLength > 0 ? response.contentLength : 0));
        }

        if (totalBytes > maxDownloadBytes) {
          await response.drain<void>();
          throw FormatException(
            'Model download exceeds safety limit ($maxDownloadBytes bytes).',
          );
        }

        await _writeMeta(metaFile, {
          'url': uri.toString(),
          if (responseEtag != null) 'etag': responseEtag,
          if (responseLastMod != null) 'lastModified': responseLastMod,
          'totalBytes': totalBytes,
          if (normalizedSha != null && normalizedSha.isNotEmpty)
            'expectedSha256': normalizedSha,
        });

        final sink = partFile.openWrite(
          mode: append ? FileMode.append : FileMode.write,
        );
        var received = append ? existingBytes : 0;
        final sw = Stopwatch()..start();
        var lastReportMs = 0;
        var lastReportBytes = received;

        try {
          await for (final chunk in response) {
            if (_cancelled) {
              throw const HttpException('Download cancelled by user.');
            }
            received += chunk.length;
            if (received > maxDownloadBytes) {
              throw FormatException(
                'Model download exceeded safety limit ($maxDownloadBytes bytes).',
              );
            }
            sink.add(chunk);
            final nowMs = sw.elapsedMilliseconds;
            if (nowMs - lastReportMs >= 150 ||
                received - lastReportBytes >= 1024 * 1024 ||
                (totalBytes > 0 && received >= totalBytes)) {
              onProgress(received, totalBytes);
              lastReportMs = nowMs;
              lastReportBytes = received;
            }
          }
          await sink.flush();
        } finally {
          await sink.close();
          sw.stop();
        }

        if (totalBytes > 0 && received != totalBytes) {
          throw HttpException(
            'Incomplete download ($received of $totalBytes bytes received). Resume to finish.',
          );
        }

        await _verifyAndPromote(
          partFile: partFile,
          metaFile: metaFile,
          destination: destination,
          expectedSha256: normalizedSha,
          sha256Hasher: sha256Hasher,
        );
        onProgress(received, totalBytes > 0 ? totalBytes : received);
        return destination;
      } finally {
        client.close(force: true);
      }
    }
    throw const HttpException('Resumable download failed after retry.');
  }

  Future<HttpClientResponse> _openWithRedirects({
    required HttpClient client,
    required Uri uri,
    required int existingBytes,
    required String? savedEtag,
    required String? savedLastModified,
    required bool allowLoopbackHttpForTesting,
  }) async {
    var current = uri;
    for (var hop = 0; hop <= maxRedirects; hop++) {
      _validateUri(current, allowLoopbackHttpForTesting);
      final req = await client.getUrl(current);
      req.followRedirects = false;
      if (existingBytes > 0) {
        req.headers.set(HttpHeaders.rangeHeader, 'bytes=$existingBytes-');
        final validator = (savedEtag != null && savedEtag.isNotEmpty)
            ? savedEtag
            : savedLastModified;
        if (validator != null && validator.isNotEmpty) {
          req.headers.set(HttpHeaders.ifRangeHeader, validator);
        }
      }
      final resp = await req.close();
      final isRedirect = resp.statusCode == HttpStatus.movedPermanently ||
          resp.statusCode == HttpStatus.found ||
          resp.statusCode == HttpStatus.seeOther ||
          resp.statusCode == HttpStatus.temporaryRedirect ||
          resp.statusCode == HttpStatus.permanentRedirect;
      if (!isRedirect) return resp;
      final loc = resp.headers.value(HttpHeaders.locationHeader);
      await resp.drain<void>();
      if (loc == null || loc.isEmpty) {
        throw const HttpException('Redirect response missing Location header.');
      }
      current = current.resolve(loc);
    }
    throw const HttpException('Too many redirects while downloading model.');
  }

  void _validateUri(Uri uri, bool allowLoopbackHttpForTesting) {
    final scheme = uri.scheme.toLowerCase();
    if (scheme == 'https') return;
    if (allowLoopbackHttpForTesting &&
        scheme == 'http' &&
        (uri.host == '127.0.0.1' || uri.host == 'localhost' || uri.host == '::1')) {
      return;
    }
    throw ArgumentError('Only HTTPS model downloads are permitted.');
  }

  Future<void> _verifyAndPromote({
    required File partFile,
    required File metaFile,
    required File destination,
    required String? expectedSha256,
    required Future<String> Function(String path)? sha256Hasher,
  }) async {
    if (expectedSha256 != null && expectedSha256.isNotEmpty) {
      if (sha256Hasher == null) {
        throw StateError('SHA-256 verification requested without hasher callback.');
      }
      final actual = (await sha256Hasher(partFile.path)).trim().toLowerCase();
      if (actual != expectedSha256) {
        await _cleanupPart(partFile, metaFile);
        throw FormatException(
          'Downloaded model SHA-256 mismatch (expected $expectedSha256, got $actual).',
        );
      }
    }
    if (await metaFile.exists()) await metaFile.delete();
    if (await destination.exists()) await destination.delete();
    await partFile.rename(destination.path);
  }

  Future<Map<String, dynamic>?> _readMeta(File metaFile) async {
    try {
      if (!await metaFile.exists()) return null;
      final raw = jsonDecode(await metaFile.readAsString());
      return raw is Map<String, dynamic> ? raw : null;
    } catch (_) {
      return null;
    }
  }

  Future<void> _writeMeta(File metaFile, Map<String, dynamic> data) async {
    try {
      await metaFile.writeAsString(jsonEncode(data), flush: true);
    } catch (_) {}
  }

  Future<void> _cleanupPart(File partFile, File metaFile) async {
    try {
      if (await partFile.exists()) await partFile.delete();
    } catch (_) {}
    try {
      if (await metaFile.exists()) await metaFile.delete();
    } catch (_) {}
  }
}
