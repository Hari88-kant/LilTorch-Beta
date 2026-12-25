package dev.liltorch.mobile.data.docint

import android.graphics.Bitmap
import dev.liltorch.mobile.domain.docint.DocProcessingStage
import dev.liltorch.mobile.domain.docint.DocSourceType
import dev.liltorch.mobile.domain.docint.DocumentResourceLimits
import dev.liltorch.mobile.domain.docint.ParsedDocument
import dev.liltorch.mobile.domain.docint.SpreadsheetQueryResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Orchestrates fully offline document parsing, scanned-PDF OCR fallback, chunking,
 * private SQLite FTS indexing, and cached spreadsheet table summaries.
 */
class DocumentIntelligenceEngine(
    private val indexStore: DocumentIndexStore,
    private val limits: DocumentResourceLimits = DocumentResourceLimits()
) {
    // Keeps compact SpreadsheetQueryResult summaries per document ID (not unbounded raw DOMs)
    private val spreadsheetSummaries = ConcurrentHashMap<String, List<SpreadsheetQueryResult>>()

    fun getSpreadsheetSummaries(documentId: String): List<SpreadsheetQueryResult> =
        spreadsheetSummaries[documentId].orEmpty()

    suspend fun ingestFile(
        file: File,
        documentId: String,
        documentName: String,
        detectedFormat: String,
        onStage: (DocProcessingStage) -> Unit = {},
        ocrPageBitmap: (suspend (Bitmap, Int) -> Pair<String, Float?>)? = null
    ): ParsedDocument = withContext(Dispatchers.IO) {
        onStage(DocProcessingStage.PARSING)
        val parsed = when (detectedFormat.uppercase()) {
            "PDF" -> PdfDocumentExtractor.extract(
                file = file,
                documentId = documentId,
                documentName = documentName,
                limits = limits,
                ocrPageBitmap = if (ocrPageBitmap != null) { bmp, pageNum ->
                    onStage(DocProcessingStage.OCR_FALLBACK)
                    ocrPageBitmap(bmp, pageNum)
                } else null
            )
            "DOCX" -> DocxParser.parse(file, documentId, documentName, limits)
            "XLSX" -> XlsxParser.parse(file, documentId, documentName, limits)
            "CSV" -> TextAndCsvParser.parseCsvOrTsv(file, documentId, documentName, ',', DocSourceType.CSV, limits)
            "TSV" -> TextAndCsvParser.parseCsvOrTsv(file, documentId, documentName, '\t', DocSourceType.TSV, limits)
            "MD" -> TextAndCsvParser.parseTextOrMarkdown(file, documentId, documentName, isMarkdown = true, limits = limits)
            else -> TextAndCsvParser.parseTextOrMarkdown(file, documentId, documentName, isMarkdown = false, limits = limits)
        }

        if (parsed.spreadsheetTables.isNotEmpty()) {
            spreadsheetSummaries[documentId] = parsed.spreadsheetTables.map {
                SpreadsheetAnalytics.buildQuickSummary(it)
            }
        }

        if (parsed.chunks.isNotEmpty()) {
            onStage(DocProcessingStage.INDEXING)
            indexStore.indexChunks(documentId, parsed.chunks)
        }

        onStage(DocProcessingStage.READY)
        parsed
    }

    suspend fun removeDocument(documentId: String) {
        spreadsheetSummaries.remove(documentId)
        indexStore.deleteDocument(documentId)
    }

    suspend fun clearAll() {
        spreadsheetSummaries.clear()
        indexStore.clearAll()
    }
}
