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
        if (call.method == 'load') return 'CPU';
        if (call.method == 'next') return Uint8List.fromList([0x61]);
        return null;
      });
  });
  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(runtimeChannel, null);
  });
  test('native method contract keeps bytes and options', () async {
    final runtime = NativeRuntime();
    expect(await runtime.load('/example/model.gguf', metal: false), 'CPU');
    await runtime.begin([{'role': 'user', 'content': 'Hello'}], 64);
    expect(await runtime.next(), [0x61]);
    await runtime.reset();
    await runtime.unload();
    expect(calls.map((c) => c.method), ['load','begin','next','reset','unload']);
    expect(calls.first.arguments, {'path': '/example/model.gguf', 'metal': false});
  });
  testWidgets('unloaded UI requires a model, not mock generation', (tester) async {
    await tester.pumpWidget(LilTorchApp(runtime: NativeRuntime()));
    await tester.pump();
    expect(find.text('No model loaded'), findsOneWidget);
    expect(tester.widget<IconButton>(find.widgetWithIcon(IconButton, Icons.arrow_upward_rounded)).onPressed, isNull);
    expect(calls, isEmpty);
  });
}
