import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';
import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:liltorch_native/liltorch_native.dart';
import 'package:path_provider/path_provider.dart';

void main() => runApp(LilTorchApp(runtime: NativeRuntime()));

class LilTorchApp extends StatelessWidget {
  const LilTorchApp({super.key, required this.runtime});
  final LocalRuntime runtime;
  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'LilTorch', debugShowCheckedModeBanner: false,
    theme: ThemeData(
      brightness: Brightness.dark, useMaterial3: true,
      colorScheme: ColorScheme.fromSeed(seedColor: const Color(0xffa9e8bb), brightness: Brightness.dark),
      scaffoldBackgroundColor: const Color(0xff090c0e),
      fontFamily: 'Roboto',
      inputDecorationTheme: const InputDecorationTheme(border: InputBorder.none),
    ),
    home: ChatPage(runtime: runtime),
  );
}

class ChatPage extends StatefulWidget {
  const ChatPage({super.key, required this.runtime});
  final LocalRuntime runtime;
  @override
  State<ChatPage> createState() => _ChatPageState();
}

class _ChatPageState extends State<ChatPage> with WidgetsBindingObserver {
  final _input = TextEditingController();
  final _scroll = ScrollController();
  final _messages = <Map<String, String>>[];
  final _live = ValueNotifier<String>('');
  String? _modelPath, _backend, _error;
  bool _busy = false, _running = false, _stop = false, _metal = false;
  bool get _loaded => _backend != null;
  bool get _ios => Platform.isIOS;
  static const _system = 'You are LilTorch, a helpful offline assistant. Give accurate, concise answers.';

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _restore();
  }

  Future<void> _restore() async {
    try {
      final dir = await getApplicationDocumentsDirectory();
      final file = File('${dir.path}/liltorch-model.gguf');
      if (await file.exists() && mounted) setState(() => _modelPath = file.path);
    } catch (_) { /* The model can be selected manually. */ }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.paused || state == AppLifecycleState.detached) {
      _stop = true;
    }
  }

  Future<void> _importModel() async {
    if (_busy || _running) return;
    setState(() { _busy = true; _error = null; });
    File? temporary;
    try {
      final picked = await FilePicker.platform.pickFiles(
        type: FileType.custom, allowedExtensions: ['gguf'], withData: false,
      );
      if (picked == null) return;
      final path = picked.files.single.path;
      if (path == null) throw StateError('The picker did not supply a local file.');
      final source = File(path);
      final handle = await source.open();
      try {
        final magic = await handle.read(4);
        if (ascii.decode(magic, allowInvalid: true) != 'GGUF') {
          throw const FormatException('Not a valid GGUF header.');
        }
      } finally { await handle.close(); }
      final dir = await getApplicationDocumentsDirectory();
      final dest = File('${dir.path}/liltorch-model.gguf');
      if (source.path != dest.path) {
        await widget.runtime.unload();
        if (mounted) setState(() => _backend = null);
        temporary = File('${dest.path}.part');
        await source.openRead().pipe(temporary.openWrite());
        await temporary.rename(dest.path);
      }
      if (mounted) setState(() { _modelPath = dest.path; _backend = null; });
    } catch (e) {
      if (mounted) setState(() => _error = 'Import failed: $e');
    } finally {
      if (temporary != null && await temporary.exists()) await temporary.delete();
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _load() async {
    if (_busy || _running || _modelPath == null) return;
    setState(() { _busy = true; _backend = null; _error = null; });
    try {
      final backend = await widget.runtime.load(_modelPath!, metal: _ios && _metal);
      if (mounted) setState(() => _backend = backend);
    } catch (e) {
      if (mounted) setState(() => _error = 'Load failed: $e');
    } finally { if (mounted) setState(() => _busy = false); }
  }

  Future<void> _unload() async {
    if (_busy || _running) return;
    setState(() { _busy = true; _error = null; });
    try {
      await widget.runtime.unload();
      if (mounted) setState(() => _backend = null);
    } catch (e) {
      if (mounted) setState(() => _error = '$e');
    } finally { if (mounted) setState(() => _busy = false); }
  }

  Future<void> _send([String? suggestion]) async {
    if (!_loaded || _busy || _running) return;
    final prompt = (suggestion ?? _input.text).trim();
    if (prompt.isEmpty) return;
    _input.clear();
    final user = {'role': 'user', 'content': prompt};
    setState(() { _messages.add(user); _running = true; _stop = false; _error = null; });
    _live.value = '';
    final reply = StringBuffer();
    final sink = const Utf8Decoder(allowMalformed: true).startChunkedConversion(
      StringConversionSink.fromStringSink(reply),
    );
    var sinkClosed = false;
    final stopwatch = Stopwatch()..start();
    var lastRefresh = 0;
    try {
      final history = [{'role': 'system', 'content': _system}, ..._messages];
      await widget.runtime.begin(history, 256);
      while (!_stop && mounted) {
        final Uint8List? bytes = await widget.runtime.next();
        if (bytes == null) break;
        sink.add(bytes);
        if (stopwatch.elapsedMilliseconds - lastRefresh >= 50 && mounted) {
          _live.value = reply.toString();
          lastRefresh = stopwatch.elapsedMilliseconds;
          _scrollToBottom();
        }
      }
      sink.close(); sinkClosed = true;
      if (mounted) _live.value = reply.toString();
    } catch (e) {
      if (mounted) setState(() => _error = 'Generation failed: $e');
    } finally {
      if (!sinkClosed) sink.close();
      try { await widget.runtime.reset(); }
      catch (e) { if (mounted) setState(() { _backend = null; _error = 'Runtime reset failed: $e'; }); }
      if (mounted) {
        setState(() {
          if (reply.isNotEmpty) _messages.add({'role': 'assistant', 'content': reply.toString()});
          else _messages.remove(user);
          _running = false;
        });
        _live.value = '';
        _scrollToBottom();
      }
    }
  }

  void _scrollToBottom() => WidgetsBinding.instance.addPostFrameCallback((_) {
    if (mounted && _scroll.hasClients) _scroll.jumpTo(_scroll.position.maxScrollExtent);
  });

  @override
  void dispose() {
    _stop = true;
    WidgetsBinding.instance.removeObserver(this);
    _input.dispose(); _scroll.dispose(); _live.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final motion = MediaQuery.disableAnimationsOf(context) ? Duration.zero : const Duration(milliseconds: 220);
    return Scaffold(
      appBar: AppBar(
        backgroundColor: Colors.transparent,
        title: const Row(children: [
          Icon(Icons.local_fire_department_rounded, color: Color(0xffa9e8bb)),
          SizedBox(width: 9), Text('LilTorch', style: TextStyle(fontWeight: FontWeight.w700)),
        ]),
        actions: [
          IconButton(tooltip: 'New chat', onPressed: _running || _busy ? null : () => setState(() { _messages.clear(); _error = null; }), icon: const Icon(Icons.add_comment_outlined)),
          IconButton(tooltip: 'Models', onPressed: _busy || _running ? null : () => _showModels(context), icon: const Icon(Icons.memory_rounded)),
        ],
      ),
      body: SafeArea(
        child: Column(children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 6, 16, 8),
            child: AnimatedContainer(
              duration: motion,
              padding: const EdgeInsets.all(15),
              decoration: BoxDecoration(
                color: const Color(0xff151b1d), borderRadius: BorderRadius.circular(20),
                border: Border.all(color: _loaded ? colors.primary.withValues(alpha: .35) : Colors.white12),
              ),
              child: Row(children: [
                Icon(_loaded ? Icons.check_circle_outline : Icons.memory, color: colors.primary),
                const SizedBox(width: 12),
                Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                  Text(_loaded ? 'Model ready' : _busy ? 'Working…' : 'No model loaded', style: const TextStyle(fontWeight: FontWeight.w600)),
                  Text(_backend ?? (_modelPath == null ? 'Import a local GGUF to begin' : 'Local GGUF available'), style: Theme.of(context).textTheme.bodySmall),
                ])),
                if (_busy) const SizedBox(width: 21, height: 21, child: CircularProgressIndicator(strokeWidth: 2))
                else TextButton(onPressed: _running ? null : () => _showModels(context), child: const Text('Models')),
              ]),
            ),
          ),
          if (_error != null) Padding(padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 6),
            child: Text(_error!, style: TextStyle(color: colors.error))),
          Expanded(
            child: _messages.isEmpty && !_running
              ? Center(child: Column(mainAxisSize: MainAxisSize.min, children: [
                  Container(width: 72, height: 72, decoration: BoxDecoration(color: colors.primary.withValues(alpha: .09), shape: BoxShape.circle),
                    child: Icon(Icons.auto_awesome, size: 35, color: colors.primary)),
                  const SizedBox(height: 20),
                  Text('What can I help you with?', style: Theme.of(context).textTheme.titleLarge),
                  const SizedBox(height: 8), const Text('Private conversations. Local inference.'),
                  const SizedBox(height: 18),
                  OutlinedButton(onPressed: _loaded && !_busy ? () => _send('Explain how RAM and storage differ.') : null, child: const Text('Explain RAM and storage')),
                ]))
              : ListView.builder(
                  controller: _scroll, padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 12),
                  itemCount: _messages.length + (_running ? 1 : 0),
                  itemBuilder: (context, index) {
                    if (index == _messages.length) return ValueListenableBuilder<String>(valueListenable: _live,
                      builder: (_, text, _) => _bubble('assistant', text.isEmpty ? 'Thinking…' : text));
                    return _bubble(_messages[index]['role']!, _messages[index]['content']!);
                  },
                ),
          ),
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 8, 16, 14),
            child: DecoratedBox(
              decoration: BoxDecoration(color: const Color(0xff151b1d), borderRadius: BorderRadius.circular(27), border: Border.all(color: Colors.white12)),
              child: Row(crossAxisAlignment: CrossAxisAlignment.end, children: [
                Expanded(child: Padding(padding: const EdgeInsets.symmetric(horizontal: 17, vertical: 4),
                  child: TextField(controller: _input, enabled: _loaded && !_busy && !_running, minLines: 1, maxLines: 4,
                    decoration: const InputDecoration(hintText: 'Message LilTorch')))),
                Padding(padding: const EdgeInsets.all(5), child: IconButton.filled(
                  tooltip: _running ? 'Stop generation' : 'Send',
                  onPressed: _running ? () => setState(() => _stop = true) : _loaded && !_busy ? () => _send() : null,
                  icon: Icon(_running ? Icons.stop_rounded : Icons.arrow_upward_rounded),
                )),
              ]),
            ),
          ),
        ]),
      ),
    );
  }

  Widget _bubble(String role, String text) {
    final user = role == 'user';
    return Align(alignment: user ? Alignment.centerRight : Alignment.centerLeft,
      child: Container(
        margin: const EdgeInsets.only(bottom: 13), padding: const EdgeInsets.all(14),
        constraints: BoxConstraints(maxWidth: MediaQuery.sizeOf(context).width * .85),
        decoration: BoxDecoration(color: user ? const Color(0xff25382d) : const Color(0xff151b1d), borderRadius: BorderRadius.circular(18)),
        child: SelectableText(text, style: const TextStyle(height: 1.5)),
      ));
  }

  Future<void> _showModels(BuildContext context) async {
    await showModalBottomSheet<void>(context: context, showDragHandle: true, builder: (sheet) =>
      SafeArea(child: Padding(padding: const EdgeInsets.fromLTRB(20, 4, 20, 20),
        child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          Text('Local models', style: Theme.of(sheet).textTheme.titleLarge),
          const SizedBox(height: 8),
          Text(_modelPath == null ? 'Import your existing Qwen GGUF. No model is bundled.' : 'Local GGUF imported'),
          const SizedBox(height: 12),
          if (_ios) SwitchListTile(contentPadding: EdgeInsets.zero, title: const Text('Request Metal acceleration'), subtitle: const Text('Experimental; CPU is the default.'), value: _metal,
            onChanged: (v) { setState(() => _metal = v); Navigator.pop(sheet); }),
          FilledButton.icon(icon: const Icon(Icons.file_open), label: const Text('Import GGUF'), onPressed: () { Navigator.pop(sheet); _importModel(); }),
          OutlinedButton(onPressed: _modelPath == null ? null : () { Navigator.pop(sheet); _load(); }, child: const Text('Load model')),
          if (_loaded) TextButton(onPressed: () { Navigator.pop(sheet); _unload(); }, child: const Text('Unload model')),
        ]),
      )),
    );
  }
}
