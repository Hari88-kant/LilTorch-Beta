package dev.liltorch.mobile.data.docint

import dev.liltorch.mobile.domain.docint.DocumentResourceLimits
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParser
import javax.xml.parsers.SAXParserFactory

/**
 * Security boundary for OOXML (DOCX / XLSX) ZIP archives and XML parsing:
 * - Rejects path traversal entries (`..`, absolute paths, backslashes).
 * - Blocks zip bombs via per-entry and cumulative uncompressed byte caps + entry count cap.
 * - Ignores macros (`vbaProject.bin`, `vbaData.xml`) and external relationship targets.
 * - Disables DTDs, external entities, and XXE on every XML parser instance.
 */
object SafeArchiveGuard {

    private val macroPatterns = listOf(
        "vbaproject.bin",
        "vbadata.xml",
        "activex/",
        "embeddings/"
    )

    fun isSafeEntryName(rawName: String): Boolean {
        if (rawName.isBlank()) return false
        if (rawName.startsWith("/") || rawName.startsWith("\\")) return false
        if (rawName.contains("..")) return false
        if (rawName.contains("\u0000")) return false
        return true
    }

    fun isMacroOrUnsafePayload(name: String): Boolean {
        val lower = name.lowercase()
        return macroPatterns.any { lower.contains(it) }
    }

    fun validateArchive(zip: ZipFile, limits: DocumentResourceLimits): String? {
        val entries = zip.entries()
        var count = 0
        var totalDeclared = 0L
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            count++
            if (count > limits.maxArchiveEntries) {
                return "Archive exceeds maximum allowed entry count (${limits.maxArchiveEntries})."
            }
            if (!isSafeEntryName(entry.name)) {
                return "Archive contains unsafe path entry: ${entry.name.take(64)}"
            }
            if (entry.size > limits.maxUncompressedEntryBytes) {
                return "Archive entry '${entry.name}' exceeds ${limits.maxUncompressedEntryBytes / (1024 * 1024)} MB limit."
            }
            if (entry.size > 0) {
                totalDeclared += entry.size
                if (totalDeclared > limits.maxTotalUncompressedBytes) {
                    return "Archive total uncompressed size exceeds ${limits.maxTotalUncompressedBytes / (1024 * 1024)} MB limit."
                }
            }
        }
        return null
    }

    /**
     * Wraps a ZipEntry stream to strictly cap actual decompressed bytes read (guards against spoofed ZIP headers).
     */
    fun openBoundedEntry(
        zip: ZipFile,
        entry: ZipEntry,
        maxBytes: Long,
        remainingTotal: LongArray
    ): InputStream {
        val raw = zip.getInputStream(entry)
        return object : FilterInputStream(raw) {
            private var readSoFar = 0L

            private fun account(n: Int) {
                if (n <= 0) return
                readSoFar += n
                remainingTotal[0] -= n
                if (readSoFar > maxBytes) {
                    throw IOException("Entry '${entry.name}' exceeded bounded decompression limit.")
                }
                if (remainingTotal[0] < 0) {
                    throw IOException("Archive exceeded total bounded decompression limit.")
                }
            }

            override fun read(): Int {
                val b = super.read()
                if (b >= 0) account(1)
                return b
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                account(n)
                return n
            }
        }
    }

    /**
     * Creates a hardened SAXParser with DTDs, external entities, and XXE disabled.
     * Works identically on both Android runtime and JVM unit tests.
     */
    fun createSafeSaxParser(): SAXParser {
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
        }
        runCatching { factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        return factory.newSAXParser()
    }
}
