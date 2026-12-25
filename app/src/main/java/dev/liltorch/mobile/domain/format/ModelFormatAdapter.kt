package dev.liltorch.mobile.domain.format

import java.io.File

data class ParsedModelMetadata(
    val format: String,
    val architecture: String? = null,
    val modelName: String? = null,
    val parameterCountLabel: String? = null,
    val quantization: String? = null,
    val trainedContextLength: Int? = null,
    val formatVersion: Int? = null,
    val tensorCount: Long? = null,
    val chatTemplateHint: String? = null
)

/**
 * Extensible model format adapter interface so LilTorch can support future local model formats
 * (e.g., LiteRT, ONNX Runtime GenAI, ExecuTorch) without modifying UI or storage layers.
 */
interface ModelFormatAdapter {
    val formatId: String
    val supportedExtensions: Set<String>

    fun canHandle(fileName: String): Boolean =
        supportedExtensions.any { fileName.lowercase().endsWith(it) }

    fun parseMetadata(file: File): Result<ParsedModelMetadata>
}

object ModelFormatRegistry {
    private val adapters: List<ModelFormatAdapter> = listOf(
        GgufModelFormatAdapter()
    )

    fun supportedFormats(): List<String> = adapters.map { it.formatId }

    fun adapterFor(fileName: String): ModelFormatAdapter? =
        adapters.firstOrNull { it.canHandle(fileName) }
}
