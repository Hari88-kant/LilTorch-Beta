import 'dart:typed_data';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:liltorch_flutter/main.dart';
import 'package:liltorch_native/liltorch_native.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const runtimeChannel = MethodChannel('dev.liltorch/runtime.v1');
  final calls = <MethodCall>[];

  setUp(() {
    calls.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(runtimeChannel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'load':
          return 'CPU (ARM64)';
        case 'next':
          return Uint8List.fromList([0x61]);
        case 'getStats':
          return <String, dynamic>{
            'loadMs': 420,
            'prefillMs': 80,
            'decodeMs': 200,
            'promptTokens': 16,
            'generatedTokens': 10,
            'contextUsed': 26,
            'contextLimit': 1024,
            'modelLayers': 36,
            'modelSizeBytes': 1900000000,
            'gpuLayersRequested': 0,
            'gpuOffloadSupported': false,
          };
        case 'getCapabilities':
          return <String, dynamic>{
            'platform': 'android',
            'cpuCores': 8,
            'metalSupported': false,
          };
        case 'getTelemetry':
          return <String, dynamic>{
            'availableRamBytes': 4000000000,
            'totalRamBytes': 8000000000,
            'thermalCode': 0,
            'thermalLabel': 'Nominal',
            'batteryPercent': 80,
            'batteryTempAvailable': true,
            'batteryTempC': 33.5,
          };
        case 'getDirectories':
          return <String, String>{};
        case 'sha256File':
          return 'a' * 64;
        default:
          return null;
      }
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(runtimeChannel, null);
  });

  test('native method contract preserves versioned arguments and stats',
      () async {
    final runtime = NativeRuntime();
    await runtime.configure(
      contextLength: 1024,
      threads: 2,
      temperature: 0.2,
      topP: 0.9,
    );
    expect(await runtime.load('/example/model.gguf', metal: false),
        'CPU (ARM64)');
    await runtime.begin([
      {'role': 'user', 'content': 'Hello'}
    ], 64);
    expect(await runtime.next(), [0x61]);
    await runtime.cancel();
    final stats = await runtime.getStats();
    expect(stats.loadMs, 420);
    expect(stats.generatedTokens, 10);
    expect(stats.decodeTokPerSec, closeTo(50.0, 0.01));
    expect((await runtime.sha256File('/example/model.gguf')).length, 64);
    await runtime.reset();
    await runtime.unload();

    expect(
      calls.map((c) => c.method).toList(),
      [
        'configure',
        'load',
        'begin',
        'next',
        'cancel',
        'getStats',
        'sha256File',
        'reset',
        'unload',
      ],
    );
  });

  testWidgets('unloaded UI requires a model and never triggers mock generation',
      (tester) async {
    await tester.pumpWidget(LilTorchApp(runtime: NativeRuntime()));
    await tester.pumpAndSettle();

    expect(find.text('No model loaded'), findsOneWidget);
    final sendBtn = tester.widget<IconButton>(
      find.widgetWithIcon(IconButton, Icons.arrow_upward_rounded),
    );
    expect(sendBtn.onPressed, isNull);

    // Ensure no generation methods were invoked automatically.
    expect(calls.where((c) => c.method == 'begin' || c.method == 'load'),
        isEmpty);
  });

  testWidgets('bottom navigation switches between all 5 tabs cleanly',
      (tester) async {
    await tester.pumpWidget(LilTorchApp(runtime: NativeRuntime()));
    await tester.pumpAndSettle();

    await tester.tap(find.text('Models'));
    await tester.pumpAndSettle();
    expect(find.text('Model Library'), findsOneWidget);

    await tester.tap(find.text('Docs'));
    await tester.pumpAndSettle();
    expect(find.text('Document Workspace'), findsOneWidget);

    await tester.tap(find.text('Metrics'));
    await tester.pumpAndSettle();
    expect(find.text('Hardware & Metrics'), findsOneWidget);

    await tester.tap(find.text('Settings'));
    await tester.pumpAndSettle();
    expect(find.text('Execution Profile'), findsOneWidget);
  });
}
