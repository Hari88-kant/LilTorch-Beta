import 'dart:io';

class ModelDownloader {
  bool _cancelled = false;

  void cancel() {
    _cancelled = true;
  }

  /// User-initiated resumable HTTPS download with partial `.part` resume.
  /// Never runs automatically; verifies HTTPS scheme before connecting.
  Future<File> downloadResumable({
    required Uri uri,
    required File destination,
    required void Function(int receivedBytes, int totalBytes) onProgress,
  }) async {
    if (uri.scheme.toLowerCase() != 'https') {
      throw ArgumentError('Only HTTPS model downloads are permitted.');
    }
    _cancelled = false;
    await destination.parent.create(recursive: true);
    final partFile = File('${destination.path}.part');
    final existingBytes = await partFile.exists() ? await partFile.length() : 0;

    final client = HttpClient();
    client.connectionTimeout = const Duration(seconds: 20);
    try {
      final request = await client.getUrl(uri);
      if (existingBytes > 0) {
        request.headers.set(HttpHeaders.rangeHeader, 'bytes=$existingBytes-');
      }
      final response = await request.close();
      if (response.statusCode != HttpStatus.ok &&
          response.statusCode != HttpStatus.partialContent) {
        throw HttpException(
          'Server returned HTTP ${response.statusCode} while downloading model.',
        );
      }
      final append =
          response.statusCode == HttpStatus.partialContent && existingBytes > 0;
      final totalBytes = append
          ? existingBytes + (response.contentLength > 0 ? response.contentLength : 0)
          : (response.contentLength > 0 ? response.contentLength : 0);

      final sink = partFile.openWrite(
        mode: append ? FileMode.append : FileMode.write,
      );
      var received = append ? existingBytes : 0;
      try {
        await for (final chunk in response) {
          if (_cancelled) {
            throw const HttpException('Download cancelled by user.');
          }
          sink.add(chunk);
          received += chunk.length;
          onProgress(received, totalBytes);
        }
        await sink.flush();
      } finally {
        await sink.close();
      }
      await partFile.rename(destination.path);
      return destination;
    } finally {
      client.close(force: true);
    }
  }
}
