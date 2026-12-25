package dev.liltorch.mobile.data.docint

import dev.liltorch.mobile.domain.docint.DocSourceType
import dev.liltorch.mobile.domain.docint.DocumentChunk
import dev.liltorch.mobile.domain.docint.DocumentResourceLimits
import dev.liltorch.mobile.domain.docint.ParsedDocument
import dev.liltorch.mobile.domain.docint.SpreadsheetCell
import dev.liltorch.mobile.domain.docint.SpreadsheetCellType
import dev.liltorch.mobile.domain.docint.SpreadsheetRow
import dev.liltorch.mobile.domain.docint.SpreadsheetTable
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.util.UUID

/**
 * Streaming parsers for CSV, TSV, TXT, and Markdown files preserving line/row/heading references.
 */
object TextAndCsvParser {

    fun parseCsvOrTsv(
        file: File,
        documentId: String,
        documentName: String,
        delimiter: Char,
        sourceType: DocSourceType,
        limits: DocumentResourceLimits = DocumentResourceLimits()
    ): ParsedDocument {
        val started = System.currentTimeMillis()
        val headers = mutableListOf<String>()
        val rows = mutableListOf<SpreadsheetRow>()
        val chunks = mutableListOf<DocumentChunk>()
        val windowBuf = StringBuilder()
        var windowStartRow = 1
        var rowNumber = 0
        var truncated = false
        var chunkIdx = 0

        BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8), 32 * 1024).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                rowNumber++
                val fields = splitDelimitedLine(line, delimiter).take(limits.maxSpreadsheetCols)
                if (rowNumber == 1) {
                    headers.addAll(fields.mapIndexed { i, v -> v.trim().ifEmpty { "Col${i + 1}" } })
                    windowStartRow = 2
                    continue
                }
                if (rows.size >= limits.maxSpreadsheetRowsPerSheet) {
                    truncated = true
                    break
                }
                val cells = fields.mapIndexed { colIdx, raw ->
                    val trimmed = raw.trim()
                    val type = when {
                        trimmed.isEmpty() -> SpreadsheetCellType.EMPTY
                        trimmed.replace(",", "").toDoubleOrNull() != null -> SpreadsheetCellType.NUMBER
                        trimmed.equals("true", true) || trimmed.equals("false", true) -> SpreadsheetCellType.BOOLEAN
                        else -> SpreadsheetCellType.STRING
                    }
                    SpreadsheetCell(
                        sheetName = documentName,
                        rowNumber = rowNumber,
                        columnIndex = colIdx,
                        cellRef = "${columnLetter(colIdx)}$rowNumber",
                        rawValue = trimmed,
                        type = type
                    )
                }
                rows += SpreadsheetRow(rowNumber = rowNumber, cells = cells)
                val lineSummary = "R$rowNumber: " + cells.joinToString(" | ") { cell ->
                    val h = headers.getOrElse(cell.columnIndex) { idx -> "C${idx + 1}" }
                    "$h=${cell.rawValue}"
                }
                if (windowBuf.length + lineSummary.length > limits.maxChunkChars && windowBuf.isNotEmpty()) {
                    chunks += DocumentChunk(
                        id = UUID.randomUUID().toString(),
                        documentId = documentId,
                        documentName = documentName,
                        sourceType = sourceType,
                        chunkIndex = chunkIdx++,
                        text = windowBuf.toString().trim(),
                        citationLabel = "$documentName • Rows $windowStartRow–${rowNumber - 1}",
                        sheetName = documentName,
                        cellRange = "R$windowStartRow:R${rowNumber - 1}"
                    )
                    windowBuf.clear()
                    windowStartRow = rowNumber
                }
                windowBuf.appendLine(lineSummary)
            }
        }

        if (windowBuf.isNotEmpty()) {
            chunks += DocumentChunk(
                id = UUID.randomUUID().toString(),
                documentId = documentId,
                documentName = documentName,
                sourceType = sourceType,
                chunkIndex = chunkIdx,
                text = windowBuf.toString().trim(),
                citationLabel = "$documentName • Rows $windowStartRow–$rowNumber",
                sheetName = documentName,
                cellRange = "R$windowStartRow:R$rowNumber"
            )
        }

        val table = SpreadsheetTable(
            sheetName = documentName,
            headers = headers,
            rows = rows,
            totalRowsScanned = rowNumber,
            hasCachedFormulas = false,
            truncated = truncated
        )
        val warnings = if (truncated) {
            listOf("Spreadsheet truncated at ${limits.maxSpreadsheetRowsPerSheet} data rows to protect device RAM.")
        } else emptyList()

        return ParsedDocument(
            documentId = documentId,
            documentName = documentName,
            sourceType = sourceType,
            chunks = chunks,
            spreadsheetTables = if (headers.isNotEmpty()) listOf(table) else emptyList(),
            parseTimeMs = System.currentTimeMillis() - started,
            warnings = warnings
        )
    }

    fun parseTextOrMarkdown(
        file: File,
        documentId: String,
        documentName: String,
        isMarkdown: Boolean,
        limits: DocumentResourceLimits = DocumentResourceLimits()
    ): ParsedDocument {
        val started = System.currentTimeMillis()
        val sourceType = if (isMarkdown) DocSourceType.MARKDOWN else DocSourceType.TXT
        val chunks = mutableListOf<DocumentChunk>()
        val buf = StringBuilder()
        var currentHeading: String? = null
        var chunkStartLine = 1
        var lineNum = 0
        var chunkIdx = 0

        fun flush(endLine: Int) {
            val content = buf.toString().trim()
            if (content.isNotEmpty()) {
                val label = buildString {
                    append(documentName)
                    if (!currentHeading.isNullOrBlank()) append(" • ").append(currentHeading)
                    append(" • L$chunkStartLine–$endLine")
                }
                chunks += DocumentChunk(
                    id = UUID.randomUUID().toString(),
                    documentId = documentId,
                    documentName = documentName,
                    sourceType = sourceType,
                    chunkIndex = chunkIdx++,
                    text = content,
                    citationLabel = label,
                    heading = currentHeading,
                    paragraphIndex = chunkIdx
                )
            }
            buf.clear()
        }

        BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8), 32 * 1024).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                lineNum++
                val isHeading = isMarkdown && line.trimStart().startsWith("#")
                if (isHeading) {
                    flush(lineNum - 1)
                    currentHeading = line.trimStart().trimStart('#').trim().take(80)
                    chunkStartLine = lineNum
                }
                if (buf.length + line.length + 1 > limits.maxChunkChars && buf.isNotEmpty()) {
                    flush(lineNum - 1)
                    chunkStartLine = lineNum
                }
                buf.appendLine(line)
                if (chunks.size >= 400) break
            }
        }
        flush(lineNum)

        return ParsedDocument(
            documentId = documentId,
            documentName = documentName,
            sourceType = sourceType,
            chunks = chunks,
            parseTimeMs = System.currentTimeMillis() - started
        )
    }

    /**
     * Quote-aware RFC 4180 delimiter splitter (no regex backtracking).
     */
    fun splitDelimitedLine(line: String, delimiter: Char): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == delimiter && !inQuotes -> {
                    result += current.toString()
                    current.clear()
                }
                else -> current.append(ch)
            }
            i++
        }
        result += current.toString()
        return result
    }

    fun columnLetter(index: Int): String {
        var n = index
        val sb = StringBuilder()
        do {
            sb.insert(0, ('A'.code + (n % 26)).toChar())
            n = (n / 26) - 1
        } while (n >= 0)
        return sb.toString()
    }
}
