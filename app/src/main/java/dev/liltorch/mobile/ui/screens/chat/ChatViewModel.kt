package dev.liltorch.mobile.ui.screens.chat

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.liltorch.mobile.LilTorchContainer
import dev.liltorch.mobile.data.local.ConversationEntity
import dev.liltorch.mobile.data.local.MessageEntity
import dev.liltorch.mobile.data.imageint.ImageIntelligenceEngine
import dev.liltorch.mobile.data.imageint.ReceiptParser
import dev.liltorch.mobile.domain.docint.DocSourceType
import dev.liltorch.mobile.domain.docint.DocumentChunk
import dev.liltorch.mobile.domain.model.AttachmentCategory
import dev.liltorch.mobile.domain.model.AttachmentStatus
import dev.liltorch.mobile.domain.model.ChatAttachment
import dev.liltorch.mobile.domain.model.ChatMessage
import dev.liltorch.mobile.domain.model.Conversation
import dev.liltorch.mobile.domain.model.MessageRole
import dev.liltorch.mobile.domain.model.ModelRecord
import dev.liltorch.mobile.domain.model.PerformanceMode
import dev.liltorch.mobile.domain.runtime.ContextBudgetManager
import dev.liltorch.mobile.domain.runtime.EngineStreamEvent
import dev.liltorch.mobile.monitor.ThermalAction
import dev.liltorch.mobile.monitor.ThermalPolicyController
import kotlinx.coroutines.Job
import java.io.File
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

class ChatViewModel(
    private val container: LilTorchContainer
) : ViewModel() {

    private val conversationDao = container.database.conversationDao()
    private val messageDao = container.database.messageDao()

    val settings = container.settingsStore.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), dev.liltorch.mobile.domain.model.AppSettings())

    val models: StateFlow<List<ModelRecord>> = container.modelRepository.observeModels()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val conversations: StateFlow<List<Conversation>> = conversationDao.observeAll()
        .map { list -> list.map { it.toDomain() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    val messages: StateFlow<List<ChatMessage>> = _activeConversationId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList())
            else messageDao.observeForConversation(id).map { list -> list.map { it.toDomain() } }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val loadState = container.coordinator.loadState
    val isGenerating = container.coordinator.isGenerating
    val telemetry = container.telemetryMonitor.snapshot

    private val _streamingText = MutableStateFlow("")
    val streamingText: StateFlow<String> = _streamingText.asStateFlow()

    private val _errorBanner = MutableStateFlow<String?>(null)
    val errorBanner: StateFlow<String?> = _errorBanner.asStateFlow()

    private val _draftAttachments = MutableStateFlow<List<ChatAttachment>>(emptyList())
    val draftAttachments: StateFlow<List<ChatAttachment>> = _draftAttachments.asStateFlow()

    private val attachmentJobs = mutableMapOf<String, Job>()
    private val attachmentCategories = mutableMapOf<String, AttachmentCategory>()
    private var generationJob: Job? = null

    init {
        viewModelScope.launch {
            conversations.collect { list ->
                if (_activeConversationId.value == null && list.isNotEmpty()) {
                    _activeConversationId.value = list.first().id
                }
            }
        }
    }

    fun selectConversation(id: String) {
        if (container.coordinator.isGenerating.value) stopGeneration()
        _activeConversationId.value = id
        _errorBanner.value = null
    }

    fun startNewChat() {
        if (container.coordinator.isGenerating.value) stopGeneration()
        viewModelScope.launch {
            val id = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            conversationDao.upsert(
                ConversationEntity(id = id, title = "New Chat", modelId = settings.value.activeModelId, createdAtMs = now, updatedAtMs = now)
            )
            _activeConversationId.value = id
            _errorBanner.value = null
        }
    }

    fun deleteConversation(id: String) {
        viewModelScope.launch {
            val msgs = messageDao.getForConversation(id).map { it.toDomain() }
            msgs.forEach { msg ->
                msg.attachments.forEach { att ->
                    container.attachmentStorage.deleteAttachmentFiles(att)
                    container.documentIntelligence.removeDocument(att.id)
                }
            }
            conversationDao.deleteById(id)
            if (_activeConversationId.value == id) {
                _activeConversationId.value = null
            }
        }
    }

    fun selectMode(mode: PerformanceMode) {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(performanceMode = mode) }
        }
    }

    fun toggleKeepAttachments(keep: Boolean) {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(attachments = it.attachments.copy(keepAttachmentsOnDevice = keep)) }
        }
    }

    fun addAttachments(uris: List<Uri>, category: AttachmentCategory) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val attachSettings = container.settingsStore.current().attachments
            val current = _draftAttachments.value
            val remainingSlots = (attachSettings.maxFilesPerMessage - current.size).coerceAtLeast(0)
            if (remainingSlots == 0) {
                _errorBanner.value = "Attachment limit reached (max ${attachSettings.maxFilesPerMessage} files per message)."
                return@launch
            }
            val accepted = uris.take(remainingSlots)
            if (accepted.size < uris.size) {
                _errorBanner.value = "Only ${accepted.size} file(s) added (limit: ${attachSettings.maxFilesPerMessage} per message)."
            }
            val currentTotalBytes = current.filter { it.status == AttachmentStatus.READY }.sumOf { it.sizeBytes }
            if (currentTotalBytes >= attachSettings.maxTotalBytes) {
                _errorBanner.value = "Total attachment size limit reached (${attachSettings.maxTotalSizeMb} MB)."
                return@launch
            }

            accepted.forEach { uri ->
                val id = UUID.randomUUID().toString()
                val draft = ChatAttachment(
                    id = id,
                    sourceUri = uri.toString(),
                    displayName = "Preparing…",
                    mimeType = "application/octet-stream",
                    detectedFormat = category.label.uppercase(),
                    category = category,
                    sizeBytes = 0L,
                    status = AttachmentStatus.QUEUED,
                    progress = 0.05f,
                    isTemporary = !attachSettings.keepAttachmentsOnDevice
                )
                attachmentCategories[id] = category
                _draftAttachments.update { it + draft }
                launchAttachmentProcessing(draft, category)
            }
        }
    }

    fun cancelAttachment(id: String) {
        attachmentJobs.remove(id)?.cancel()
    }

    fun retryAttachment(id: String) {
        val existing = _draftAttachments.value.firstOrNull { it.id == id } ?: return
        val category = attachmentCategories[id] ?: existing.category
        attachmentJobs.remove(id)?.cancel()
        val reset = existing.copy(status = AttachmentStatus.QUEUED, progress = 0.05f, errorMessage = null)
        updateDraft(reset)
        launchAttachmentProcessing(reset, category)
    }

    fun removeAttachment(id: String) {
        attachmentJobs.remove(id)?.cancel()
        attachmentCategories.remove(id)
        val removed = _draftAttachments.value.firstOrNull { it.id == id }
        _draftAttachments.update { list -> list.filterNot { it.id == id } }
        if (removed != null) {
            viewModelScope.launch {
                container.attachmentStorage.deleteAttachmentFiles(removed)
                container.documentIntelligence.removeDocument(removed.id)
            }
        }
    }

    private fun launchAttachmentProcessing(draft: ChatAttachment, category: AttachmentCategory) {
        val job = viewModelScope.launch {
            val attachSettings = container.settingsStore.current().attachments
            val result = container.attachmentProcessor.process(
                draft = draft,
                requestedCategory = category,
                settings = attachSettings,
                keepAttachment = attachSettings.keepAttachmentsOnDevice,
                onUpdate = { updated -> updateDraft(updated) }
            )
            // Enforce aggregate total size across all ready attachments
            if (result.status == AttachmentStatus.READY) {
                val totalReady = _draftAttachments.value
                    .filter { it.status == AttachmentStatus.READY }
                    .sumOf { it.sizeBytes }
                if (totalReady > attachSettings.maxTotalBytes) {
                    container.attachmentStorage.deleteAttachmentFiles(result)
                    updateDraft(
                        result.copy(
                            localPath = null,
                            thumbnailPath = null,
                            extractedTextPreview = null,
                            status = AttachmentStatus.FAILED,
                            errorMessage = "Exceeds ${attachSettings.maxTotalSizeMb} MB total limit."
                        )
                    )
                    return@launch
                }

                // Run offline Document Intelligence or Image Intelligence (OCR)
                val localFile = result.localPath?.let { File(it) }
                if (localFile != null && localFile.exists()) {
                    runCatching {
                        if (result.category == AttachmentCategory.PHOTO) {
                            updateDraft(result.copy(docStageLabel = "Running offline OCR…"))
                            val ocr = container.imageIntelligence.recognizeFile(localFile, result.displayName)
                            val receipt = ReceiptParser.parse(ocr.fullText)
                            val receiptLine = if (receipt.total != null) "\n" + ReceiptParser.formatSummary(receipt) else ""
                            val combined = if (ocr.fullText.isNotBlank()) {
                                ImageIntelligenceEngine.formatOcrNoticeForLlm(ocr) + receiptLine
                            } else {
                                "[OCR found no readable text in ${result.displayName}]"
                            }
                            val chunk = DocumentChunk(
                                id = UUID.randomUUID().toString(),
                                documentId = result.id,
                                documentName = result.displayName,
                                sourceType = DocSourceType.IMAGE_OCR,
                                chunkIndex = 0,
                                text = combined,
                                citationLabel = "${result.displayName} • OCR (text only)",
                                ocrConfidence = ocr.avgConfidence
                            )
                            container.documentIndexStore.indexChunks(result.id, listOf(chunk))
                            updateDraft(
                                result.copy(
                                    docStageLabel = if (ocr.fullText.isNotBlank()) "OCR Ready (${ocr.blocks.size} blocks)" else "OCR: No text",
                                    indexedChunkCount = 1,
                                    ocrConfidence = ocr.avgConfidence,
                                    isOcrBased = true,
                                    extractedTextPreview = combined.take(attachSettings.maxExtractedTextChars),
                                    warningNote = "OCR-based analysis only (non-text visuals not seen by Qwen2.5-3B)."
                                )
                            )
                        } else {
                            val parsed = container.documentIntelligence.ingestFile(
                                file = localFile,
                                documentId = result.id,
                                documentName = result.displayName,
                                detectedFormat = result.detectedFormat,
                                onStage = { stage -> updateDraft(result.copy(docStageLabel = stage.label)) },
                                ocrPageBitmap = { bmp, pageNum ->
                                    val ocr = container.imageIntelligence.recognizeBitmap(bmp, "${result.displayName} p$pageNum", pageNum)
                                    ocr.fullText to ocr.avgConfidence
                                }
                            )
                            val sheetSummary = container.documentIntelligence.getSpreadsheetSummaries(result.id)
                                .joinToString("\n") { it.summary }
                                .takeIf { it.isNotBlank() }
                            val warnText = parsed.warnings.joinToString(" ").takeIf { it.isNotBlank() }
                            val stageLabel = when {
                                parsed.isPasswordProtected -> "Password-protected (unsupported)"
                                parsed.scannedPageNumbers.isNotEmpty() -> "Indexed ${parsed.chunks.size} chunks (${parsed.scannedPageNumbers.size} OCR)"
                                else -> "Indexed ${parsed.chunks.size} chunks"
                            }
                            updateDraft(
                                result.copy(
                                    docStageLabel = stageLabel,
                                    indexedChunkCount = parsed.chunks.size,
                                    isOcrBased = parsed.scannedPageNumbers.isNotEmpty(),
                                    spreadsheetSummary = sheetSummary,
                                    warningNote = warnText
                                )
                            )
                        }
                    }.onFailure { err ->
                        updateDraft(
                            result.copy(
                                docStageLabel = "Index skipped",
                                warningNote = "Local indexing warning: ${err.message}"
                            )
                        )
                    }
                }
            }
        }
        attachmentJobs[draft.id] = job
    }

    private fun updateDraft(updated: ChatAttachment) {
        _draftAttachments.update { list ->
            list.map { if (it.id == updated.id) updated else it }
        }
    }

    fun selectAndLoadModel(model: ModelRecord) {
        viewModelScope.launch {
            _errorBanner.value = null
            container.coordinator.loadModelAdaptive(model).onFailure { err ->
                _errorBanner.value = err.message
            }
        }
    }

    fun clearError() {
        _errorBanner.value = null
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        val drafts = _draftAttachments.value
        if (drafts.any { it.isActive }) {
            _errorBanner.value = "Wait for attachments to finish processing or cancel them before sending."
            return
        }
        val readyAttachments = drafts.filter { it.status == AttachmentStatus.READY }
        if ((text.isEmpty() && readyAttachments.isEmpty()) || container.coordinator.isGenerating.value) return

        val messageText = text.ifEmpty {
            "Attached ${readyAttachments.size} file(s): ${readyAttachments.joinToString(", ") { it.displayName }}"
        }

        // Remove failed/cancelled leftover drafts once user sends
        drafts.filter { it.status != AttachmentStatus.READY }.forEach { leftover ->
            container.attachmentStorage.deleteAttachmentFiles(leftover)
        }
        _draftAttachments.value = emptyList()
        attachmentCategories.clear()
        attachmentJobs.clear()

        generationJob = viewModelScope.launch {
            _errorBanner.value = null
            val currentSettings = container.settingsStore.current()
            val now = System.currentTimeMillis()

            val convId = _activeConversationId.value ?: UUID.randomUUID().toString().also { newId ->
                conversationDao.upsert(
                    ConversationEntity(
                        id = newId,
                        title = messageText.take(40),
                        modelId = currentSettings.activeModelId,
                        createdAtMs = now,
                        updatedAtMs = now
                    )
                )
                _activeConversationId.value = newId
            }

            val existing = messageDao.getForConversation(convId)
            if (existing.isEmpty()) {
                conversationDao.updateTitle(convId, messageText.take(42), now)
            } else {
                conversationDao.touch(convId, now)
            }

            val userMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                conversationId = convId,
                role = MessageRole.USER,
                content = messageText,
                createdAtMs = now,
                attachments = readyAttachments
            )
            messageDao.upsert(MessageEntity.fromDomain(userMsg))

            runInferenceTurn(convId)
        }
    }

    fun editAndResend(message: ChatMessage, updatedText: String) {
        val text = updatedText.trim()
        if (text.isEmpty() || message.role != MessageRole.USER) return
        if (container.coordinator.isGenerating.value) stopGeneration()

        generationJob = viewModelScope.launch {
            messageDao.deleteFromTimestamp(message.conversationId, message.createdAtMs)
            val edited = message.copy(content = text, createdAtMs = System.currentTimeMillis())
            messageDao.upsert(MessageEntity.fromDomain(edited))
            conversationDao.touch(message.conversationId, edited.createdAtMs)
            runInferenceTurn(message.conversationId)
        }
    }

    fun regenerateLastResponse() {
        val convId = _activeConversationId.value ?: return
        if (container.coordinator.isGenerating.value) stopGeneration()

        generationJob = viewModelScope.launch {
            val history = messageDao.getForConversation(convId).map { it.toDomain() }
            val lastAssistant = history.lastOrNull { it.role == MessageRole.ASSISTANT }
            if (lastAssistant != null) {
                messageDao.deleteById(lastAssistant.id)
            }
            runInferenceTurn(convId)
        }
    }

    fun stopGeneration() {
        container.inferenceEngine.cancelGeneration()
        generationJob?.cancel()
        generationJob = null
        container.coordinator.setGenerating(false)
        val partial = _streamingText.value
        val convId = _activeConversationId.value
        if (partial.isNotBlank() && convId != null) {
            viewModelScope.launch {
                messageDao.upsert(
                    MessageEntity.fromDomain(
                        ChatMessage(
                            id = UUID.randomUUID().toString(),
                            conversationId = convId,
                            role = MessageRole.ASSISTANT,
                            content = partial,
                            createdAtMs = System.currentTimeMillis()
                        )
                    )
                )
            }
        }
        _streamingText.value = ""
    }

    private suspend fun runInferenceTurn(conversationId: String) {
        val currentSettings = container.settingsStore.current()
        val teleBefore = container.telemetryMonitor.refresh()
        val baselineTemp = teleBefore.batteryTempC

        val thermalDecision = ThermalPolicyController.evaluateActiveRun(
            telemetry = teleBefore,
            policy = currentSettings.thermalPolicy,
            baselineBatteryTempC = baselineTemp,
            isBenchmark = false
        )
        if (thermalDecision.action == ThermalAction.PAUSE_GENERATION) {
            _errorBanner.value = thermalDecision.reason
            return
        }

        // Ensure model is loaded via LilTorch Adaptive Runtime at this safe boundary
        if (!container.inferenceEngine.currentState().isLoaded) {
            val targetModel = models.value.firstOrNull { it.id == currentSettings.activeModelId }
                ?: models.value.firstOrNull()
            if (targetModel == null) {
                _errorBanner.value = "Import a GGUF model in the Models tab to start offline inference."
                return
            }
            val loadRes = container.coordinator.loadModelAdaptive(targetModel)
            if (loadRes.isFailure) {
                _errorBanner.value = loadRes.exceptionOrNull()?.message ?: "Failed to load model."
                return
            }
        }

        val activeConfig = container.inferenceEngine.currentState().config ?: return
        val fullHistory = messageDao.getForConversation(conversationId).map { it.toDomain() }
        val allIndexedDocs = fullHistory.flatMap { it.attachments }.filter { it.indexedChunkCount > 0 }.distinctBy { it.id }
        val usedOcr = fullHistory.flatMap { it.attachments }.any { it.isOcrBased }
        val latestUserQuery = fullHistory.lastOrNull { it.role == MessageRole.USER }?.content.orEmpty()

        val retrieved = if (allIndexedDocs.isNotEmpty()) {
            val budget = (activeConfig.contextSize * 0.42).toInt().coerceIn(220, 900)
            container.documentIndexStore.retrieve(
                query = latestUserQuery,
                documentIds = allIndexedDocs.map { it.id },
                tokenBudget = budget,
                topK = 4
            )
        } else null

        val sheetStats = allIndexedDocs.mapNotNull { it.spreadsheetSummary }.takeIf { it.isNotEmpty() }
            ?.joinToString("\n")

        val expandedHistory = fullHistory.mapIndexed { idx, msg ->
            if (idx == fullHistory.lastIndex && msg.role == MessageRole.USER && (retrieved != null || sheetStats != null)) {
                val contextSb = StringBuilder()
                if (!sheetStats.isNullOrBlank()) {
                    contextSb.append("[Deterministic Spreadsheet Stats — cached formulas are NOT recalculated]\n")
                    contextSb.append(sheetStats).append("\n\n")
                }
                if (retrieved != null && retrieved.formattedUntrustedBlock.isNotBlank()) {
                    contextSb.append(retrieved.formattedUntrustedBlock).append("\n\n")
                }
                contextSb.append("User Question: ").append(msg.content)
                msg.copy(content = contextSb.toString())
            } else if (msg.attachments.isNotEmpty() && msg.attachments.any { it.indexedChunkCount == 0 }) {
                msg.copy(content = ContextBudgetManager.formatMessageWithAttachments(msg))
            } else msg
        }

        val trimmedHistory = ContextBudgetManager.trimHistory(
            messages = expandedHistory,
            systemPrompt = currentSettings.sampling.systemPrompt,
            contextLimitTokens = activeConfig.contextSize
        )

        container.coordinator.setGenerating(true)
        _streamingText.value = ""
        val sb = StringBuilder()

        try {
            container.inferenceEngine.streamChat(trimmedHistory, currentSettings.sampling, activeConfig).collect { ev ->
                val midTele = container.telemetryMonitor.refresh()
                val midThermal = ThermalPolicyController.evaluateActiveRun(
                    telemetry = midTele,
                    policy = currentSettings.thermalPolicy,
                    baselineBatteryTempC = baselineTemp,
                    isBenchmark = false
                )
                if (midThermal.action == ThermalAction.PAUSE_GENERATION) {
                    container.inferenceEngine.cancelGeneration()
                    _errorBanner.value = midThermal.reason
                    return@collect
                }

                when (ev) {
                    is EngineStreamEvent.Token -> {
                        sb.append(ev.text)
                        _streamingText.value = sb.toString()
                    }
                    is EngineStreamEvent.Completed -> {
                        val content = ev.fullText.ifBlank { sb.toString() }
                        val enrichedMetrics = ev.metrics.copy(
                            citations = retrieved?.citations.orEmpty(),
                            retrievalEngine = retrieved?.retrievalEngine,
                            usedOcrMode = usedOcr
                        )
                        val assistantMsg = ChatMessage(
                            id = UUID.randomUUID().toString(),
                            conversationId = conversationId,
                            role = MessageRole.ASSISTANT,
                            content = content,
                            createdAtMs = System.currentTimeMillis(),
                            metrics = enrichedMetrics
                        )
                        messageDao.upsert(MessageEntity.fromDomain(assistantMsg))
                        conversationDao.touch(conversationId, assistantMsg.createdAtMs)
                        container.telemetryMonitor.updateRuntimeState {
                            it.copy(
                                lastTps = ev.metrics.tokensPerSecond,
                                lastPromptTps = ev.metrics.promptTokensPerSecond,
                                lastTtftMs = ev.metrics.timeToFirstTokenMs,
                                contextUsedTokens = ev.metrics.contextUsedTokens,
                                contextLimitTokens = ev.metrics.contextLimitTokens,
                                activeBackend = activeConfig.backend,
                                thermalWarningMessage = if (midThermal.action == ThermalAction.WARN_REDUCE_WORKLOAD) midThermal.reason else null
                            )
                        }
                    }
                    is EngineStreamEvent.Error -> {
                        _errorBanner.value = ev.message
                        messageDao.upsert(
                            MessageEntity.fromDomain(
                                ChatMessage(
                                    id = UUID.randomUUID().toString(),
                                    conversationId = conversationId,
                                    role = MessageRole.ASSISTANT,
                                    content = ev.message,
                                    createdAtMs = System.currentTimeMillis(),
                                    isError = true
                                )
                            )
                        )
                    }
                }
            }
        } finally {
            container.coordinator.setGenerating(false)
            _streamingText.value = ""
        }
    }
}
