import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import '../app_controller.dart';
import '../models/app_models.dart';
import '../theme/liltorch_theme.dart';
import '../widgets/common_widgets.dart';

class SettingsScreen extends StatelessWidget {
  const SettingsScreen({super.key, required this.controller});

  final AppController controller;

  @override
  Widget build(BuildContext context) {
    final c = controller;
    final s = c.settings;
    final reducedMotion =
        s.reducedMotionOverride || MediaQuery.disableAnimationsOf(context);

    return SafeArea(
      bottom: false,
      child: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          Text(
            'Settings',
            style: Theme.of(context).textTheme.headlineSmall?.copyWith(
                  fontWeight: FontWeight.w700,
                ),
          ),
          Text(
            'Profiles, thermals, appearance, and offline privacy',
            style: Theme.of(context).textTheme.bodySmall,
          ),
          const SizedBox(height: 14),

          GlassCard(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  'Execution Profile',
                  style: TextStyle(fontWeight: FontWeight.w700),
                ),
                const SizedBox(height: 8),
                ProfileSelectorBar(
                  selected: s.profile,
                  reducedMotion: reducedMotion,
                  onSelect: c.selectProfile,
                ),
                const SizedBox(height: 6),
                Text(
                  s.profile.description,
                  style: Theme.of(context).textTheme.bodySmall,
                ),
                const SizedBox(height: 12),
                Text('Context Window: ${s.contextLength} tokens'),
                const SizedBox(height: 6),
                Wrap(
                  spacing: 8,
                  children: [512, 1024, 2048, 4096].map((ctx) {
                    return ChoiceChip(
                      label: Text('$ctx'),
                      selected: s.contextLength == ctx,
                      onSelected: (_) =>
                          c.updateSettings(s.copyWith(contextLength: ctx)),
                    );
                  }).toList(),
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Memory-mapped model loading (mmap)'),
                  value: s.useMmap,
                  onChanged: (v) => c.updateSettings(s.copyWith(useMmap: v)),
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
                  'Sampling Parameters',
                  style: TextStyle(fontWeight: FontWeight.w700),
                ),
                const SizedBox(height: 8),
                Text('Temperature: ${s.temperature.toStringAsFixed(2)}'),
                Slider(
                  value: s.temperature,
                  min: 0.0,
                  max: 1.5,
                  onChanged: (v) =>
                      c.updateSettings(s.copyWith(temperature: v)),
                ),
                Text('Top-P: ${s.topP.toStringAsFixed(2)}'),
                Slider(
                  value: s.topP,
                  min: 0.1,
                  max: 1.0,
                  onChanged: (v) => c.updateSettings(s.copyWith(topP: v)),
                ),
                Text('Max Output Tokens: ${s.maxTokens}'),
                Slider(
                  value: s.maxTokens.toDouble(),
                  min: 64,
                  max: 1024,
                  divisions: 15,
                  onChanged: (v) =>
                      c.updateSettings(s.copyWith(maxTokens: v.round())),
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
                  'Thermal & Lifecycle Guardrails',
                  style: TextStyle(fontWeight: FontWeight.w700),
                ),
                const SizedBox(height: 4),
                Text(
                  'Never bypasses OS thermal protections.',
                  style: Theme.of(context).textTheme.labelSmall,
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Thermal & low-battery guardrails'),
                  value: s.thermalGuardEnabled,
                  onChanged: (v) =>
                      c.updateSettings(s.copyWith(thermalGuardEnabled: v)),
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Stop generation when backgrounded'),
                  value: s.stopOnBackground,
                  onChanged: (v) =>
                      c.updateSettings(s.copyWith(stopOnBackground: v)),
                ),
                Text('Idle model unload: ${s.idleUnloadMinutes} min'),
                Slider(
                  value: s.idleUnloadMinutes.toDouble(),
                  min: 1,
                  max: 30,
                  onChanged: (v) =>
                      c.updateSettings(s.copyWith(idleUnloadMinutes: v.round())),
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
                  'Appearance & Accessibility',
                  style: TextStyle(fontWeight: FontWeight.w700),
                ),
                const SizedBox(height: 8),
                Wrap(
                  spacing: 8,
                  children: ThemePreference.values.map((t) {
                    return ChoiceChip(
                      label: Text(t.label),
                      selected: s.themePreference == t,
                      onSelected: (_) =>
                          c.updateSettings(s.copyWith(themePreference: t)),
                    );
                  }).toList(),
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Force reduced animations'),
                  value: s.reducedMotionOverride,
                  onChanged: (v) =>
                      c.updateSettings(s.copyWith(reducedMotionOverride: v)),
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
                  'Privacy & Diagnostics',
                  style: TextStyle(fontWeight: FontWeight.w700),
                ),
                const SizedBox(height: 4),
                Text(
                  'All inference and document parsing run locally. Zero prompts, documents, or telemetry are sent externally.',
                  style: Theme.of(context).textTheme.bodySmall,
                ),
                const SizedBox(height: 10),
                Row(
                  children: [
                    Expanded(
                      child: FilledButton(
                        onPressed: () async {
                          final json = c.exportSanitizedDiagnosticsJson();
                          await Clipboard.setData(ClipboardData(text: json));
                          if (context.mounted) {
                            ScaffoldMessenger.of(context).showSnackBar(
                              const SnackBar(
                                content: Text(
                                  'Sanitized diagnostics JSON copied (no prompts).',
                                ),
                              ),
                            );
                          }
                        },
                        child: const Text('Copy Diagnostics'),
                      ),
                    ),
                    const SizedBox(width: 8),
                    Expanded(
                      child: OutlinedButton(
                        onPressed: () => _confirmClear(context),
                        child: const Text(
                          'Clear Chats & Docs',
                          style: TextStyle(color: LilTorchPalette.rose),
                        ),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  void _confirmClear(BuildContext context) {
    showDialog<void>(
      context: context,
      builder: (dCtx) => AlertDialog(
        title: const Text('Clear All Local Data?'),
        content: const Text(
          'Deletes all saved conversations and indexed documents. Imported GGUF models stay intact.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dCtx),
            child: const Text('Cancel'),
          ),
          TextButton(
            onPressed: () {
              Navigator.pop(dCtx);
              controller.clearAllChatsAndDocs();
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
