package dev.liltorch.mobile.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class AttachmentCategory(val label: String) {
    FILE("File"),
    DOCUMENT("Document"),
    PHOTO("Photo"),
    SPREADSHEET("Spreadsheet")
}

@Serializable
enum class AttachmentStatus(val label: String) {
    QUEUED("Queued"),
    VALIDATING("Validating"),
    COPYING("Copying"),
    READY("Ready"),
    CANCELLED("Cancelled"),
    FAILED("Failed")
}

/**
 * Configurable security and memory limits for local file attachments.
 * Conservative defaults prevent OOM pressure on 8 GB phones running 3B models.
 */
@Serializable
data class AttachmentSettings(
    val maxFilesPerMessage: Int = 5,
    val maxSingleFileSizeMb: Int = 10,
    val maxTotalSizeMb: Int = 25,
    val keepAttachmentsOnDevice: Boolean = false,
    val maxExtractedTextChars: Int = 4096,
    val tempRetentionHours: Int = 24
) {
    val maxSingleFileBytes: Long get() = maxSingleFileSizeMb.coerceIn(1, 100) * 1024L * 1024L
    val maxTotalBytes: Long get() = maxTotalSizeMb.coerceIn(1, 250) * 1024L * 1024L
}

@Serializable
data class ChatAttachment(
    val id: String,
    val sourceUri: String,
    val displayName: String,
    val mimeType: String,
    val detectedFormat: String,
    val category: AttachmentCategory,
    val sizeBytes: Long,
    val localPath: String? = null,
    val thumbnailPath: String? = null,
    val sha256: String? = null,
    val status: AttachmentStatus = AttachmentStatus.QUEUED,
    val progress: Float = 0f,
    val errorMessage: String? = null,
    val isTemporary: Boolean = true,
    val uriPermissionPersisted: Boolean = false,
    val extractedTextPreview: String? = null,
    val docStageLabel: String? = null,
    val indexedChunkCount: Int = 0,
    val ocrConfidence: Float? = null,
    val isOcrBased: Boolean = false,
    val warningNote: String? = null,
    val spreadsheetSummary: String? = null,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    val isActive: Boolean
        get() = status == AttachmentStatus.QUEUED ||
            status == AttachmentStatus.VALIDATING ||
            status == AttachmentStatus.COPYING
}
