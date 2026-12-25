package dev.liltorch.mobile.data.docint

import dev.liltorch.mobile.domain.docint.DocSourceType
import dev.liltorch.mobile.domain.docint.DocumentChunk
import dev.liltorch.mobile.domain.docint.DocumentResourceLimits
import dev.liltorch.mobile.domain.docint.ParsedDocument
import dev.liltorch.mobile.domain.docint.SpreadsheetCell
import dev.liltorch.mobile.domain.docint.SpreadsheetCellType
import dev.liltorch.mobile.domain.docint.SpreadsheetRow
import dev.liltorch.mobile.domain.docint.SpreadsheetTable
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

/**
 * Bounded streaming OOXML XLSX parser (row-by-row SAX, never loads entire workbook DOM).
 * - Preserves sheet name, row number, cell reference (e.g. B4), and cell type.
 * - Explicitly distinguishes formulas (`<f>`) from cached values (`<v>`).
 * - Never executes macros or follows external workbook links.
 */
object XlsxParser {

    private data class SheetRef(val name: String, val rId: String, val targetPath: String)

    fun parse(
        file: File,
        documentId: String,
        documentName: String,
        limits: DocumentResourceLimits = DocumentResourceLimits()
    ): ParsedDocument {
        val started = System.currentTimeMillis()
        val tables = mutableListOf<SpreadsheetTable>()
        val chunks = mutableListOf<DocumentChunk>()
        val warnings = mutableListOf<String>()

        ZipFile(file).use { zip ->
            val archiveErr = SafeArchiveGuard.validateArchive(zip, limits)
            if (archiveErr != null) throw IllegalArgumentException(archiveErr)

            if (zip.entries().asSequence().any { SafeArchiveGuard.isMacroOrUnsafePayload(it.name) }) {
                warnings += "Macro/embedded payload(s) detected and skipped."
            }
            if (zip.entries().asSequence().any { it.name.lowercase().startsWith("xl/externallinks/") }) {
                warnings += "External workbook links detected and ignored (offline mode)."
            }

            val remainingBudget = longArrayOf(limits.maxTotalUncompressedBytes)
            val parser = SafeArchiveGuard.createSafeSaxParser()

            // 1. Parse workbook relationships (internal targets only)
            val relsMap = mutableMapOf<String, String>()
            zip.getEntry("xl/_rels/workbook.xml.rels")?.let { entry ->
                SafeArchiveGuard.openBoundedEntry(zip, entry, limits.maxUncompressedEntryBytes, remainingBudget).use { stream ->
                    parser.parse(stream, object : DefaultHandler() {
                        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                            val tag = (localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':')).orEmpty()
                            if (tag == "Relationship") {
                                val mode = attributes?.getValue("TargetMode")
                                if (mode.equals("External", ignoreCase = true)) return
                                val id = attributes?.getValue("Id") ?: return
                                val target = attributes.getValue("Target")?.trimStart('/') ?: return
                                if (!SafeArchiveGuard.isSafeEntryName(target)) return
                                val resolved = if (target.startsWith("xl/")) target else "xl/$target"
                                relsMap[id] = resolved
                            }
                        }
                    })
                }
            }

            // 2. Parse sheet names from workbook.xml
            val sheetRefs = mutableListOf<SheetRef>()
            val wbEntry = zip.getEntry("xl/workbook.xml")
                ?: throw IllegalArgumentException("Invalid XLSX: missing xl/workbook.xml.")
            SafeArchiveGuard.openBoundedEntry(zip, wbEntry, limits.maxUncompressedEntryBytes, remainingBudget).use { stream ->
                parser.parse(stream, object : DefaultHandler() {
                    override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                        val tag = (localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':')).orEmpty()
                        if (tag == "sheet") {
                            val name = attributes?.getValue("name") ?: "Sheet${sheetRefs.size + 1}"
                            val rId = attributes?.getValue("r:id") ?: attributes?.getValue("id").orEmpty()
                            val path = relsMap[rId] ?: "xl/worksheets/sheet${sheetRefs.size + 1}.xml"
                            sheetRefs += SheetRef(name, rId, path)
                        }
                    }
                })
            }

            // 3. Parse shared strings (bounded)
            val sharedStrings = mutableListOf<String>()
            zip.getEntry("xl/sharedStrings.xml")?.let { entry ->
                SafeArchiveGuard.openBoundedEntry(zip, entry, limits.maxUncompressedEntryBytes, remainingBudget).use { stream ->
                    var inSi = false
                    var inT = false
                    val buf = StringBuilder()
                    parser.parse(stream, object : DefaultHandler() {
                        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                            val tag = (localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':')).orEmpty()
                            when (tag) {
                                "si" -> { inSi = true; buf.clear() }
                                "t" -> if (inSi) inT = true
                            }
                        }
                        override fun characters(ch: CharArray, start: Int, length: Int) {
                            if (inT && sharedStrings.size < limits.maxSharedStrings) buf.append(ch, start, length)
                        }
                        override fun endElement(uri: String?, localName: String?, qName: String?) {
                            val tag = (localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':')).orEmpty()
                            when (tag) {
                                "t" -> inT = false
                                "si" -> {
                                    if (sharedStrings.size < limits.maxSharedStrings) {
                                        sharedStrings += buf.toString()
                                    }
                                    inSi = false
                                }
                            }
                        }
                    })
                }
            }

            // 4. Stream each worksheet row-by-row
            var chunkIdx = 0
            sheetRefs.take(25).forEach { sheet ->
                val wsEntry = zip.getEntry(sheet.targetPath) ?: return@forEach
                val headers = mutableListOf<String>()
                val rows = mutableListOf<SpreadsheetRow>()
                var hasCachedFormulas = false
                var truncated = false
                var totalRows = 0
                val windowBuf = StringBuilder()
                var windowStartRow = 1

                SafeArchiveGuard.openBoundedEntry(zip, wsEntry, limits.maxUncompressedEntryBytes, remainingBudget).use { stream ->
                    parser.parse(stream, object : DefaultHandler() {
                        private var currentRowNum = 0
                        private var currentCells = mutableListOf<SpreadsheetCell>()
                        private var cellRef = ""
                        private var cellTypeAttr = ""
                        private var inV = false
                        private var inF = false
                        private var inInlineT = false
                        private val vBuf = StringBuilder()
                        private val fBuf = StringBuilder()
                        private val inlineBuf = StringBuilder()

                        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                            val tag = (localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':')).orEmpty()
                            when (tag) {
                                "row" -> {
                                    currentRowNum = attributes?.getValue("r")?.toIntOrNull() ?: (totalRows + 1)
                                    currentCells = mutableListOf()
                                }
                                "c" -> {
                                    cellRef = attributes?.getValue("r").orEmpty()
                                    cellTypeAttr = attributes?.getValue("t").orEmpty()
                                    vBuf.clear(); fBuf.clear(); inlineBuf.clear()
                                }
                                "v" -> inV = true
                                "f" -> inF = true
                                "t" -> if (cellTypeAttr == "inlineStr") inInlineT = true
                            }
                        }

                        override fun characters(ch: CharArray, start: Int, length: Int) {
                            when {
                                inV -> vBuf.append(ch, start, length)
                                inF -> fBuf.append(ch, start, length)
                                inInlineT -> inlineBuf.append(ch, start, length)
                            }
                        }

                        override fun endElement(uri: String?, localName: String?, qName: String?) {
                            val tag = (localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':')).orEmpty()
                            when (tag) {
                                "v" -> inV = false
                                "f" -> inF = false
                                "t" -> inInlineT = false
                                "c" -> {
                                    val colIdx = columnIndexFromRef(cellRef, currentCells.size)
                                    if (colIdx >= limits.maxSpreadsheetCols) return
                                    val formula = fBuf.toString().trim().takeIf { it.isNotEmpty() }
                                    val rawV = vBuf.toString().trim()
                                    val (displayVal, resolvedType, isCached) = when {
                                        formula != null -> {
                                            hasCachedFormulas = true
                                            Triple(rawV.ifEmpty { "=$formula" }, SpreadsheetCellType.FORMULA_CACHED, rawV.isNotEmpty())
                                        }
                                        cellTypeAttr == "s" -> {
                                            val idx = rawV.toIntOrNull()
                                            val str = if (idx != null && idx in sharedStrings.indices) sharedStrings[idx] else rawV
                                            Triple(str, SpreadsheetCellType.STRING, false)
                                        }
                                        cellTypeAttr == "inlineStr" -> Triple(inlineBuf.toString().trim(), SpreadsheetCellType.STRING, false)
                                        cellTypeAttr == "str" -> Triple(rawV, SpreadsheetCellType.STRING, false)
                                        cellTypeAttr == "b" -> Triple(if (rawV == "1") "TRUE" else "FALSE", SpreadsheetCellType.BOOLEAN, false)
                                        rawV.isEmpty() -> Triple("", SpreadsheetCellType.EMPTY, false)
                                        rawV.toDoubleOrNull() != null -> Triple(rawV, SpreadsheetCellType.NUMBER, false)
                                        else -> Triple(rawV, SpreadsheetCellType.STRING, false)
                                    }
                                    currentCells += SpreadsheetCell(
                                        sheetName = sheet.name,
                                        rowNumber = currentRowNum,
                                        columnIndex = colIdx,
                                        cellRef = cellRef.ifEmpty { "${TextAndCsvParser.columnLetter(colIdx)}$currentRowNum" },
                                        rawValue = displayVal,
                                        formula = formula,
                                        isCachedFormulaResult = isCached,
                                        type = resolvedType
                                    )
                                }
                                "row" -> {
                                    totalRows++
                                    if (currentCells.isEmpty()) return
                                    if (headers.isEmpty()) {
                                        val maxCol = currentCells.maxOf { it.columnIndex }
                                        for (c in 0..maxCol) {
                                            headers += currentCells.firstOrNull { it.columnIndex == c }?.rawValue?.trim()
                                                ?.takeIf { it.isNotEmpty() } ?: "Col${c + 1}"
                                        }
                                        windowStartRow = currentRowNum + 1
                                        return
                                    }
                                    if (rows.size >= limits.maxSpreadsheetRowsPerSheet) {
                                        truncated = true
                                        return
                                    }
                                    rows += SpreadsheetRow(rowNumber = currentRowNum, cells = currentCells)
                                    val firstRef = currentCells.first().cellRef
                                    val lastRef = currentCells.last().cellRef
                                    val lineText = "R$currentRowNum ($firstRef:$lastRef): " + currentCells.joinToString(" | ") { cell ->
                                        val h = headers.getOrElse(cell.columnIndex) { "C${cell.columnIndex + 1}" }
                                        if (cell.isCachedFormulaResult) {
                                            "$h=${cell.rawValue} [cached from =${cell.formula}]"
                                        } else {
                                            "$h=${cell.rawValue}"
                                        }
                                    }
                                    if (windowBuf.length + lineText.length > limits.maxChunkChars && windowBuf.isNotEmpty()) {
                                        chunks += DocumentChunk(
                                            id = UUID.randomUUID().toString(),
                                            documentId = documentId,
                                            documentName = documentName,
                                            sourceType = DocSourceType.XLSX,
                                            chunkIndex = chunkIdx++,
                                            text = windowBuf.toString().trim(),
                                            citationLabel = "$documentName • ${sheet.name} • R$windowStartRow–${currentRowNum - 1}",
                                            sheetName = sheet.name,
                                            cellRange = "R$windowStartRow:R${currentRowNum - 1}",
                                            hasCachedFormula = hasCachedFormulas
                                        )
                                        windowBuf.clear()
                                        windowStartRow = currentRowNum
                                    }
                                    windowBuf.appendLine(lineText)
                                }
                            }
                        }
                    })
                }

                if (windowBuf.isNotEmpty()) {
                    chunks += DocumentChunk(
                        id = UUID.randomUUID().toString(),
                        documentId = documentId,
                        documentName = documentName,
                        sourceType = DocSourceType.XLSX,
                        chunkIndex = chunkIdx++,
                        text = windowBuf.toString().trim(),
                        citationLabel = "$documentName • ${sheet.name} • R$windowStartRow–$totalRows",
                        sheetName = sheet.name,
                        cellRange = "R$windowStartRow:R$totalRows",
                        hasCachedFormula = hasCachedFormulas
                    )
                }

                if (hasCachedFormulas) {
                    warnings += "Sheet '${sheet.name}' contains cached formula values; formulas were NOT recalculated."
                }
                if (truncated) {
                    warnings += "Sheet '${sheet.name}' truncated at ${limits.maxSpreadsheetRowsPerSheet} rows."
                }
                tables += SpreadsheetTable(
                    sheetName = sheet.name,
                    headers = headers,
                    rows = rows,
                    totalRowsScanned = totalRows,
                    hasCachedFormulas = hasCachedFormulas,
                    truncated = truncated
                )
            }
        }

        return ParsedDocument(
            documentId = documentId,
            documentName = documentName,
            sourceType = DocSourceType.XLSX,
            chunks = chunks,
            spreadsheetTables = tables,
            parseTimeMs = System.currentTimeMillis() - started,
            warnings = warnings
        )
    }

    internal fun columnIndexFromRef(cellRef: String, fallback: Int): Int {
        val letters = cellRef.takeWhile { it.isLetter() }.uppercase()
        if (letters.isEmpty()) return fallback
        var col = 0
        for (ch in letters) {
            col = col * 26 + (ch - 'A' + 1)
        }
        return (col - 1).coerceAtLeast(0)
    }
}
