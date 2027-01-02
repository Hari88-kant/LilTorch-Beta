import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import '../app_controller.dart';
import '../models/app_models.dart';
import '../services/document_intelligence.dart';
import '../theme/liltorch_theme.dart';
import '../widgets/common_widgets.dart';

class ChatScreen extends StatefulWidget {
  const ChatScreen({
    super.key,
    required this.controller,
    required this.onOpenModels,
  });

  final AppController controller;
  final VoidCallback onOpenModels;

  @override
  State<ChatScreen> createState() => _ChatScreenState();
}

class _ChatScreenState extends State<ChatScreen> {
  final _input = TextEditingController();
  final _scroll = ScrollController();
  final _focusNode = FocusNode();
  bool _inputFocused = false;

  @override
  void initState() {
    super.initState();
    _focusNode.addListener(() {
      if (mounted) setState(() => _inputFocused = _focusNode.hasFocus);
    });
  }

  @override
  void dispose() {
    _input.dispose();
    _scroll.dispose();
    _focusNode.dispose();
    super.dispose();
  }

  void _submit() {
    final text = _input.text;
    if (!widget.controller.isModelLoaded ||
        widget.controller.isGenerating ||
        widget.controller.isBusy) {
      return;
    }
    if (text.trim().isEmpty && widget.controller.draftAttachments.isEmpty) {
      return;
    }
    _input.clear();
    widget.controller.sendMessage(text);
    _scrollBottom();
  }

  void _scrollBottom() {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted && _scroll.hasClients) {
        _scroll.jumpTo(_scroll.position.maxScrollExtent);
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    final c = widget.controller;
    final reducedMotion =
        c.settings.reducedMotionOverride || MediaQuery.disableAnimationsOf(context);
    final tokens = LilTorchSurfaceTokens.of(context);
    final colors = Theme.of(context).colorScheme;
    final messages = c.activeMessages;

    return SafeArea(
      bottom: false,
      child: Padding(
        padding: const EdgeInsets.fromLTRB(14, 6, 14, 6),
        child: Column(
          children: [
            // Header
            Row(
              children: [
                const BrandEmblem(size: 36, iconSize: 20),
                const SizedBox(width: 10),
                Expanded(
                  child: InkWell(
                    borderRadius: BorderRadius.circular(10),
                    onTap: widget.onOpenModels,
                    child: Padding(
                      padding: const EdgeInsets.symmetric(vertical: 2),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            'LilTorch',
                            style: Theme.of(context)
                                .textTheme
                                .titleLarge
                                ?.copyWith(fontWeight: FontWeight.w700),
                          ),
                          Row(
                            children: [
                              Flexible(
                                child: Text(
                                  c.activeModel?.name ?? 'Import local GGUF',
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: Theme.of(context)
                                      .textTheme
                                      .labelSmall
                                      ?.copyWith(
                                        color: LilTorchPalette.periwinkle,
                                      ),
                                ),
                              ),
                              const Icon(
                                Icons.expand_more_rounded,
                                size: 14,
                                color: LilTorchPalette.periwinkle,
                              ),
                            ],
                          ),
                        ],
                      ),
                    ),
                  ),
                ),
                StatusPill(
                  label: c.activeBackend ?? 'Idle',
                  color: c.isModelLoaded
                      ? LilTorchPalette.emerald
                      : LilTorchPalette.periwinkle,
                ),
                const SizedBox(width: 6),
                CircleIconBtn(
                  icon: Icons.history_rounded,
                  tooltip: 'Conversations',
                  onPressed: () => _openHistorySheet(context),
                ),
                const SizedBox(width: 6),
                CircleIconBtn(
                  icon: Icons.add_rounded,
                  tooltip: 'New chat',
                  onPressed: c.isGenerating ? null : c.startNewChat,
                ),
              ],
            ),
            const SizedBox(height: 8),

            // Profile switcher
            ProfileSelectorBar(
              selected: c.settings.profile,
              reducedMotion: reducedMotion,
              onSelect: c.selectProfile,
            ),
            const SizedBox(height: 8),

            // Status / Error banners
            if (c.isBusy)
              ValueListenableBuilder<String>(
                valueListenable: c.statusMessageNotifier,
                builder: (context, msg, _) {
                  if (msg.isEmpty) return const SizedBox.shrink();
                  return Padding(
                    padding: const EdgeInsets.only(bottom: 8),
                    child: GlassCard(
                      borderColor:
                          LilTorchPalette.indigo.withValues(alpha: 0.45),
                      padding: const EdgeInsets.all(10),
                      child: Row(
                        children: [
                          const SizedBox(
                            width: 16,
                            height: 16,
                            child: CircularProgressIndicator(strokeWidth: 2),
                          ),
                          const SizedBox(width: 10),
                          Expanded(
                            child: Text(
                              msg,
                              style: Theme.of(context).textTheme.bodySmall,
                            ),
                          ),
                        ],
                      ),
                    ),
                  );
                },
              ),
            if (c.errorBanner != null)
              Padding(
                padding: const EdgeInsets.only(bottom: 8),
                child: GlassCard(
                  borderColor: LilTorchPalette.rose.withValues(alpha: 0.5),
                  padding: const EdgeInsets.symmetric(
                    horizontal: 12,
                    vertical: 8,
                  ),
                  child: Row(
                    children: [
                      Expanded(
                        child: Text(
                          c.errorBanner!,
                          style: Theme.of(context)
                              .textTheme
                              .bodySmall
                              ?.copyWith(color: LilTorchPalette.rose),
                        ),
                      ),
                      IconButton(
                        icon: const Icon(
                          Icons.close_rounded,
                          size: 16,
                          color: LilTorchPalette.rose,
                        ),
                        onPressed: c.clearError,
                      ),
                    ],
                  ),
                ),
              ),

            // Messages list
            Expanded(
              child: messages.isEmpty && !c.isGenerating
                  ? _EmptyState(
                      loaded: c.isModelLoaded,
                      onPrompt: (p) {
                        _input.text = p;
                        if (c.isModelLoaded) _submit();
                      },
                      onOpenModels: widget.onOpenModels,
                    )
                  : ListView.builder(
                      controller: _scroll,
                      padding: const EdgeInsets.symmetric(vertical: 8),
                      itemCount: messages.length + (c.isGenerating ? 1 : 0),
                      itemBuilder: (context, idx) {
                        if (idx == messages.length) {
                          return RepaintBoundary(
                            child: ValueListenableBuilder<String>(
                              valueListenable: c.streamingText,
                              builder: (_, live, _) => Padding(
                                padding: const EdgeInsets.only(bottom: 10),
                                child: GlassCard(
                                  borderColor: LilTorchPalette.indigo
                                      .withValues(alpha: 0.5),
                                  child: Column(
                                    crossAxisAlignment: CrossAxisAlignment.start,
                                    children: [
                                      const Row(
                                        children: [
                                          Icon(
                                            Icons.local_fire_department_rounded,
                                            size: 15,
                                            color: LilTorchPalette.periwinkle,
                                          ),
                                          SizedBox(width: 6),
                                          Text(
                                            'LilTorch AI',
                                            style: TextStyle(
                                              fontWeight: FontWeight.w600,
                                              fontSize: 13,
                                            ),
                                          ),
                                          SizedBox(width: 6),
                                          StatusPill(
                                            label: 'Streaming',
                                            color: LilTorchPalette.indigoSoft,
                                          ),
                                        ],
                                      ),
                                      const SizedBox(height: 8),
                                      live.isEmpty
                                          ? TypingDots(
                                              reducedMotion: reducedMotion,
                                            )
                                          : MarkdownMessageView(text: live),
                                    ],
                                  ),
                                ),
                              ),
                            ),
                          );
                        }
                        final msg = messages[idx];
                        final isLastAssistant =
                            msg.role == MessageRole.assistant &&
                                idx == messages.length - 1 &&
                                !c.isGenerating;
                        return RepaintBoundary(
                          child: _MessageBubble(
                            message: msg,
                            showRegenerate: isLastAssistant,
                            onEdit: () => _openEditDialog(context, msg),
                            onRegenerate: c.regenerateLast,
                          ),
                        );
                      },
                    ),
            ),

            // Draft attachments tray
            if (c.draftAttachments.isNotEmpty)
              SizedBox(
                height: 60,
                child: ListView.separated(
                  scrollDirection: Axis.horizontal,
                  padding: const EdgeInsets.only(bottom: 6),
                  itemCount: c.draftAttachments.length,
                  separatorBuilder: (_, _) => const SizedBox(width: 8),
                  itemBuilder: (_, idx) {
                    final a = c.draftAttachments[idx];
                    return GlassCard(
                      radius: 14,
                      padding: const EdgeInsets.symmetric(
                        horizontal: 10,
                        vertical: 6,
                      ),
                      borderColor: a.isOcrBased
                          ? LilTorchPalette.violet.withValues(alpha: 0.45)
                          : LilTorchPalette.emerald.withValues(alpha: 0.40),
                      child: Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Icon(
                            a.isOcrBased
                                ? Icons.image_search_rounded
                                : Icons.description_outlined,
                            size: 18,
                            color: a.isOcrBased
                                ? LilTorchPalette.violet
                                : LilTorchPalette.periwinkle,
                          ),
                          const SizedBox(width: 8),
                          Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            mainAxisAlignment: MainAxisAlignment.center,
                            children: [
                              Text(
                                a.name.length > 20
                                    ? '${a.name.substring(0, 18)}…'
                                    : a.name,
                                style: const TextStyle(
                                  fontSize: 12,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                              Text(
                                '${a.stageLabel} • ${formatBytes(a.sizeBytes)}',
                                style: TextStyle(
                                  fontSize: 10,
                                  color: colors.onSurfaceVariant,
                                ),
                              ),
                            ],
                          ),
                          const SizedBox(width: 6),
                          InkWell(
                            onTap: () => c.removeDraftAttachment(a.id),
                            child: const Icon(Icons.close_rounded, size: 16),
                          ),
                        ],
                      ),
                    );
                  },
                ),
              ),

            // Composer bar (visible bordered rounded field)
            GlassCard(
              radius: 24,
              padding: const EdgeInsets.all(7),
              borderColor: _inputFocused
                  ? LilTorchPalette.indigo.withValues(alpha: 0.55)
                  : tokens.hairlineBorder,
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.end,
                children: [
                  CircleIconBtn(
                    icon: Icons.add_rounded,
                    tooltip: 'Attach local file',
                    size: 40,
                    onPressed:
                        c.isGenerating ? null : () => _openAttachSheet(context),
                  ),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Container(
                      constraints: const BoxConstraints(minHeight: 42),
                      padding: const EdgeInsets.symmetric(
                        horizontal: 14,
                        vertical: 2,
                      ),
                      decoration: BoxDecoration(
                        color: colors.surfaceContainerHighest.withValues(
                          alpha: 0.9,
                        ),
                        borderRadius: BorderRadius.circular(18),
                        border: Border.all(
                          width: 1.25,
                          color: _inputFocused
                              ? LilTorchPalette.periwinkle
                                  .withValues(alpha: 0.78)
                              : tokens.hairlineBorder,
                        ),
                      ),
                      child: TextField(
                        controller: _input,
                        focusNode: _focusNode,
                        minLines: 1,
                        maxLines: 5,
                        textInputAction: TextInputAction.send,
                        onSubmitted: (_) => _submit(),
                        style: Theme.of(context).textTheme.bodyLarge,
                        decoration: InputDecoration(
                          border: InputBorder.none,
                          hintText: c.isModelLoaded
                              ? 'Ask LilTorch offline…'
                              : 'Load a GGUF model to chat…',
                          hintStyle: TextStyle(
                            color: colors.onSurfaceVariant.withValues(
                              alpha: 0.72,
                            ),
                          ),
                        ),
                      ),
                    ),
                  ),
                  const SizedBox(width: 8),
                  Container(
                    width: 42,
                    height: 42,
                    decoration: BoxDecoration(
                      shape: BoxShape.circle,
                      gradient: c.isGenerating
                          ? const LinearGradient(
                              colors: [
                                LilTorchPalette.rose,
                                LilTorchPalette.rose,
                              ],
                            )
                          : (c.isModelLoaded && !c.isBusy)
                              ? const LinearGradient(
                                  colors: [
                                    LilTorchPalette.indigo,
                                    LilTorchPalette.violet,
                                  ],
                                )
                              : LinearGradient(
                                  colors: [
                                    colors.surfaceContainerHighest,
                                    colors.surfaceContainerHighest,
                                  ],
                                ),
                    ),
                    child: IconButton(
                      tooltip: c.isGenerating ? 'Stop generation' : 'Send',
                      onPressed: c.isGenerating
                          ? c.stopGeneration
                          : (c.isModelLoaded && !c.isBusy ? _submit : null),
                      icon: Icon(
                        c.isGenerating
                            ? Icons.stop_rounded
                            : Icons.arrow_upward_rounded,
                        size: 20,
                        color: (c.isGenerating || (c.isModelLoaded && !c.isBusy))
                            ? Colors.white
                            : colors.onSurfaceVariant,
                      ),
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  void _openAttachSheet(BuildContext context) {
    showModalBottomSheet<void>(
      context: context,
      showDragHandle: true,
      builder: (sheetCtx) => SafeArea(
        child: Padding(
          padding: const EdgeInsets.fromLTRB(20, 4, 20, 20),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Text(
                'Attach Local Files',
                style: Theme.of(sheetCtx).textTheme.titleLarge,
              ),
              const SizedBox(height: 4),
              const Text(
                'Processed strictly on-device via OS scoped access.',
                style: TextStyle(fontSize: 12, color: LilTorchPalette.emerald),
              ),
              const SizedBox(height: 14),
              Row(
                children: [
                  Expanded(
                    child: _AttachOption(
                      title: 'Documents',
                      subtitle: 'PDF, DOCX, TXT, MD',
                      icon: Icons.description_outlined,
                      accent: LilTorchPalette.indigoSoft,
                      onTap: () {
                        Navigator.pop(sheetCtx);
                        widget.controller.pickAttachments(
                          allowedExtensions: [
                            'pdf',
                            'docx',
                            ...DocumentIntelligence.textExtensions,
                          ],
                        );
                      },
                    ),
                  ),
                  const SizedBox(width: 10),
                  Expanded(
                    child: _AttachOption(
                      title: 'Spreadsheets',
                      subtitle: 'XLSX, CSV, TSV',
                      icon: Icons.table_chart_outlined,
                      accent: LilTorchPalette.emerald,
                      onTap: () {
                        Navigator.pop(sheetCtx);
                        widget.controller.pickAttachments(
                          allowedExtensions: const ['xlsx', 'csv', 'tsv'],
                        );
                      },
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 10),
              _AttachOption(
                title: 'Photos (OCR Text Extraction)',
                subtitle:
                    'Uses Apple Vision on iOS; Android OCR pending ML Kit binding in Flutter preview.',
                icon: Icons.image_search_rounded,
                accent: LilTorchPalette.violet,
                onTap: () {
                  Navigator.pop(sheetCtx);
                  widget.controller.pickAttachments(
                    allowedExtensions: const ['jpg', 'jpeg', 'png', 'webp'],
                    imagesOnly: true,
                  );
                },
              ),
            ],
          ),
        ),
      ),
    );
  }

  void _openHistorySheet(BuildContext context) {
    var query = '';
    showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (sheetCtx) => StatefulBuilder(
        builder: (ctx, setSheetState) {
          final filtered = widget.controller.conversations.where((conv) {
            if (query.trim().isEmpty) return true;
            final q = query.toLowerCase();
            return conv.title.toLowerCase().contains(q) ||
                conv.messages.any((m) => m.content.toLowerCase().contains(q));
          }).toList();
          return SafeArea(
            child: Padding(
              padding: EdgeInsets.fromLTRB(
                18,
                4,
                18,
                MediaQuery.of(ctx).viewInsets.bottom + 18,
              ),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Text(
                    'Conversations',
                    style: Theme.of(ctx).textTheme.titleLarge,
                  ),
                  const SizedBox(height: 10),
                  TextField(
                    onChanged: (v) => setSheetState(() => query = v),
                    decoration: InputDecoration(
                      prefixIcon: const Icon(Icons.search_rounded),
                      hintText: 'Search local history…',
                      border: OutlineInputBorder(
                        borderRadius: BorderRadius.circular(14),
                      ),
                    ),
                  ),
                  const SizedBox(height: 10),
                  ConstrainedBox(
                    constraints: const BoxConstraints(maxHeight: 340),
                    child: filtered.isEmpty
                        ? const Padding(
                            padding: EdgeInsets.all(20),
                            child: Text('No matching conversations.'),
                          )
                        : ListView.separated(
                            shrinkWrap: true,
                            itemCount: filtered.length,
                            separatorBuilder: (_, _) =>
                                const SizedBox(height: 8),
                            itemBuilder: (_, idx) {
                              final conv = filtered[idx];
                              final selected = conv.id ==
                                  widget.controller.activeConversationId;
                              return GlassCard(
                                borderColor: selected
                                    ? LilTorchPalette.indigo
                                    : null,
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 12,
                                  vertical: 8,
                                ),
                                onTap: () {
                                  widget.controller.selectConversation(conv.id);
                                  Navigator.pop(sheetCtx);
                                },
                                child: Row(
                                  children: [
                                    Expanded(
                                      child: Column(
                                        crossAxisAlignment:
                                            CrossAxisAlignment.start,
                                        children: [
                                          Text(
                                            conv.title,
                                            maxLines: 1,
                                            overflow: TextOverflow.ellipsis,
                                            style: const TextStyle(
                                              fontWeight: FontWeight.w600,
                                            ),
                                          ),
                                          Text(
                                            '${conv.messages.length} messages',
                                            style: Theme.of(ctx)
                                                .textTheme
                                                .labelSmall,
                                          ),
                                        ],
                                      ),
                                    ),
                                    IconButton(
                                      tooltip: 'Rename',
                                      icon: const Icon(
                                        Icons.edit_outlined,
                                        size: 18,
                                      ),
                                      onPressed: () =>
                                          _openRenameDialog(ctx, conv),
                                    ),
                                    IconButton(
                                      tooltip: 'Copy Markdown export',
                                      icon: const Icon(
                                        Icons.ios_share_rounded,
                                        size: 18,
                                      ),
                                      onPressed: () async {
                                        final md = widget.controller
                                            .exportConversationMarkdown(conv.id);
                                        await Clipboard.setData(
                                          ClipboardData(text: md),
                                        );
                                        if (ctx.mounted) {
                                          ScaffoldMessenger.of(ctx)
                                              .showSnackBar(
                                            const SnackBar(
                                              content: Text(
                                                'Conversation copied as Markdown.',
                                              ),
                                            ),
                                          );
                                        }
                                      },
                                    ),
                                    IconButton(
                                      tooltip: 'Delete',
                                      icon: const Icon(
                                        Icons.delete_outline_rounded,
                                        size: 18,
                                        color: LilTorchPalette.rose,
                                      ),
                                      onPressed: () async {
                                        await widget.controller
                                            .deleteConversation(conv.id);
                                        setSheetState(() {});
                                      },
                                    ),
                                  ],
                                ),
                              );
                            },
                          ),
                  ),
                ],
              ),
            ),
          );
        },
      ),
    );
  }

  void _openRenameDialog(BuildContext context, ConversationRecord conv) {
    final ctrl = TextEditingController(text: conv.title);
    showDialog<void>(
      context: context,
      builder: (dCtx) => AlertDialog(
        title: const Text('Rename Conversation'),
        content: TextField(controller: ctrl, autofocus: true),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dCtx),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () {
              widget.controller.renameConversation(conv.id, ctrl.text);
              Navigator.pop(dCtx);
            },
            child: const Text('Save'),
          ),
        ],
      ),
    );
  }

  void _openEditDialog(BuildContext context, ChatMessage msg) {
    final ctrl = TextEditingController(text: msg.content);
    showDialog<void>(
      context: context,
      builder: (dCtx) => AlertDialog(
        title: const Text('Edit & Resend'),
        content: TextField(controller: ctrl, maxLines: 5, autofocus: true),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dCtx),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () {
              widget.controller.editAndResend(msg, ctrl.text);
              Navigator.pop(dCtx);
            },
            child: const Text('Resend'),
          ),
        ],
      ),
    );
  }
}

class _AttachOption extends StatelessWidget {
  const _AttachOption({
    required this.title,
    required this.subtitle,
    required this.icon,
    required this.accent,
    required this.onTap,
  });

  final String title;
  final String subtitle;
  final IconData icon;
  final Color accent;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) => GlassCard(
        borderColor: accent.withValues(alpha: 0.35),
        onTap: onTap,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Container(
              width: 38,
              height: 38,
              decoration: BoxDecoration(
                color: accent.withValues(alpha: 0.16),
                borderRadius: BorderRadius.circular(10),
                border: Border.all(color: accent.withValues(alpha: 0.32)),
              ),
              child: Icon(icon, color: accent, size: 20),
            ),
            const SizedBox(height: 8),
            Text(title, style: const TextStyle(fontWeight: FontWeight.w600)),
            const SizedBox(height: 2),
            Text(
              subtitle,
              style: Theme.of(context).textTheme.labelSmall,
            ),
          ],
        ),
      );
}

class _EmptyState extends StatelessWidget {
  const _EmptyState({
    required this.loaded,
    required this.onPrompt,
    required this.onOpenModels,
  });

  final bool loaded;
  final ValueChanged<String> onPrompt;
  final VoidCallback onOpenModels;

  @override
  Widget build(BuildContext context) {
    final prompts = [
      'What is 17 plus 25?',
      'Write a Python expression to reverse a string s.',
      'Explain how RAM and storage differ in four short sentences.',
    ];
    return Center(
      child: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            const BrandEmblem(size: 64, iconSize: 32),
            const SizedBox(height: 14),
            if (!loaded)
              Text(
                'No model loaded',
                style: Theme.of(context).textTheme.titleLarge,
              )
            else
              Text(
                'Offline AI, Ready',
                style: Theme.of(context).textTheme.headlineSmall?.copyWith(
                      fontWeight: FontWeight.w700,
                    ),
              ),
            const SizedBox(height: 6),
            Text(
              loaded
                  ? 'Private conversations. Local on-device inference.'
                  : 'Import and load a local GGUF model to begin.',
              textAlign: TextAlign.center,
              style: Theme.of(context).textTheme.bodyMedium?.copyWith(
                    color: Theme.of(context).colorScheme.onSurfaceVariant,
                  ),
            ),
            const SizedBox(height: 14),
            if (!loaded)
              FilledButton.icon(
                onPressed: onOpenModels,
                icon: const Icon(Icons.folder_open_rounded),
                label: const Text('Open Model Library'),
              )
            else
              ...prompts.map(
                (p) => Padding(
                  padding: const EdgeInsets.only(bottom: 8),
                  child: SizedBox(
                    width: double.infinity,
                    child: GlassCard(
                      padding: const EdgeInsets.all(13),
                      borderColor:
                          LilTorchPalette.periwinkle.withValues(alpha: 0.24),
                      onTap: () => onPrompt(p),
                      child: Text(
                        p,
                        style: const TextStyle(
                          color: LilTorchPalette.periwinkleGlow,
                        ),
                      ),
                    ),
                  ),
                ),
              ),
          ],
        ),
      ),
    );
  }
}

class _MessageBubble extends StatefulWidget {
  const _MessageBubble({
    required this.message,
    required this.showRegenerate,
    required this.onEdit,
    required this.onRegenerate,
  });

  final ChatMessage message;
  final bool showRegenerate;
  final VoidCallback onEdit;
  final VoidCallback onRegenerate;

  @override
  State<_MessageBubble> createState() => _MessageBubbleState();
}

class _MessageBubbleState extends State<_MessageBubble> {
  bool _showSources = false;

  @override
  Widget build(BuildContext context) {
    final isUser = widget.message.role == MessageRole.user;
    final tokens = LilTorchSurfaceTokens.of(context);
    final metrics = widget.message.metrics;
    final cites = metrics?.citations ?? const [];

    return Align(
      alignment: isUser ? Alignment.centerRight : Alignment.centerLeft,
      child: Container(
        margin: const EdgeInsets.only(bottom: 10),
        constraints: BoxConstraints(
          maxWidth: MediaQuery.sizeOf(context).width * 0.88,
        ),
        child: Column(
          crossAxisAlignment:
              isUser ? CrossAxisAlignment.end : CrossAxisAlignment.start,
          children: [
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
              decoration: BoxDecoration(
                borderRadius: BorderRadius.only(
                  topLeft: const Radius.circular(20),
                  topRight: const Radius.circular(20),
                  bottomLeft: Radius.circular(isUser ? 20 : 6),
                  bottomRight: Radius.circular(isUser ? 6 : 20),
                ),
                gradient: isUser
                    ? const LinearGradient(
                        colors: [
                          LilTorchPalette.indigo,
                          LilTorchPalette.violet,
                        ],
                      )
                    : LinearGradient(
                        begin: Alignment.topCenter,
                        end: Alignment.bottomCenter,
                        colors: [tokens.cardTop, tokens.cardBottom],
                      ),
                border: Border.all(
                  color: isUser
                      ? LilTorchPalette.periwinkle.withValues(alpha: 0.28)
                      : tokens.hairlineBorder,
                ),
              ),
              child: isUser
                  ? SelectableText(
                      widget.message.content,
                      style: const TextStyle(color: Colors.white, height: 1.45),
                    )
                  : Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            const Icon(
                              Icons.local_fire_department_rounded,
                              size: 14,
                              color: LilTorchPalette.periwinkle,
                            ),
                            const SizedBox(width: 6),
                            const Text(
                              'LilTorch AI',
                              style: TextStyle(
                                fontWeight: FontWeight.w600,
                                fontSize: 12,
                              ),
                            ),
                            const SizedBox(width: 6),
                            StatusPill(
                              label: metrics?.usedOcrMode == true
                                  ? 'OCR Text'
                                  : 'Offline',
                              color: metrics?.usedOcrMode == true
                                  ? LilTorchPalette.violet
                                  : LilTorchPalette.emerald,
                              showDot: false,
                            ),
                          ],
                        ),
                        const SizedBox(height: 6),
                        MarkdownMessageView(text: widget.message.content),
                        if (cites.isNotEmpty) ...[
                          const SizedBox(height: 6),
                          InkWell(
                            onTap: () =>
                                setState(() => _showSources = !_showSources),
                            child: Row(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                Text(
                                  _showSources
                                      ? 'Hide sources (${cites.length})'
                                      : 'Show sources (${cites.length})',
                                  style: const TextStyle(
                                    fontSize: 11,
                                    color: LilTorchPalette.periwinkle,
                                  ),
                                ),
                                Icon(
                                  _showSources
                                      ? Icons.expand_less_rounded
                                      : Icons.expand_more_rounded,
                                  size: 15,
                                  color: LilTorchPalette.periwinkle,
                                ),
                              ],
                            ),
                          ),
                          if (_showSources)
                            Container(
                              width: double.infinity,
                              margin: const EdgeInsets.only(top: 6),
                              padding: const EdgeInsets.all(8),
                              decoration: BoxDecoration(
                                color: tokens.codeBackground,
                                borderRadius: BorderRadius.circular(10),
                                border: Border.all(color: tokens.hairlineBorder),
                              ),
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: cites
                                    .map(
                                      (c) => Text(
                                        '• $c',
                                        style: const TextStyle(
                                          fontSize: 11,
                                          color: Color(0xFFB5BDD6),
                                        ),
                                      ),
                                    )
                                    .toList(),
                              ),
                            ),
                        ],
                      ],
                    ),
            ),
            Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                if (!isUser && metrics != null && metrics.decodeTokPerSec > 0)
                  Padding(
                    padding: const EdgeInsets.only(right: 6),
                    child: Text(
                      '${metrics.decodeTokPerSec.toStringAsFixed(1)} tok/s • '
                      '${metrics.backendUsed} • TTFT ${metrics.ttftMs} ms',
                      style: Theme.of(context).textTheme.labelSmall,
                    ),
                  ),
                IconButton(
                  tooltip: 'Copy',
                  iconSize: 14,
                  visualDensity: VisualDensity.compact,
                  onPressed: () => Clipboard.setData(
                    ClipboardData(text: widget.message.content),
                  ),
                  icon: const Icon(Icons.copy_rounded),
                ),
                if (isUser)
                  IconButton(
                    tooltip: 'Edit and resend',
                    iconSize: 14,
                    visualDensity: VisualDensity.compact,
                    onPressed: widget.onEdit,
                    icon: const Icon(Icons.edit_outlined),
                  ),
                if (widget.showRegenerate)
                  IconButton(
                    tooltip: 'Regenerate',
                    iconSize: 14,
                    visualDensity: VisualDensity.compact,
                    onPressed: widget.onRegenerate,
                    icon: const Icon(Icons.refresh_rounded),
                  ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}
