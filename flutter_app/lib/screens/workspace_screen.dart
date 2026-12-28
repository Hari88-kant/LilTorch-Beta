import 'package:flutter/material.dart';
import '../app_controller.dart';
import '../services/document_intelligence.dart';
import '../theme/liltorch_theme.dart';
import '../widgets/common_widgets.dart';

class WorkspaceScreen extends StatelessWidget {
  const WorkspaceScreen({super.key, required this.controller});

  final AppController controller;

  @override
  Widget build(BuildContext context) {
    final c = controller;
    final ocrAvailable = c.capabilities['ocrAvailable'] == true;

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
                      'Document Workspace',
                      style: Theme.of(context).textTheme.headlineSmall?.copyWith(
                            fontWeight: FontWeight.w700,
                          ),
                    ),
                    Text(
                      'Offline RAG index • Treated as untrusted data',
                      style: Theme.of(context).textTheme.bodySmall,
                    ),
                  ],
                ),
              ),
              FilledButton.icon(
                onPressed: () => c.pickAttachments(
                  allowedExtensions: [
                    'pdf',
                    'docx',
                    'xlsx',
                    'csv',
                    'tsv',
                    ...DocumentIntelligence.textExtensions,
                  ],
                ),
                icon: const Icon(Icons.upload_file_rounded, size: 18),
                label: const Text('Add'),
              ),
            ],
          ),
          const SizedBox(height: 12),

          GlassCard(
            borderColor: LilTorchPalette.violet.withValues(alpha: 0.35),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    const Icon(
                      Icons.image_search_rounded,
                      color: LilTorchPalette.violet,
                      size: 18,
                    ),
                    const SizedBox(width: 8),
                    const Text(
                      'OCR vs Multimodal Vision',
                      style: TextStyle(fontWeight: FontWeight.w600),
                    ),
                  ],
                ),
                const SizedBox(height: 4),
                Text(
                  ocrAvailable
                      ? 'Apple Vision OCR is available for text extraction from images and scanned PDFs. It extracts text only and does not interpret non-text visuals.'
                      : 'On Android Flutter preview, native OCR is pending ML Kit binding (the production Kotlin v0.3.1-alpha app includes bundled ML Kit OCR). Non-text multimodal vision requires a separate VLM + projector.',
                  style: Theme.of(context).textTheme.bodySmall,
                ),
                const SizedBox(height: 8),
                OutlinedButton.icon(
                  onPressed: () => c.pickAttachments(
                    allowedExtensions: const ['jpg', 'jpeg', 'png', 'webp'],
                    imagesOnly: true,
                  ),
                  icon: const Icon(Icons.photo_library_outlined, size: 18),
                  label: const Text('Extract Text from Photo (OCR)'),
                ),
              ],
            ),
          ),
          const SizedBox(height: 12),

          if (c.documents.isEmpty)
            GlassCard(
              padding: const EdgeInsets.all(20),
              child: Text(
                'No indexed documents yet. Add PDF, DOCX, XLSX, CSV, TSV, TXT, '
                'Markdown, or code files to ask grounded questions with citations in Chat.',
                style: Theme.of(context).textTheme.bodySmall,
              ),
            ),

          ...c.documents.map((doc) => Padding(
                padding: const EdgeInsets.only(bottom: 10),
                child: GlassCard(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Expanded(
                            child: Text(
                              doc.name,
                              style:
                                  const TextStyle(fontWeight: FontWeight.w700),
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                            ),
                          ),
                          StatusPill(
                            label: doc.isOcrBased ? '${doc.format} • OCR' : doc.format,
                            color: doc.isOcrBased
                                ? LilTorchPalette.violet
                                : LilTorchPalette.emerald,
                            showDot: false,
                          ),
                          IconButton(
                            tooltip: 'Remove from index',
                            onPressed: () => c.removeIndexedDocument(doc.id),
                            icon: const Icon(
                              Icons.delete_outline_rounded,
                              size: 18,
                              color: LilTorchPalette.rose,
                            ),
                          ),
                        ],
                      ),
                      Text(
                        '${doc.chunks.length} indexed chunks',
                        style: Theme.of(context).textTheme.labelSmall,
                      ),
                      if (doc.warning != null) ...[
                        const SizedBox(height: 4),
                        Text(
                          doc.warning!,
                          style: const TextStyle(
                            fontSize: 11,
                            color: LilTorchPalette.amber,
                          ),
                        ),
                      ],
                      ...doc.summaries.map(
                        (s) => Container(
                          margin: const EdgeInsets.only(top: 8),
                          padding: const EdgeInsets.all(10),
                          decoration: BoxDecoration(
                            color: Theme.of(context)
                                .colorScheme
                                .surfaceContainerHighest
                                .withValues(alpha: 0.6),
                            borderRadius: BorderRadius.circular(12),
                          ),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                '${s.sheetName} • ${s.rowCount} rows',
                                style: const TextStyle(
                                  fontWeight: FontWeight.w600,
                                  fontSize: 12,
                                ),
                              ),
                              ...s.columnSummaries.entries.take(4).map(
                                    (e) => Text(
                                      '${e.key}: SUM ${e.value.sum.toStringAsFixed(2)} • '
                                      'AVG ${e.value.avg.toStringAsFixed(2)} • '
                                      'MIN ${e.value.min.toStringAsFixed(2)} • '
                                      'MAX ${e.value.max.toStringAsFixed(2)} '
                                      '(n=${e.value.count})',
                                      style: const TextStyle(
                                        fontFamily: 'monospace',
                                        fontSize: 11,
                                      ),
                                    ),
                                  ),
                            ],
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
              )),
        ],
      ),
    );
  }
}
