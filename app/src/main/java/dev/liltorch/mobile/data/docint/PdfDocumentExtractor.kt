package dev.liltorch.mobile.data.docint

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import dev.liltorch.mobile.domain.docint.DocSourceType
import dev.liltorch.mobile.domain.docint.DocumentChunk
import dev.liltorch.mobile.domain.docint.DocumentResourceLimits
import dev.liltorch.mobile.domain.docint.ParsedDocument
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.InflaterInputStream

/**
 * Offline PDF text extractor processing ONE page at a time:
 * - Android API 35+: uses native `PdfRenderer.Page.getTextContents()`.
 * - Older Android APIs: uses reviewed lightweight `LegacyPdfTextExtractor` (FlateDecode + Tj/TJ).
 * - Detects password-protected PDFs cleanly (throws no crash, sets `isPasswordProtected = true`).
 * - Detects scanned/image-only pages and optionally routes each page bitmap sequentially to OCR.
 */
object PdfDocumentExtractor {

    suspend fun extract(
        file: File,
        documentId: String,
        documentName: String,
        limits: DocumentResourceLimits = DocumentResourceLimits(),
        ocrPageBitmap: (suspend (Bitmap, Int) -> Pair<String, Float?>)? = null
    ): ParsedDocument {
        val started = System.currentTimeMillis()
        val warnings = mutableListOf<String>()

        if (LegacyPdfTextExtractor.looksEncrypted(file)) {
            return ParsedDocument(
                documentId = documentId,
                documentName = documentName,
                sourceType = DocSourceType.PDF,
                chunks = emptyList(),
                isPasswordProtected = true,
                parseTimeMs = System.currentTimeMillis() - started,
                warnings = listOf("Password-protected PDF detected. Decryption is currently unsupported offline.")
            )
        }

        val chunks = mutableListOf<DocumentChunk>()
        val scannedPages = mutableListOf<Int>()
        var pageCount = 0
        var chunkIdx = 0

        val legacyPages by lazy {
            LegacyPdfTextExtractor.extractPages(file, limits.maxPdfPages)
        }

        runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    pageCount = renderer.pageCount
                    val toProcess = minOf(pageCount, limits.maxPdfPages)
                    if (pageCount > limits.maxPdfPages) {
                        warnings += "PDF truncated to first ${limits.maxPdfPages} of $pageCount pages to protect RAM."
                    }

                    for (pageIdx in 0 until toProcess) {
                        currentCoroutineContext().ensureActive()
                        val pageNumber = pageIdx + 1
                        var pageText = ""
                        var ocrConfidence: Float? = null

                        renderer.openPage(pageIdx).use { page ->
                            if (Build.VERSION.SDK_INT >= 35) {
                                pageText = runCatching {
                                    page.textContents.joinToString("\n") { it.text.trim() }.trim()
                                }.getOrDefault("")
                            }
                            if (pageText.length < limits.minCharsForTextPdfPage && Build.VERSION.SDK_INT < 35) {
                                pageText = legacyPages.getOrNull(pageIdx).orEmpty().trim()
                            }

                            // Scanned-page detection & optional single-page OCR routing
                            if (pageText.length < limits.minCharsForTextPdfPage) {
                                scannedPages += pageNumber
                                if (ocrPageBitmap != null) {
                                    val bmp = renderBoundedPageBitmap(page, maxDimPx = 1400)
                                    try {
                                        val (ocrText, conf) = ocrPageBitmap(bmp, pageNumber)
                                        if (ocrText.isNotBlank()) {
                                            pageText = ocrText.trim()
                                            ocrConfidence = conf
                                        }
                                    } finally {
                                        bmp.recycle()
                                    }
                                }
                            }
                        }

                        if (pageText.isNotBlank()) {
                            splitIntoChunks(pageText, limits.maxChunkChars).forEach { part ->
                                val tag = if (ocrConfidence != null) "Page $pageNumber (OCR)" else "Page $pageNumber"
                                chunks += DocumentChunk(
                                    id = UUID.randomUUID().toString(),
                                    documentId = documentId,
                                    documentName = documentName,
                                    sourceType = DocSourceType.PDF,
                                    chunkIndex = chunkIdx++,
                                    text = part,
                                    citationLabel = "$documentName • $tag",
                                    pageNumber = pageNumber,
                                    ocrConfidence = ocrConfidence
                                )
                            }
                        }
                    }
                }
            }
        }.onFailure { err ->
            val msg = err.message.orEmpty()
            if (msg.contains("password", ignoreCase = true) || err is SecurityException) {
                return ParsedDocument(
                    documentId = documentId,
                    documentName = documentName,
                    sourceType = DocSourceType.PDF,
                    chunks = emptyList(),
                    isPasswordProtected = true,
                    parseTimeMs = System.currentTimeMillis() - started,
                    warnings = listOf("Password-protected PDF detected. Currently unsupported.")
                )
            }
            // Fallback to pure-Kotlin parser for JVM/corrupt-renderer cases
            val fallback = legacyPages
            pageCount = fallback.size
            fallback.forEachIndexed { idx, txt ->
                if (txt.isNotBlank()) {
                    splitIntoChunks(txt, limits.maxChunkChars).forEach { part ->
                        chunks += DocumentChunk(
                            id = UUID.randomUUID().toString(),
                            documentId = documentId,
                            documentName = documentName,
                            sourceType = DocSourceType.PDF,
                            chunkIndex = chunkIdx++,
                            text = part,
                            citationLabel = "$documentName • Page ${idx + 1}",
                            pageNumber = idx + 1
                        )
                    }
                }
            }
            warnings += "Used fallback PDF stream parser (${err.javaClass.simpleName})."
        }

        if (scannedPages.isNotEmpty() && ocrPageBitmap == null) {
            warnings += "Scanned page(s) detected (${scannedPages.take(10).joinToString(", ")}); OCR was not invoked."
        }

        return ParsedDocument(
            documentId = documentId,
            documentName = documentName,
            sourceType = DocSourceType.PDF,
            chunks = chunks,
            pageCount = pageCount,
            scannedPageNumbers = scannedPages,
            isPasswordProtected = false,
            parseTimeMs = System.currentTimeMillis() - started,
            warnings = warnings
        )
    }

    private fun renderBoundedPageBitmap(page: PdfRenderer.Page, maxDimPx: Int): Bitmap {
        val scale = minOf(
            maxDimPx.toFloat() / page.width.coerceAtLeast(1),
            maxDimPx.toFloat() / page.height.coerceAtLeast(1),
            2.0f
        )
        val w = (page.width * scale).toInt().coerceAtLeast(1)
        val h = (page.height * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.WHITE)
        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return bitmap
    }

    private fun splitIntoChunks(text: String, maxChars: Int): List<String> {
        if (text.length <= maxChars) return listOf(text)
        val parts = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + maxChars, text.length)
            if (end < text.length) {
                val breakIdx = text.lastIndexOf(' ', end).takeIf { it > start + maxChars / 2 }
                    ?: text.lastIndexOf('\n', end).takeIf { it > start + maxChars / 2 }
                if (breakIdx != null) end = breakIdx
            }
            parts += text.substring(start, end).trim()
            start = end
        }
        return parts.filter { it.isNotEmpty() }
    }
}

/**
 * Pure-Kotlin fallback PDF stream parser for pre-API-35 devices & JVM unit tests.
 * Handles `/Encrypt` detection, uncompressed and FlateDecode content streams, and `Tj`/`TJ` ops.
 */
object LegacyPdfTextExtractor {
    private const val MAX_PDF_READ_BYTES = 16L * 1024L * 1024L
    private const val MAX_STREAM_OUT_BYTES = 512 * 1024

    fun looksEncrypted(file: File): Boolean = runCatching {
        val sampleBytes = file.inputStream().use { input ->
            val len = minOf(file.length(), 2 * 1024 * 1024L).toInt().coerceAtLeast(0)
            val buf = ByteArray(len)
            val n = input.read(buf)
            if (n > 0) buf.copyOf(n) else ByteArray(0)
        }
        val text = String(sampleBytes, Charsets.ISO_8859_1)
        Regex("""/Encrypt\s+\d+\s+\d+\s+R|/Encrypt\s*<<""").containsMatchIn(text)
    }.getOrDefault(false)

    fun extractPages(file: File, maxPages: Int = 150): List<String> {
        if (file.length() > MAX_PDF_READ_BYTES || file.length() == 0L) return emptyList()
        val raw = file.readBytes()
        return extractFromBytes(raw, maxPages)
    }

    fun extractFromBytes(raw: ByteArray, maxPages: Int = 150): List<String> {
        val latin = String(raw, Charsets.ISO_8859_1)
        if (Regex("""/Encrypt\s+\d+\s+\d+\s+R|/Encrypt\s*<<""").containsMatchIn(latin)) {
            return emptyList()
        }
        val pages = mutableListOf<String>()
        var searchPos = 0
        while (pages.size < maxPages) {
            val streamStart = latin.indexOf("stream", searchPos)
            if (streamStart < 0) break
            var dataStart = streamStart + 6
            if (dataStart < raw.size && raw[dataStart] == '\r'.code.toByte()) dataStart++
            if (dataStart < raw.size && raw[dataStart] == '\n'.code.toByte()) dataStart++
            val streamEnd = latin.indexOf("endstream", dataStart)
            if (streamEnd < 0) break

            val headerWindow = latin.substring((streamStart - 256).coerceAtLeast(0), streamStart)
            val isFlate = headerWindow.contains("/FlateDecode")
            val chunkBytes = raw.copyOfRange(dataStart, streamEnd)
            val content = if (isFlate) inflateBounded(chunkBytes) else String(chunkBytes, Charsets.ISO_8859_1)
            val extracted = extractTextOperators(content)
            if (extracted.isNotBlank()) {
                pages += extracted
            }
            searchPos = streamEnd + 9
        }
        return pages
    }

    private fun inflateBounded(compressed: ByteArray): String = runCatching {
        InflaterInputStream(compressed.inputStream()).use { inf ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var total = 0
            while (true) {
                val n = inf.read(buf)
                if (n <= 0) break
                total += n
                if (total > MAX_STREAM_OUT_BYTES) break
                out.write(buf, 0, n)
            }
            out.toString("ISO-8859-1")
        }
    }.getOrDefault("")

    private val tjPattern = Regex("""\(([^()\\]*(?:\\.[^()\\]*)*)\)\s*Tj|\[((?:[^\[\]]|\\\[|\\\])*)\]\s*TJ""")
    private val innerStr = Regex("""\(([^()\\]*(?:\\.[^()\\]*)*)\)""")

    private fun extractTextOperators(stream: String): String {
        if (!stream.contains("Tj") && !stream.contains("TJ")) return ""
        val sb = StringBuilder()
        tjPattern.findAll(stream).forEach { match ->
            val direct = match.groups[1]?.value
            if (direct != null) {
                sb.append(unescapePdfString(direct)).append(' ')
            } else {
                val arr = match.groups[2]?.value.orEmpty()
                innerStr.findAll(arr).forEach { s ->
                    sb.append(unescapePdfString(s.groups[1]?.value.orEmpty()))
                }
                sb.append(' ')
            }
        }
        return sb.toString().replace(Regex("""\s+"""), " ").trim()
    }

    private fun unescapePdfString(s: String): String = s
        .replace("\\n", "\n")
        .replace("\\r", " ")
        .replace("\\t", " ")
        .replace("\\(", "(")
        .replace("\\)", ")")
        .replace("\\\\", "\\")
}
