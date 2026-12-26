package dev.liltorch.mobile.ui.screens.chat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.liltorch.mobile.data.attachment.FileSignatureValidator
import dev.liltorch.mobile.domain.model.AttachmentCategory
import dev.liltorch.mobile.domain.model.AttachmentStatus
import dev.liltorch.mobile.domain.model.ChatMessage
import dev.liltorch.mobile.domain.model.MessageRole
import dev.liltorch.mobile.ui.components.AnimatedProgressCard
import dev.liltorch.mobile.ui.components.AnimatedTypingDots
import dev.liltorch.mobile.ui.components.GlassCard
import dev.liltorch.mobile.ui.components.MarkdownText
import dev.liltorch.mobile.ui.components.ModeSelectorRow
import dev.liltorch.mobile.ui.components.StatusPill
import dev.liltorch.mobile.ui.theme.LilTorchColors
import dev.liltorch.mobile.ui.theme.LocalReducedMotion
import dev.liltorch.mobile.ui.theme.LocalSurfaceExtras

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onNavigateToModels: () -> Unit
) {
    val settings by viewModel.settings.collectAsState()
    val models by viewModel.models.collectAsState()
    val conversations by viewModel.conversations.collectAsState()
    val messages by viewModel.messages.collectAsState()
    val activeConvId by viewModel.activeConversationId.collectAsState()
    val streamingText by viewModel.streamingText.collectAsState()
    val isGenerating by viewModel.isGenerating.collectAsState()
    val loadState by viewModel.loadState.collectAsState()
    val errorBanner by viewModel.errorBanner.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val draftAttachments by viewModel.draftAttachments.collectAsState()

    var composerText by remember { mutableStateOf("") }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showAttachmentSheet by remember { mutableStateOf(false) }
    var showModelMenu by remember { mutableStateOf(false) }
    var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var editDraft by remember { mutableStateOf("") }

    val filesPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        viewModel.addAttachments(uris, AttachmentCategory.FILE)
    }

    val documentsPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        viewModel.addAttachments(uris, AttachmentCategory.DOCUMENT)
    }

    val spreadsheetsPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        viewModel.addAttachments(uris, AttachmentCategory.SPREADSHEET)
    }

    val photosPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10)
    ) { uris ->
        viewModel.addAttachments(uris, AttachmentCategory.PHOTO)
    }

    val listState = rememberLazyListState()
    val reducedMotion = LocalReducedMotion.current
    val surfaceExtras = LocalSurfaceExtras.current
    val density = LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > WindowInsets.navigationBars.getBottom(density)

    LaunchedEffect(messages.size, streamingText.length, isImeVisible) {
        val total = messages.size + if (streamingText.isNotEmpty() || isGenerating) 1 else 0
        if (total > 0) {
            if (reducedMotion) listState.scrollToItem(total - 1)
            else listState.animateScrollToItem(total - 1)
        }
    }

    val activeModel = models.firstOrNull { it.id == settings.activeModelId } ?: models.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                dev.liltorch.mobile.ui.components.BrandEmblem(size = 36.dp, iconSize = 20.dp)
                Box {
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showModelMenu = true }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "LilTorch",
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = activeModel?.displayName ?: "Select model",
                                style = MaterialTheme.typography.labelSmall,
                                color = LilTorchColors.Periwinkle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                imageVector = Icons.Outlined.ExpandMore,
                                contentDescription = "Choose model",
                                tint = LilTorchColors.Periwinkle,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                    DropdownMenu(expanded = showModelMenu, onDismissRequest = { showModelMenu = false }) {
                        if (models.isEmpty()) {
                            DropdownMenuItem(
                                text = { Text("Import GGUF Model...") },
                                onClick = {
                                    showModelMenu = false
                                    onNavigateToModels()
                                }
                            )
                        } else {
                            models.forEach { m ->
                                DropdownMenuItem(
                                    text = { Text("${m.displayName} (${m.quantization ?: "GGUF"})") },
                                    onClick = {
                                        showModelMenu = false
                                        viewModel.selectAndLoadModel(m)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(
                    label = telemetry.activeBackend?.shortLabel ?: "Idle",
                    color = if (loadState.activeState.isLoaded) LilTorchColors.Emerald else LilTorchColors.Periwinkle
                )
                dev.liltorch.mobile.ui.components.CircleIconButton(
                    icon = Icons.Outlined.History,
                    contentDescription = "Conversation history",
                    onClick = { showHistorySheet = true }
                )
                dev.liltorch.mobile.ui.components.CircleIconButton(
                    icon = Icons.Outlined.Add,
                    contentDescription = "New chat",
                    onClick = { viewModel.startNewChat() }
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Compact execution mode switcher
        ModeSelectorRow(
            selected = settings.performanceMode,
            onSelect = viewModel::selectMode
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Loading progress banner
        AnimatedVisibility(visible = loadState.isLoading, enter = fadeIn(), exit = fadeOut()) {
            AnimatedProgressCard(
                title = "Loading Local Model",
                detail = loadState.message,
                progress = loadState.progress,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        // Error or thermal banner
        val alertText = errorBanner ?: telemetry.thermalWarningMessage
        AnimatedVisibility(visible = !alertText.isNullOrBlank()) {
            GlassCard(
                accentBorder = LilTorchColors.Rose.copy(alpha = 0.5f),
                contentPadding = 10,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = alertText.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = LilTorchColors.Rose,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = viewModel::clearError, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = "Dismiss", tint = LilTorchColors.Rose, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        // Message list
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (messages.isEmpty() && !isGenerating) {
                item {
                    EmptyChatState(
                        onQuickPrompt = { composerText = it }
                    )
                }
            }

            items(messages, key = { it.id }) { msg ->
                val isLastAssistant = msg.role == MessageRole.ASSISTANT && msg.id == messages.lastOrNull()?.id
                AnimatedVisibility(
                    visible = true,
                    enter = if (reducedMotion) fadeIn() else fadeIn() + slideInVertically(initialOffsetY = { it / 5 })
                ) {
                    MessageBubble(
                        message = msg,
                        showRegenerate = isLastAssistant && !isGenerating,
                        onEdit = {
                            editingMessage = msg
                            editDraft = msg.content
                        },
                        onRegenerate = viewModel::regenerateLastResponse
                    )
                }
            }

            if (isGenerating) {
                item(key = "streaming") {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(0.95f),
                        accentBorder = LilTorchColors.Indigo.copy(alpha = 0.50f),
                        contentPadding = 14
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(bottom = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.LocalFireDepartment,
                                contentDescription = null,
                                tint = LilTorchColors.Periwinkle,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "LilTorch AI",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            StatusPill(
                                label = "Streaming",
                                color = LilTorchColors.IndigoSoft,
                                showDot = true
                            )
                        }
                        if (streamingText.isEmpty()) {
                            AnimatedTypingDots()
                        } else {
                            MarkdownText(markdown = streamingText)
                        }
                    }
                }
            }
        }

        // Draft attachment tray above composer
        AttachmentTray(
            attachments = draftAttachments,
            onCancel = viewModel::cancelAttachment,
            onRetry = viewModel::retryAttachment,
            onRemove = viewModel::removeAttachment
        )

        // Composer bar
        val hasReadyAttachments = draftAttachments.any { it.status == AttachmentStatus.READY }
        val isProcessingAttachments = draftAttachments.any { it.isActive }
        var isInputFocused by remember { mutableStateOf(false) }

        fun submitComposer() {
            if (!isProcessingAttachments && !isGenerating && (composerText.isNotBlank() || hasReadyAttachments)) {
                val prompt = composerText
                composerText = ""
                viewModel.sendMessage(prompt)
            }
        }

        GlassCard(
            contentPadding = 8,
            accentBorder = if (isInputFocused) LilTorchColors.Indigo.copy(alpha = 0.55f) else surfaceExtras.hairlineBorder,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom
            ) {
                ComposerAttachButton(
                    onClick = { showAttachmentSheet = true },
                    enabled = !isGenerating,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 42.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f))
                        .border(
                            width = 1.25.dp,
                            color = if (isInputFocused) LilTorchColors.Periwinkle.copy(alpha = 0.78f)
                            else MaterialTheme.colorScheme.outline,
                            shape = RoundedCornerShape(18.dp)
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (composerText.isEmpty()) {
                        Text(
                            text = "Ask LilTorch offline…",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = composerText,
                        onValueChange = { composerText = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("composer_input")
                            .onFocusChanged { isInputFocused = it.isFocused },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(LilTorchColors.Periwinkle),
                        maxLines = 5,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Send
                        ),
                        keyboardActions = KeyboardActions(
                            onSend = { submitComposer() }
                        )
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                val canSend = !isProcessingAttachments && (composerText.isNotBlank() || hasReadyAttachments)
                Box(
                    modifier = Modifier
                        .padding(bottom = 1.dp)
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                isGenerating -> Brush.linearGradient(listOf(LilTorchColors.Rose, LilTorchColors.Rose))
                                canSend -> Brush.linearGradient(listOf(LilTorchColors.Indigo, LilTorchColors.Violet))
                                else -> Brush.linearGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.surfaceVariant,
                                        MaterialTheme.colorScheme.surfaceVariant
                                    )
                                )
                            }
                        )
                        .clickable {
                            if (isGenerating) {
                                viewModel.stopGeneration()
                            } else {
                                submitComposer()
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isGenerating) Icons.Outlined.Stop else Icons.Outlined.Send,
                        contentDescription = if (isGenerating) "Stop generation" else "Send message",
                        tint = if (isGenerating || canSend) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }

    // Conversation History Sheet
    if (showHistorySheet) {
        ModalBottomSheet(onDismissRequest = { showHistorySheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Conversations", style = MaterialTheme.typography.titleLarge)
                if (conversations.isEmpty()) {
                    Text(
                        "No local conversations yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    conversations.forEach { conv ->
                        val selected = conv.id == activeConvId
                        GlassCard(
                            accentBorder = if (selected) LilTorchColors.Indigo else null,
                            contentPadding = 12,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.selectConversation(conv.id)
                                    showHistorySheet = false
                                }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = conv.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { viewModel.deleteConversation(conv.id) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete conversation", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    // Attachment Picker Bottom Sheet
    if (showAttachmentSheet) {
        AttachmentPickerSheet(
            settings = settings.attachments,
            onToggleKeepAttachments = viewModel::toggleKeepAttachments,
            onPickFiles = { filesPicker.launch(FileSignatureValidator.generalFileMimeTypes) },
            onPickDocuments = { documentsPicker.launch(FileSignatureValidator.documentMimeTypes) },
            onPickPhotos = {
                photosPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onPickSpreadsheets = { spreadsheetsPicker.launch(FileSignatureValidator.spreadsheetMimeTypes) },
            onDismiss = { showAttachmentSheet = false }
        )
    }

    // Edit & Resend Dialog
    editingMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { editingMessage = null },
            title = { Text("Edit & Resend") },
            text = {
                OutlinedTextField(
                    value = editDraft,
                    onValueChange = { editDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    maxLines = 5,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                        cursorColor = LilTorchColors.Periwinkle,
                        focusedBorderColor = LilTorchColors.Indigo,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    editingMessage = null
                    viewModel.editAndResend(msg, editDraft)
                }) {
                    Text("Resend")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingMessage = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun EmptyChatState(onQuickPrompt: (String) -> Unit) {
    val suggestions = listOf(
        "What is 17 plus 25?",
        "Write a Python expression to reverse a string s.",
        "Explain how RAM and storage differ in four short sentences."
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        dev.liltorch.mobile.ui.components.BrandEmblem(size = 64.dp, iconSize = 32.dp)
        Text("Offline AI, Ready", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Everything runs privately on your device.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))
        suggestions.forEach { prompt ->
            GlassCard(
                contentPadding = 14,
                accentBorder = LilTorchColors.Periwinkle.copy(alpha = 0.22f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onQuickPrompt(prompt) }
            ) {
                Text(prompt, style = MaterialTheme.typography.bodyMedium, color = LilTorchColors.PeriwinkleGlow)
            }
        }
    }
}

@Composable
private fun MessageBubble(
    message: ChatMessage,
    showRegenerate: Boolean,
    onEdit: () -> Unit,
    onRegenerate: () -> Unit
) {
    val isUser = message.role == MessageRole.USER
    val clipboard = LocalClipboardManager.current
    val surfaceExtras = LocalSurfaceExtras.current
    val bubbleShape = RoundedCornerShape(
        topStart = 20.dp,
        topEnd = 20.dp,
        bottomStart = if (isUser) 20.dp else 6.dp,
        bottomEnd = if (isUser) 6.dp else 20.dp
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 344.dp)
                .clip(bubbleShape)
                .background(
                    when {
                        message.isError -> Brush.linearGradient(
                            listOf(LilTorchColors.Rose.copy(alpha = 0.16f), LilTorchColors.Rose.copy(alpha = 0.10f))
                        )
                        isUser -> Brush.linearGradient(
                            listOf(LilTorchColors.Indigo, LilTorchColors.Violet)
                        )
                        else -> Brush.verticalGradient(
                            listOf(surfaceExtras.cardGradientTop, surfaceExtras.cardGradientBottom)
                        )
                    }
                )
                .then(
                    if (!isUser) {
                        Modifier.border(
                            1.dp,
                            if (message.isError) LilTorchColors.Rose.copy(alpha = 0.45f)
                            else surfaceExtras.hairlineBorder,
                            bubbleShape
                        )
                    } else {
                        Modifier.border(
                            1.dp,
                            LilTorchColors.Periwinkle.copy(alpha = 0.25f),
                            bubbleShape
                        )
                    }
                )
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            if (isUser) {
                Column {
                    MessageAttachmentsRow(attachments = message.attachments)
                    Text(text = message.content, style = MaterialTheme.typography.bodyLarge, color = Color.White)
                }
            } else {
                var showCitations by remember(message.id) { mutableStateOf(false) }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.LocalFireDepartment,
                            contentDescription = null,
                            tint = LilTorchColors.Periwinkle,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "LilTorch AI",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        StatusPill(
                            label = if (message.metrics?.usedOcrMode == true) "OCR Text" else "Offline",
                            color = if (message.metrics?.usedOcrMode == true) LilTorchColors.Violet else LilTorchColors.Emerald,
                            showDot = false
                        )
                    }
                    MarkdownText(markdown = message.content)
                    val cites = message.metrics?.citations.orEmpty()
                    if (cites.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { showCitations = !showCitations }
                        ) {
                            Text(
                                text = if (showCitations) "Hide sources (${cites.size})" else "Show sources (${cites.size})",
                                style = MaterialTheme.typography.labelSmall,
                                color = LilTorchColors.Periwinkle
                            )
                            Icon(
                                imageVector = Icons.Outlined.ExpandMore,
                                contentDescription = null,
                                tint = LilTorchColors.Periwinkle,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        AnimatedVisibility(visible = showCitations) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(surfaceExtras.codeBlockBackground)
                                    .border(1.dp, surfaceExtras.hairlineBorder, RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                message.metrics?.retrievalEngine?.let { eng ->
                                    Text(
                                        text = "Retrieved via $eng",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LilTorchColors.Emerald
                                    )
                                }
                                cites.forEach { cite ->
                                    Text(
                                        text = "• $cite",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LilTorchColors.DarkTextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (!isUser && message.metrics != null && message.metrics.tokensPerSecond > 0) {
                Text(
                    text = "%.1f tok/s • %s • TTFT %.0f ms".format(
                        message.metrics.tokensPerSecond,
                        message.metrics.backendUsed.ifBlank { "local" },
                        message.metrics.timeToFirstTokenMs
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 6.dp)
                )
            }
            IconButton(
                onClick = { clipboard.setText(AnnotatedString(message.content)) },
                modifier = Modifier.size(26.dp)
            ) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy message", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (isUser) {
                IconButton(onClick = onEdit, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Outlined.Edit, contentDescription = "Edit and resend", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (showRegenerate) {
                IconButton(onClick = onRegenerate, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Regenerate response", modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
