import 'dart:typed_data';
import 'package:flutter/services.dart';

abstract interface class LocalRuntime {
  Future<String> load(String path, {required bool metal});
  Future<void> begin(List<Map<String, String>> messages, int maxTokens);
  Future<Uint8List?> next();
  Future<void> reset();
  Future<void> unload();
}

class NativeRuntime implements LocalRuntime {
  static const _channel = MethodChannel('dev.liltorch/runtime.v1');

  @override
  Future<String> load(String path, {required bool metal}) async =>
      (await _channel.invokeMethod<String>('load', {'path': path, 'metal': metal})) ??
      (throw StateError('Native runtime returned no backend'));
  @override
  Future<void> begin(List<Map<String, String>> messages, int maxTokens) =>
      _channel.invokeMethod<void>('begin', {'messages': messages, 'maxTokens': maxTokens});
  @override
  Future<Uint8List?> next() => _channel.invokeMethod<Uint8List>('next');
  @override
  Future<void> reset() => _channel.invokeMethod<void>('reset');
  @override
  Future<void> unload() => _channel.invokeMethod<void>('unload');
}
