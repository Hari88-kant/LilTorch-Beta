import 'package:flutter/material.dart';
import '../app_controller.dart';
import '../models/app_models.dart';
import '../services/gguf_inspector.dart';
import '../theme/liltorch_theme.dart';
import '../widgets/common_widgets.dart';

class ModelsScreen extends StatelessWidget {
  const ModelsScreen({super.key, required this.controller});

  final AppController controller;

  @override
  Widget build(BuildContext context) {
    final c = controller;
    final usedBytes =
        c.models.fold<int>(0, (sum, m) => sum + m.sizeBytes);
    final freeStorage =
        (c.capabilities['freeStorageBytes'] as num?)?.toInt() ?? 0;
    final availRam = (c.telemetry['availableRamBytes'] as num?)?.toInt() ?? 0;
    final totalRam = (c.telemetry['totalRamBytes'] as num?)?.toInt() ?? 0;

    return SafeArea(
      bottom: false,
      child: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      'Model Library',
                      style: Theme.of(context).textTheme.headlineSmall?.copyWith(
                            fontWeight: FontWeight.w700,
                          ),
                    ),
                    Text(
                      'No models bundled • llama.cpp ${GgufInspector.llamaCppTag}',
                      style: Theme.of(context).textTheme.bodySmall,
                    ),
                  ],
                ),
              ),
              FilledButton.icon(
                onPressed: c.isBusy || c.isGenerating ? null : c.importLocalModel,
                icon: const Icon(Icons.folder_open_rounded, size: 18),
                label: const Text('Import'),
              ),
            ],
          ),
          const SizedBox(height: 12),

          GlassCard(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  children: [
                    const Text(
                      'Storage & Memory Admission',
                      style: TextStyle(fontWeight: FontWeight.w600),
                    ),
                    StatusPill(
                      label: '${c.models.length} local',
                      color: LilTorchPalette.periwinkle,
                    ),
                  ],
                ),
                const SizedBox(height: 6),
                Text(
                  'Models: ${formatBytes(usedBytes)} • Free storage: '
                  '${freeStorage > 0 ? formatBytes(freeStorage) : "N/A"}',
                  style: Theme.of(context).textTheme.bodySmall,
                ),
                Text(
                  'RAM available: '
                  '${availRam > 0 ? formatBytes(availRam) : "N/A"} / '
                  '${totalRam > 0 ? formatBytes(totalRam) : "N/A"}',
                  style: Theme.of(context).textTheme.bodySmall,
                ),
                const SizedBox(height: 10),
                OutlinedButton.icon(
                  onPressed: c.isBusy || c.isGenerating
                      ? null
                      : () => _openDownloadDialog(context),
                  icon: const Icon(Icons.download_rounded, size: 18),
                  label: const Text('Resumable HTTPS Download'),
                ),
              ],
            ),
          ),
          const SizedBox(height: 10),

          if (c.isIos)
            Padding(
              padding: const EdgeInsets.only(bottom: 10),
              child: GlassCard(
                child: SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Request Metal GPU on iOS'),
                  subtitle: const Text(
                    'CPU is default. Metal uses GPU (NOT Apple Neural Engine / Core ML).',
                  ),
                  value: c.settings.requestMetalOnIos,
                  onChanged: c.isBusy || c.isGenerating
                      ? null
                      : (v) => c.updateSettings(
                            c.settings.copyWith(requestMetalOnIos: v),
                          ),
                ),
              ),
            ),

          if (c.isBusy)
            ValueListenableBuilder<String>(
              valueListenable: c.statusMessageNotifier,
              builder: (_, msg, _) {
                if (msg.isEmpty) return const SizedBox.shrink();
                return Padding(
                  padding: const EdgeInsets.only(bottom: 10),
                  child: GlassCard(
                    borderColor: LilTorchPalette.indigo.withValues(alpha: 0.45),
                    child: ValueListenableBuilder<double>(
                      valueListenable: c.downloadProgressNotifier,
                      builder: (_, prog, _) => Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(msg),
                          const SizedBox(height: 6),
                          LinearProgressIndicator(
                            value: prog > 0 ? prog : null,
                          ),
                          if (prog > 0)
                            Align(
                              alignment: Alignment.centerRight,
                              child: TextButton(
                                onPressed: c.cancelDownload,
                                child: const Text('Cancel'),
                              ),
                            ),
                        ],
                      ),
                    ),
                  ),
                );
              },
            ),

          if (c.errorBanner != null)
            Padding(
              padding: const EdgeInsets.only(bottom: 10),
              child: GlassCard(
                borderColor: LilTorchPalette.rose.withValues(alpha: 0.5),
                child: Text(
                  c.errorBanner!,
                  style: const TextStyle(color: LilTorchPalette.rose),
                ),
              ),
            ),

          if (c.models.isEmpty)
            GlassCard(
              padding: const EdgeInsets.all(20),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'No local GGUF models yet',
                    style: Theme.of(context).textTheme.titleMedium?.copyWith(
                          fontWeight: FontWeight.w700,
                        ),
                  ),
                  const SizedBox(height: 6),
                  Text(
                    'Import your existing ${GgufInspector.qwen25RefName} (~1.86 GB) '
                    'from Android storage or iOS Files. LilTorch validates GGUF headers '
                    'and supports streaming SHA-256 verification.',
                    style: Theme.of(context).textTheme.bodySmall,
                  ),
                ],
              ),
            ),

          ...c.models.map((m) {
            final isLoaded = c.loadedModelId == m.id;
            return Padding(
              padding: const EdgeInsets.only(bottom: 10),
              child: GlassCard(
                borderColor: isLoaded
                    ? LilTorchPalette.emerald.withValues(alpha: 0.55)
                    : null,
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Expanded(
                          child: Text(
                            m.name,
                            style: const TextStyle(fontWeight: FontWeight.w700),
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                          ),
                        ),
                        StatusPill(
                          label: isLoaded ? 'Loaded' : m.verificationStatus,
                          color: isLoaded
                              ? LilTorchPalette.emerald
                              : (m.verificationStatus.contains('Mismatch')
                                  ? LilTorchPalette.rose
                                  : LilTorchPalette.periwinkle),
                        ),
                      ],
                    ),
                    const SizedBox(height: 4),
                    Text(
                      '${formatBytes(m.sizeBytes)} • GGUF v${m.ggufVersion ?? "?"}'
                      '${m.architecture != null ? " • ${m.architecture}" : ""}',
                      style: Theme.of(context).textTheme.bodySmall,
                    ),
                    if (m.sha256 != null) ...[
                      const SizedBox(height: 4),
                      Text(
                        'SHA-256: ${m.sha256!.substring(0, 16)}…${m.sha256!.substring(m.sha256!.length - 8)}',
                        style: const TextStyle(
                          fontFamily: 'monospace',
                          fontSize: 11,
                        ),
                      ),
                    ],
                    const SizedBox(height: 10),
                    Row(
                      children: [
                        Expanded(
                          child: FilledButton(
                            onPressed: c.isBusy || c.isGenerating
                                ? null
                                : () => isLoaded
                                    ? c.unloadModel()
                                    : c.loadModel(m),
                            style: FilledButton.styleFrom(
                              backgroundColor: isLoaded
                                  ? LilTorchPalette.rose
                                  : LilTorchPalette.indigo,
                            ),
                            child: Text(isLoaded ? 'Unload' : 'Load'),
                          ),
                        ),
                        const SizedBox(width: 8),
                        OutlinedButton(
                          onPressed: c.isBusy || c.isGenerating
                              ? null
                              : () => c.verifyModelSha256(m.id),
                          child: const Text('Verify'),
                        ),
                        IconButton(
                          tooltip: 'Delete model',
                          onPressed: c.isBusy || c.isGenerating
                              ? null
                              : () => _confirmDelete(context, m),
                          icon: const Icon(
                            Icons.delete_outline_rounded,
                            color: LilTorchPalette.rose,
                          ),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
            );
          }),
        ],
      ),
    );
  }

  void _openDownloadDialog(BuildContext context) {
    final urlCtrl = TextEditingController();
    final nameCtrl =
        TextEditingController(text: GgufInspector.qwen25RefName);
    final shaCtrl = TextEditingController();
    showDialog<void>(
      context: context,
      builder: (dCtx) => AlertDialog(
        title: const Text('Download Verified GGUF'),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            const Text(
              'Enter an HTTPS URL from a trusted publisher. Downloads resume '
              'with Range/If-Range/Content-Range validation and verify the GGUF header '
              '(and optional SHA-256) before activation.',
              style: TextStyle(fontSize: 12),
            ),
            const SizedBox(height: 10),
            TextField(
              controller: urlCtrl,
              decoration: const InputDecoration(
                labelText: 'HTTPS URL',
                hintText: 'https://…/model.gguf',
              ),
            ),
            const SizedBox(height: 8),
            TextField(
              controller: nameCtrl,
              decoration: const InputDecoration(labelText: 'Filename (.gguf)'),
            ),
            const SizedBox(height: 8),
            TextField(
              controller: shaCtrl,
              decoration: const InputDecoration(
                labelText: 'Expected SHA-256 (optional)',
                hintText: '64 hex chars',
              ),
            ),
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dCtx),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () {
              Navigator.pop(dCtx);
              controller.downloadModelFromUrl(
                urlCtrl.text,
                nameCtrl.text,
                expectedSha256: shaCtrl.text,
              );
            },
            child: const Text('Download'),
          ),
        ],
      ),
    );
  }

  void _confirmDelete(BuildContext context, ModelRecord m) {
    showDialog<void>(
      context: context,
      builder: (dCtx) => AlertDialog(
        title: const Text('Delete Model?'),
        content: Text(
          'Remove ${m.name} (${formatBytes(m.sizeBytes)}) from app sandbox storage?',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dCtx),
            child: const Text('Cancel'),
          ),
          TextButton(
            onPressed: () {
              Navigator.pop(dCtx);
              controller.deleteModel(m.id);
            },
            child: const Text(
              'Delete',
              style: TextStyle(color: LilTorchPalette.rose),
            ),
          ),
        ],
      ),
    );
  }
}
