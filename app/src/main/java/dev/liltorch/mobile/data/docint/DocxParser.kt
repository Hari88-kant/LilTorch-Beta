package dev.liltorch.mobile.data.docint

import dev.liltorch.mobile.domain.docint.DocSourceType
import dev.liltorch.mobile.domain.docint.DocumentChunk
import dev.liltorch.mobile.domain.docint.DocumentResourceLimits
import dev.liltorch.mobile.domain.docint.ParsedDocument
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

/**
 * Bounded streaming OOXML DOCX parser (zero DOM loading, zero macros, zero external rels).
 * Extracts headings, paragraphs, and table contents while preserving section/paragraph citations.
 */
object DocxParser {

    fun parse(
        file: File,
        documentId: String,
        documentName: String,
        limits: DocumentResourceLimits = DocumentResourceLimits()
    ): ParsedDocument {
        val started = System.currentTimeMillis()
        val chunks = mutableListOf<DocumentChunk>()
        val warnings = mutableListOf<String>()

        ZipFile(file).use { zip ->
            val archiveError = SafeArchiveGuard.validateArchive(zip, limits)
            if (archiveError != null) {
                throw IllegalArgumentException(archiveError)
            }
            val docEntry = zip.getEntry("word/document.xml")
                ?: throw IllegalArgumentException("Invalid DOCX: missing word/document.xml.")

            // Warn (and skip) if macros were present
            val hasMacros = zip.entries().asSequence().any { SafeArchiveGuard.isMacroOrUnsafePayload(it.name) }
            if (hasMacros) {
                warnings += "Macro/embedded payload(s) detected and safely skipped."
            }

            val remainingBudget = longArrayOf(limits.maxTotalUncompressedBytes)
            val parser = SafeArchiveGuard.createSafeSaxParser()
            val handler = DocxSaxHandler(documentId, documentName, limits, chunks)

            SafeArchiveGuard.openBoundedEntry(
                zip, docEntry, limits.maxUncompressedEntryBytes, remainingBudget
            ).use { stream ->
                parser.parse(stream, handler)
            }
            handler.finish()
        }

        return ParsedDocument(
            documentId = documentId,
            documentName = documentName,
            sourceType = DocSourceType.DOCX,
            chunks = chunks,
            parseTimeMs = System.currentTimeMillis() - started,
            warnings = warnings
        )
    }

    private class DocxSaxHandler(
        private val documentId: String,
        private val documentName: String,
        private val limits: DocumentResourceLimits,
        private val out: MutableList<DocumentChunk>
    ) : DefaultHandler() {
        private var inText = false
        private var inParagraph = false
        private var inTable = false
        private var tableIndex = 0
        private var tableRowCells = mutableListOf<String>()
        private var inCell = false
        private var cellBuf = StringBuilder()

        private var paragraphBuf = StringBuilder()
        private var paragraphStyle = ""
        private var paragraphCounter = 0
        private var currentHeading: String? = null
        private var chunkBuf = StringBuilder()
        private var chunkStartParagraph = 1
        private var chunkIdx = 0

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            val tag = (localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':')).orEmpty()
            when (tag) {
                "tbl" -> {
                    flushChunk()
                    inTable = true
                    tableIndex++
                }
                "tr" -> if (inTable) tableRowCells.clear()
                "tc" -> if (inTable) {
                    inCell = true
                    cellBuf.clear()
                }
                "p" -> {
                    inParagraph = true
                    paragraphBuf.clear()
                    paragraphStyle = ""
                }
                "pStyle" -> {
                    val style = attributes?.getValue("w:val") ?: attributes?.getValue("val")
                    if (!style.isNullOrBlank()) paragraphStyle = style
                }
                "t" -> inText = true
                "tab" -> if (inParagraph) paragraphBuf.append('\t')
                "br" -> if (inParagraph) paragraphBuf.append('\n')
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inText) {
                if (inCell) cellBuf.append(ch, start, length)
                else if (inParagraph) paragraphBuf.append(ch, start, length)
            }
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val tag = (localName?.takeIf { it.isNotEmpty() } ?: qName?.substringAfter(':')).orEmpty()
            when (tag) {
                "t" -> inText = false
                "tc" -> {
                    if (inCell) {
                        tableRowCells += cellBuf.toString().trim().replace('\n', ' ')
                        inCell = false
                    }
                }
                "tr" -> {
                    if (inTable && tableRowCells.any { it.isNotBlank() }) {
                        val rowText = "[Table $tableIndex] " + tableRowCells.joinToString(" | ")
                        appendText(rowText, isHeading = false, paragraphNum = ++paragraphCounter)
                    }
                }
                "tbl" -> {
                    inTable = false
                    flushChunk()
                }
                "p" -> {
                    if (inParagraph && !inCell) {
                        val text = paragraphBuf.toString().trim()
                        if (text.isNotEmpty()) {
                            val isHeading = paragraphStyle.startsWith("Heading", ignoreCase = true) ||
                                paragraphStyle.equals("Title", ignoreCase = true)
                            paragraphCounter++
                            if (isHeading) {
                                flushChunk()
                                currentHeading = text.take(80)
                                chunkStartParagraph = paragraphCounter
                                appendText("## $text", isHeading = true, paragraphNum = paragraphCounter)
                            } else {
                                appendText(text, isHeading = false, paragraphNum = paragraphCounter)
                            }
                        }
                    }
                    inParagraph = false
                }
            }
        }

        private fun appendText(text: String, isHeading: Boolean, paragraphNum: Int) {
            if (out.size >= 400) return
            if (!isHeading && chunkBuf.length + text.length + 2 > limits.maxChunkChars && chunkBuf.isNotEmpty()) {
                flushChunk()
                chunkStartParagraph = paragraphNum
            }
            if (chunkBuf.isNotEmpty()) chunkBuf.append('\n')
            chunkBuf.append(text)
        }

        private fun flushChunk() {
            val content = chunkBuf.toString().trim()
            if (content.isNotEmpty() && out.size < 400) {
                val citation = buildString {
                    append(documentName)
                    if (!currentHeading.isNullOrBlank()) append(" • ").append(currentHeading)
                    append(" • ¶").append(chunkStartParagraph)
                    if (paragraphCounter > chunkStartParagraph) append("–").append(paragraphCounter)
                }
                out += DocumentChunk(
                    id = UUID.randomUUID().toString(),
                    documentId = documentId,
                    documentName = documentName,
                    sourceType = DocSourceType.DOCX,
                    chunkIndex = chunkIdx++,
                    text = content,
                    citationLabel = citation,
                    heading = currentHeading,
                    paragraphIndex = chunkStartParagraph
                )
            }
            chunkBuf.clear()
        }

        fun finish() {
            flushChunk()
        }
    }
}
