package dev.liltorch.mobile.data.imageint

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dev.liltorch.mobile.domain.imageint.OcrBlock
import dev.liltorch.mobile.domain.imageint.OcrBounds
import dev.liltorch.mobile.domain.imageint.OcrResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Optimized offline Image Intelligence engine:
 * - Processes images sequentially under a Mutex to protect RAM alongside local LLM weights.
 * - Applies EXIF orientation correction before recognition.
 * - Uses bounded `inJustDecodeBounds` + `inSampleSize` decoding (max 1600px) and recycles promptly.
 * - Uses bundled offline Google ML Kit Text Recognition (Latin v16.0.1).
 * - Clearly labels outputs as OCR-based text analysis (Qwen2.5-3B is text-only).
 */
class ImageIntelligenceEngine {

    private val sequentialLock = Mutex()

    @Volatile
    private var recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun recognizeFile(
        imageFile: File,
        sourceLabel: String = imageFile.name,
        maxDimPx: Int = DEFAULT_MAX_OCR_DIM_PX
    ): OcrResult = sequentialLock.withLock {
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            val started = System.currentTimeMillis()
            val bitmap = decodeBoundedOrientedBitmap(imageFile, maxDimPx)
                ?: throw IllegalArgumentException("Could not decode image '$sourceLabel' (corrupt or unsupported).")
            try {
                runMlKit(bitmap, sourceLabel, pageNumber = null, startedMs = started)
            } finally {
                bitmap.recycle()
            }
        }
    }

    /**
     * Used directly for scanned PDF pages rendered one at a time by `PdfDocumentExtractor`.
     * Caller owns recycling of [bitmap].
     */
    suspend fun recognizeBitmap(
        bitmap: Bitmap,
        sourceLabel: String,
        pageNumber: Int? = null
    ): OcrResult = sequentialLock.withLock {
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            runMlKit(bitmap, sourceLabel, pageNumber, startedMs = System.currentTimeMillis())
        }
    }

    private suspend fun runMlKit(
        bitmap: Bitmap,
        sourceLabel: String,
        pageNumber: Int?,
        startedMs: Long
    ): OcrResult {
        val image = InputImage.fromBitmap(bitmap, 0)
        val visionText = recognizer.process(image).await()
        val blocks = visionText.textBlocks.map { block ->
            val rect = block.boundingBox
            val lineConfidences = block.lines.mapNotNull { line ->
                runCatching { line.confidence }.getOrNull()
            }.filter { it > 0f }
            val avgLineConf = lineConfidences.average().toFloat().takeIf { !it.isNaN() }
            OcrBlock(
                text = block.text,
                bounds = rect?.let { OcrBounds(it.left, it.top, it.right, it.bottom) },
                languageHint = block.recognizedLanguage.takeIf { it.isNotBlank() && it != "und" },
                confidence = avgLineConf
            )
        }
        val overallConf = blocks.mapNotNull { it.confidence }.average().toFloat().takeIf { !it.isNaN() }
        val elapsed = System.currentTimeMillis() - startedMs
        return OcrResult(
            sourceLabel = sourceLabel,
            pageNumber = pageNumber,
            fullText = visionText.text.trim(),
            blocks = blocks,
            avgConfidence = overallConf,
            elapsedMs = elapsed
        )
    }

    fun close() {
        runCatching { recognizer.close() }
    }

    /**
     * Decodes a file with bounded memory and applies EXIF orientation transforms.
     */
    private fun decodeBoundedOrientedBitmap(file: File, maxDimPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > maxDimPx * 2 || bounds.outHeight / sample > maxDimPx * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888 // ML Kit prefers ARGB_8888 for clean text edges
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null

        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f); matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f); matrix.preScale(-1f, 1f)
            }
        }

        val scale = minOf(
            maxDimPx.toFloat() / raw.width.coerceAtLeast(1),
            maxDimPx.toFloat() / raw.height.coerceAtLeast(1),
            1f
        )
        if (scale < 1f) matrix.postScale(scale, scale)

        if (matrix.isIdentity) return raw
        val transformed = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (transformed !== raw) raw.recycle()
        return transformed
    }

    companion object {
        const val DEFAULT_MAX_OCR_DIM_PX = 1600

        fun formatOcrNoticeForLlm(ocr: OcrResult): String {
            val confLabel = ocr.avgConfidence?.let { " • avg confidence %.0f%%".format(it * 100f) }.orEmpty()
            return "[OCR-based text extraction from ${ocr.sourceLabel}$confLabel — text only; non-text visual details are NOT visible to Qwen2.5-3B]\n${ocr.fullText}"
        }
    }
}
