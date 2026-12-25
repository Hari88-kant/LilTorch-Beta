package dev.liltorch.mobile.domain.imageint

import kotlinx.serialization.Serializable

@Serializable
data class OcrBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

@Serializable
data class OcrBlock(
    val text: String,
    val bounds: OcrBounds? = null,
    val languageHint: String? = null,
    val confidence: Float? = null
)

@Serializable
data class OcrResult(
    val sourceLabel: String,
    val pageNumber: Int? = null,
    val fullText: String,
    val blocks: List<OcrBlock> = emptyList(),
    val avgConfidence: Float? = null,
    val engineName: String = "Google ML Kit Text Recognition (bundled offline Latin)",
    val elapsedMs: Long = 0L,
    val qualityNote: String = "OCR-based analysis (text only — does not interpret non-text visual content)."
)

@Serializable
data class ReceiptFields(
    val vendor: String? = null,
    val date: String? = null,
    val total: String? = null,
    val tax: String? = null,
    val currencySymbol: String? = null,
    val lineCount: Int = 0
)

@Serializable
enum class OcrPackStatus {
    BUNDLED_OFFLINE,
    OPTIONAL_NOT_BUNDLED,
    EVALUATION_REQUIRED
}

@Serializable
data class OcrLanguagePack(
    val id: String,
    val displayName: String,
    val engine: String,
    val status: OcrPackStatus,
    val approxSizeMb: Int,
    val notes: String
)

object OcrLanguageRegistry {
    val packs: List<OcrLanguagePack> = listOf(
        OcrLanguagePack(
            id = "latin_mlkit",
            displayName = "Latin / English (Bundled)",
            engine = "ML Kit v16.0.1 (on-device)",
            status = OcrPackStatus.BUNDLED_OFFLINE,
            approxSizeMb = 4,
            notes = "Fully offline bundled model; zero network download needed."
        ),
        OcrLanguagePack(
            id = "tamil_tesseract_eval",
            displayName = "Tamil (Tesseract Evaluation)",
            engine = "Tesseract OCR + tam.traineddata",
            status = OcrPackStatus.EVALUATION_REQUIRED,
            approxSizeMb = 14,
            notes = "Not bundled in base APK. Candidate path: tess4android/Tesseract with verified Apache-2.0 tam.traineddata (fast/best) after physical-device accuracy, RAM, and latency benchmarks."
        ),
        OcrLanguagePack(
            id = "devanagari_mlkit_opt",
            displayName = "Devanagari (Hindi/Marathi)",
            engine = "ML Kit Devanagari (optional module)",
            status = OcrPackStatus.OPTIONAL_NOT_BUNDLED,
            approxSizeMb = 6,
            notes = "Optional future pack; requires explicit user opt-in and APK size review."
        )
    )
}
