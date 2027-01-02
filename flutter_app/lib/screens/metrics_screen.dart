import 'package:flutter/material.dart';
import '../app_controller.dart';
import '../models/app_models.dart';
import '../services/runtime_policy.dart';
import '../theme/liltorch_theme.dart';
import '../widgets/common_widgets.dart';

class MetricsScreen extends StatelessWidget {
  const MetricsScreen({super.key, required this.controller});

  final AppController controller;

  @override
  Widget build(BuildContext context) {
    final c = controller;
    final cap = c.capabilities;
    final stats = c.lastStats;
    final ctxFrac =
        (stats.contextUsed / (stats.contextLimit > 0 ? stats.contextLimit : 1))
            .clamp(0.0, 1.0);

    return SafeArea(
      bottom: false,
      child: ValueListenableBuilder<Map<String, dynamic>>(
        valueListenable: c.telemetryNotifier,
        builder: (context, tel, _) {
          final availRam = (tel['availableRamBytes'] as num?)?.toInt() ?? 0;
          final totalRam = (tel['totalRamBytes'] as num?)?.toInt() ?? 1;
          final usedRamFrac =
              ((totalRam - availRam) / totalRam).clamp(0.0, 1.0);
          final batteryTempAvail = tel['batteryTempAvailable'] == true;
          final batteryTemp = (tel['batteryTempC'] as num?)?.toDouble();
          final batteryPct = (tel['batteryPercent'] as num?)?.toInt();
          final thermalLabel = tel['thermalLabel'] as String? ?? 'Unavailable';
          final thermalCode = (tel['thermalCode'] as num?)?.toInt() ?? 0;

          return ListView(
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
                          'Hardware & Metrics',
                          style:
                              Theme.of(context).textTheme.headlineSmall?.copyWith(
                                    fontWeight: FontWeight.w700,
                                  ),
                        ),
                        Text(
                          'Real OS sensors only • No fabricated readings',
                          style: Theme.of(context).textTheme.bodySmall,
                        ),
                      ],
                    ),
                  ),
                  CircleIconBtn(
                    icon: Icons.refresh_rounded,
                    tooltip: 'Refresh telemetry',
                    onPressed: c.refreshHardware,
                  ),
                ],
              ),
              const SizedBox(height: 12),

              Row(
                children: [
                  Expanded(
                    child: MetricTile(
                      label: 'Decode',
                      value: stats.decodeTokPerSec > 0
                          ? stats.decodeTokPerSec.toStringAsFixed(1)
                          : '—',
                      detail: 'tok/s',
                      accent: LilTorchPalette.emerald,
                    ),
                  ),
                  const SizedBox(width: 8),
                  Expanded(
                    child: MetricTile(
                      label: 'Prefill',
                      value: stats.prefillTokPerSec > 0
                          ? stats.prefillTokPerSec.toStringAsFixed(1)
                          : '—',
                      detail: 'tok/s',
                      accent: LilTorchPalette.sky,
                    ),
                  ),
                  const SizedBox(width: 8),
                  Expanded(
                    child: MetricTile(
                      label: 'Load',
                      value: stats.loadMs > 0 ? '${stats.loadMs}' : '—',
                      detail: 'ms',
                      accent: LilTorchPalette.periwinkle,
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 8),

              Row(
                children: [
                  Expanded(
                    child: MetricTile(
                      label: 'Battery Temp',
                      value: batteryTempAvail && batteryTemp != null
                          ? '${batteryTemp.toStringAsFixed(1)}°C'
                          : 'N/A',
                      detail: batteryTempAvail
                          ? 'Battery only'
                          : 'Unavailable on OS',
                      accent: (batteryTemp ?? 0) >= 40
                          ? LilTorchPalette.amber
                          : LilTorchPalette.periwinkle,
                    ),
                  ),
                  const SizedBox(width: 8),
                  Expanded(
                    child: MetricTile(
                      label: 'Battery',
                      value: batteryPct != null ? '$batteryPct%' : 'N/A',
                      detail: tel['isCharging'] == true ? 'Charging' : 'Battery',
                      accent: (batteryPct ?? 100) <= 15
                          ? LilTorchPalette.rose
                          : LilTorchPalette.emerald,
                    ),
                  ),
                  const SizedBox(width: 8),
                  Expanded(
                    child: MetricTile(
                      label: 'Thermal',
                      value: thermalLabel,
                      detail: 'OS API',
                      accent: thermalCode >= 2
                          ? LilTorchPalette.amber
                          : LilTorchPalette.emerald,
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 12),

              GlassCard(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const Text(
                      'Memory & Context Window',
                      style: TextStyle(fontWeight: FontWeight.w700),
                    ),
                    const SizedBox(height: 6),
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        const Text('RAM used'),
                        Text(
                          '${formatBytes(totalRam - availRam)} / ${formatBytes(totalRam)}',
                          style: const TextStyle(
                            fontFamily: 'monospace',
                            fontSize: 11,
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 4),
                    ClipRRect(
                      borderRadius: BorderRadius.circular(6),
                      child: LinearProgressIndicator(
                        value: usedRamFrac,
                        minHeight: 7,
                      ),
                    ),
                    const SizedBox(height: 10),
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        const Text('Context budget'),
                        Text(
                          '${stats.contextUsed} / ${stats.contextLimit} tok',
                          style: const TextStyle(
                            fontFamily: 'monospace',
                            fontSize: 11,
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 4),
                    ClipRRect(
                      borderRadius: BorderRadius.circular(6),
                      child: LinearProgressIndicator(
                        value: ctxFrac,
                        minHeight: 7,
                        valueColor: const AlwaysStoppedAnimation<Color>(
                          LilTorchPalette.violet,
                        ),
                      ),
                    ),
                    const SizedBox(height: 8),
                    Text(
                      'KV reused: ${stats.kvReusedTokens} tok • Context reused: ${stats.ctxReused ? "Yes" : "No"}',
                      style: Theme.of(context).textTheme.bodySmall,
                    ),
                    const SizedBox(height: 4),
                    Text(
                      'Scheduler: ${c.lastRationale}',
                      style: Theme.of(context).textTheme.bodySmall,
                    ),
                  ],
                ),
              ),
          const SizedBox(height: 12),

          GlassCard(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  'Device Capabilities & Backend Honesty',
                  style: TextStyle(fontWeight: FontWeight.w700),
                ),
                const SizedBox(height: 8),
                _KvRow('Device', '${cap['manufacturer'] ?? "?"} ${cap['model'] ?? "?"}'),
                _KvRow('OS', '${cap['osVersion'] ?? "?"}'),
                _KvRow('SoC / Hardware', '${cap['socModel'] ?? cap['hardware'] ?? "?"}'),
                _KvRow('CPU Cores', '${cap['cpuCores'] ?? "?"}'),
                _KvRow('Active Backend', c.activeBackend ?? 'Idle'),
                _KvRow('GPU Probe', '${cap['gpuBackendName'] ?? "Unavailable"}'),
                _KvRow('NPU / ANE Note', '${cap['npuBackendName'] ?? "Unavailable"}'),
                _KvRow('PDF Native Text', cap['pdfTextAvailable'] == true ? 'Available' : 'API 35+ / PDFKit'),
                _KvRow('Native OCR', cap['ocrAvailable'] == true ? 'Available (text only)' : 'Pending binding'),
              ],
            ),
          ),
          const SizedBox(height: 12),

          GlassCard(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  'Throughput Comparison',
                  style: TextStyle(fontWeight: FontWeight.w700),
                ),
                const SizedBox(height: 4),
                Text(
                  'Termux reference baselines (Realme GT 6T, Qwen2.5-3B Q4_0, llama.cpp b13630) are NOT guaranteed Flutter app speeds.',
                  style: Theme.of(context).textTheme.labelSmall,
                ),
                const SizedBox(height: 12),
                BenchmarkBars(
                  entries: [
                    ...c.benchmarks.take(4),
                    ...RuntimePolicy.termuxReferenceBaselines,
                  ],
                ),
              ],
            ),
          ),
            ],
          );
        },
      ),
    );
  }
}

class _KvRow extends StatelessWidget {
  const _KvRow(this.k, this.v);
  final String k;
  final String v;

  @override
  Widget build(BuildContext context) => Padding(
        padding: const EdgeInsets.symmetric(vertical: 3),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            SizedBox(
              width: 112,
              child: Text(
                k,
                style: Theme.of(context).textTheme.bodySmall?.copyWith(
                      color: Theme.of(context).colorScheme.onSurfaceVariant,
                    ),
              ),
            ),
            Expanded(
              child: Text(
                v,
                style: const TextStyle(fontFamily: 'monospace', fontSize: 11.5),
              ),
            ),
          ],
        ),
      );
}
