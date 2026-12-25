package dev.liltorch.mobile.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.liltorch.mobile.domain.model.BenchmarkRun
import dev.liltorch.mobile.domain.model.ChatMessage
import dev.liltorch.mobile.domain.model.Conversation
import dev.liltorch.mobile.domain.model.ExecutionBackend
import dev.liltorch.mobile.domain.model.GenerationMetrics
import dev.liltorch.mobile.domain.model.MessageRole
import dev.liltorch.mobile.domain.model.ModelRecord
import dev.liltorch.mobile.domain.model.PerformanceMode
import dev.liltorch.mobile.domain.model.VerificationStatus
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val entityJson = Json { ignoreUnknownKeys = true }

@Entity(tableName = "models")
data class ModelEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val fileName: String,
    val localPath: String,
    val format: String,
    val sizeBytes: Long,
    val sha256: String?,
    val expectedSha256: String?,
    val verificationStatus: String,
    val architecture: String?,
    val parameterCountLabel: String?,
    val quantization: String?,
    val trainedContextLength: Int?,
    val ggufVersion: Int?,
    val tensorCount: Long?,
    val chatTemplateHint: String?,
    val importedAtMs: Long
) {
    fun toDomain(): ModelRecord = ModelRecord(
        id = id,
        displayName = displayName,
        fileName = fileName,
        localPath = localPath,
        format = format,
        sizeBytes = sizeBytes,
        sha256 = sha256,
        expectedSha256 = expectedSha256,
        verificationStatus = runCatching { VerificationStatus.valueOf(verificationStatus) }
            .getOrDefault(VerificationStatus.UNVERIFIED),
        architecture = architecture,
        parameterCountLabel = parameterCountLabel,
        quantization = quantization,
        trainedContextLength = trainedContextLength,
        ggufVersion = ggufVersion,
        tensorCount = tensorCount,
        chatTemplateHint = chatTemplateHint,
        importedAtMs = importedAtMs
    )

    companion object {
        fun fromDomain(m: ModelRecord): ModelEntity = ModelEntity(
            id = m.id,
            displayName = m.displayName,
            fileName = m.fileName,
            localPath = m.localPath,
            format = m.format,
            sizeBytes = m.sizeBytes,
            sha256 = m.sha256,
            expectedSha256 = m.expectedSha256,
            verificationStatus = m.verificationStatus.name,
            architecture = m.architecture,
            parameterCountLabel = m.parameterCountLabel,
            quantization = m.quantization,
            trainedContextLength = m.trainedContextLength,
            ggufVersion = m.ggufVersion,
            tensorCount = m.tensorCount,
            chatTemplateHint = m.chatTemplateHint,
            importedAtMs = m.importedAtMs
        )
    }
}

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val modelId: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long
) {
    fun toDomain(): Conversation = Conversation(id, title, modelId, createdAtMs, updatedAtMs)

    companion object {
        fun fromDomain(c: Conversation): ConversationEntity =
            ConversationEntity(c.id, c.title, c.modelId, c.createdAtMs, c.updatedAtMs)
    }
}

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("conversationId")]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String,
    val content: String,
    val createdAtMs: Long,
    val isError: Boolean,
    val metricsJson: String?,
    val attachmentsJson: String? = null
) {
    fun toDomain(): ChatMessage = ChatMessage(
        id = id,
        conversationId = conversationId,
        role = runCatching { MessageRole.valueOf(role) }.getOrDefault(MessageRole.USER),
        content = content,
        createdAtMs = createdAtMs,
        isStreaming = false,
        isError = isError,
        metrics = metricsJson?.let { runCatching { entityJson.decodeFromString<GenerationMetrics>(it) }.getOrNull() },
        attachments = attachmentsJson?.let {
            runCatching { entityJson.decodeFromString<List<dev.liltorch.mobile.domain.model.ChatAttachment>>(it) }
                .getOrDefault(emptyList())
        } ?: emptyList()
    )

    companion object {
        fun fromDomain(m: ChatMessage): MessageEntity = MessageEntity(
            id = m.id,
            conversationId = m.conversationId,
            role = m.role.name,
            content = m.content,
            createdAtMs = m.createdAtMs,
            isError = m.isError,
            metricsJson = m.metrics?.let { entityJson.encodeToString(it) },
            attachmentsJson = m.attachments.takeIf { it.isNotEmpty() }?.let { entityJson.encodeToString(it) }
        )
    }
}

@Entity(tableName = "benchmarks")
data class BenchmarkEntity(
    @PrimaryKey val id: String,
    val modelName: String,
    val backend: String,
    val performanceMode: String,
    val cpuThreads: Int,
    val gpuLayers: Int,
    val contextSize: Int,
    val flashAttention: Boolean,
    val hexagonHmxDisabled: Boolean,
    val hexagonPowerMode: String,
    val hexagonOpPoll: Int,
    val tokensPerSecond: Double,
    val promptTokensPerSecond: Double,
    val timeToFirstTokenMs: Double,
    val generatedTokens: Int,
    val startBatteryTempC: Float?,
    val maxBatteryTempC: Float?,
    val batteryPercentStart: Int?,
    val batteryPercentEnd: Int?,
    val correctnessPassed: Boolean,
    val isReferenceTermux: Boolean,
    val notes: String,
    val timestampMs: Long
) {
    fun toDomain(): BenchmarkRun = BenchmarkRun(
        id = id,
        modelName = modelName,
        backend = runCatching { ExecutionBackend.valueOf(backend) }.getOrDefault(ExecutionBackend.CPU),
        performanceMode = runCatching { PerformanceMode.valueOf(performanceMode) }.getOrDefault(PerformanceMode.ADAPTIVE),
        cpuThreads = cpuThreads,
        gpuLayers = gpuLayers,
        contextSize = contextSize,
        flashAttention = flashAttention,
        hexagonHmxDisabled = hexagonHmxDisabled,
        hexagonPowerMode = hexagonPowerMode,
        hexagonOpPoll = hexagonOpPoll,
        tokensPerSecond = tokensPerSecond,
        promptTokensPerSecond = promptTokensPerSecond,
        timeToFirstTokenMs = timeToFirstTokenMs,
        generatedTokens = generatedTokens,
        startBatteryTempC = startBatteryTempC,
        maxBatteryTempC = maxBatteryTempC,
        batteryPercentStart = batteryPercentStart,
        batteryPercentEnd = batteryPercentEnd,
        correctnessPassed = correctnessPassed,
        isReferenceTermux = isReferenceTermux,
        notes = notes,
        timestampMs = timestampMs
    )

    companion object {
        fun fromDomain(b: BenchmarkRun): BenchmarkEntity = BenchmarkEntity(
            id = b.id,
            modelName = b.modelName,
            backend = b.backend.name,
            performanceMode = b.performanceMode.name,
            cpuThreads = b.cpuThreads,
            gpuLayers = b.gpuLayers,
            contextSize = b.contextSize,
            flashAttention = b.flashAttention,
            hexagonHmxDisabled = b.hexagonHmxDisabled,
            hexagonPowerMode = b.hexagonPowerMode,
            hexagonOpPoll = b.hexagonOpPoll,
            tokensPerSecond = b.tokensPerSecond,
            promptTokensPerSecond = b.promptTokensPerSecond,
            timeToFirstTokenMs = b.timeToFirstTokenMs,
            generatedTokens = b.generatedTokens,
            startBatteryTempC = b.startBatteryTempC,
            maxBatteryTempC = b.maxBatteryTempC,
            batteryPercentStart = b.batteryPercentStart,
            batteryPercentEnd = b.batteryPercentEnd,
            correctnessPassed = b.correctnessPassed,
            isReferenceTermux = b.isReferenceTermux,
            notes = b.notes,
            timestampMs = b.timestampMs
        )
    }
}
