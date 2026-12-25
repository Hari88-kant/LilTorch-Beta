package dev.liltorch.mobile.domain.docint

import kotlinx.serialization.Serializable

@Serializable
enum class DocSourceType(val label: String) {
    PDF("PDF"),
    DOCX("DOCX"),
    XLSX("XLSX"),
    CSV("CSV"),
    TSV("TSV"),
    TXT("TXT"),
    MARKDOWN("Markdown"),
    IMAGE_OCR("Image OCR")
}

@Serializable
enum class DocProcessingStage(val label: String) {
    IDLE("Idle"),
    PARSING("Parsing"),
    OCR_FALLBACK("OCR"),
    CHUNKING("Chunking"),
    INDEXING("Indexing"),
    READY("Indexed"),
    FAILED("Failed")
}

@Serializable
data class DocumentChunk(
    val id: String,
    val documentId: String,
    val documentName: String,
    val sourceType: DocSourceType,
    val chunkIndex: Int,
    val text: String,
    val citationLabel: String,
    val pageNumber: Int? = null,
    val heading: String? = null,
    val paragraphIndex: Int? = null,
    val sheetName: String? = null,
    val cellRange: String? = null,
    val hasCachedFormula: Boolean = false,
    val ocrConfidence: Float? = null
)

@Serializable
enum class SpreadsheetCellType {
    STRING,
    NUMBER,
    BOOLEAN,
    FORMULA_CACHED,
    EMPTY
}

@Serializable
data class SpreadsheetCell(
    val sheetName: String,
    val rowNumber: Int,
    val columnIndex: Int,
    val cellRef: String,
    val rawValue: String,
    val formula: String? = null,
    val isCachedFormulaResult: Boolean = false,
    val type: SpreadsheetCellType = SpreadsheetCellType.EMPTY
) {
    val numericValue: Double? get() = rawValue.replace(",", "").trim().toDoubleOrNull()
}

@Serializable
data class SpreadsheetRow(
    val rowNumber: Int,
    val cells: List<SpreadsheetCell>
)

@Serializable
data class SpreadsheetTable(
    val sheetName: String,
    val headers: List<String>,
    val rows: List<SpreadsheetRow>,
    val totalRowsScanned: Int,
    val hasCachedFormulas: Boolean = false,
    val truncated: Boolean = false
)

@Serializable
enum class AggregateOp { SUM, AVG, MIN, MAX, COUNT }

@Serializable
enum class FilterOp { EQUALS, CONTAINS, GT, GTE, LT, LTE }

@Serializable
data class AggregateResult(
    val sheetName: String,
    val columnName: String,
    val operation: AggregateOp,
    val value: Double,
    val matchedRowCount: Int,
    val numericCount: Int,
    val usedCachedFormulaValues: Boolean,
    val disclosure: String
)

@Serializable
data class GroupedAggregateRow(
    val groupKey: String,
    val count: Int,
    val value: Double
)

@Serializable
data class SpreadsheetQueryResult(
    val sheetName: String,
    val headers: List<String>,
    val sampleRows: List<List<String>>,
    val summary: String,
    val usedCachedFormulaValues: Boolean = false
)

@Serializable
data class ParsedDocument(
    val documentId: String,
    val documentName: String,
    val sourceType: DocSourceType,
    val chunks: List<DocumentChunk>,
    val spreadsheetTables: List<SpreadsheetTable> = emptyList(),
    val pageCount: Int = 0,
    val scannedPageNumbers: List<Int> = emptyList(),
    val isPasswordProtected: Boolean = false,
    val parseTimeMs: Long = 0L,
    val warnings: List<String> = emptyList()
)

@Serializable
data class RetrievedEvidence(
    val chunks: List<DocumentChunk>,
    val formattedUntrustedBlock: String,
    val citations: List<String>,
    val insufficientEvidence: Boolean,
    val retrievalEngine: String
)

@Serializable
data class DocumentResourceLimits(
    val maxUncompressedEntryBytes: Long = 20L * 1024L * 1024L,
    val maxTotalUncompressedBytes: Long = 50L * 1024L * 1024L,
    val maxArchiveEntries: Int = 1000,
    val maxPdfPages: Int = 150,
    val maxSpreadsheetRowsPerSheet: Int = 5000,
    val maxSpreadsheetCols: Int = 64,
    val maxSharedStrings: Int = 50_000,
    val maxChunkChars: Int = 900,
    val minCharsForTextPdfPage: Int = 25
)
