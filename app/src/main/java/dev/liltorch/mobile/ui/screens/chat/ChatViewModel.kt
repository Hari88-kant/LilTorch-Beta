package dev.liltorch.mobile.ui.screens.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.liltorch.mobile.LilTorchContainer
import dev.liltorch.mobile.data.local.ConversationEntity
import dev.liltorch.mobile.data.local.MessageEntity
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
        if (text.isEmpty() || container.coordinator.isGenerating.value) return

        generationJob = viewModelScope.launch {
            _errorBanner.value = null
            val currentSettings = container.settingsStore.current()
            val now = System.currentTimeMillis()

            val convId = _activeConversationId.value ?: UUID.randomUUID().toString().also { newId ->
                conversationDao.upsert(
                    ConversationEntity(
                        id = newId,
                        title = text.take(40),
                        modelId = currentSettings.activeModelId,
                        createdAtMs = now,
                        updatedAtMs = now
                    )
                )
                _activeConversationId.value = newId
            }

            val existing = messageDao.getForConversation(convId)
            if (existing.isEmpty()) {
                conversationDao.updateTitle(convId, text.take(42), now)
            } else {
                conversationDao.touch(convId, now)
            }

            val userMsg = ChatMessage(
                id = UUID.randomUUID().toString(),
                conversationId = convId,
                role = MessageRole.USER,
                content = text,
                createdAtMs = now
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
        val trimmedHistory = ContextBudgetManager.trimHistory(
            messages = fullHistory,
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
                        val assistantMsg = ChatMessage(
                            id = UUID.randomUUID().toString(),
                            conversationId = conversationId,
                            role = MessageRole.ASSISTANT,
                            content = content,
                            createdAtMs = System.currentTimeMillis(),
                            metrics = ev.metrics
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
