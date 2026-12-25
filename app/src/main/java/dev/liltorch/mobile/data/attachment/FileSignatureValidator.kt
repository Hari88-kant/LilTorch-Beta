package dev.liltorch.mobile.data.attachment

import dev.liltorch.mobile.domain.model.AttachmentCategory
import java.io.File
import java.util.zip.ZipFile

/**
 * Pure Kotlin file signature (magic-byte) and format validator.
 * Rejects unsupported types, spoofed extensions, disguised executables (ELF, PE, DEX, Mach-O),
 * corrupt containers, and unsafe filename characters.
 */
object FileSignatureValidator {

    data class ValidationResult(
        val valid: Boolean,
        val detectedFormat: String,
        val canonicalMime: String,
        val category: AttachmentCategory,
        val isTextExtractable: Boolean = false,
        val rejectionReason: String? = null
    )

    // Allowlisted SAF MIME arrays for each picker category
    val documentMimeTypes: Array<String> = arrayOf(
        "application/pdf",
        "text/plain",
        "text/markdown",
        "application/json",
        "application/xml",
        "text/xml",
        "application/rtf",
        "text/rtf",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    )

    val spreadsheetMimeTypes: Array<String> = arrayOf(
        "text/csv",
        "text/comma-separated-values",
        "text/tab-separated-values",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.oasis.opendocument.spreadsheet"
    )

    val generalFileMimeTypes: Array<String> = (
        documentMimeTypes + spreadsheetMimeTypes + arrayOf(
            "image/png",
            "image/jpeg",
            "image/webp",
            "image/gif",
            "image/bmp"
        )
    ).distinct().toTypedArray()

    private val blockedExtensions = setOf(
        "apk", "aab", "dex", "so", "dll", "exe", "elf", "sh", "bat", "cmd", "ps1", "jar", "zip", "rar", "7z", "tar", "gz"
    )

    private val supportedTextExtensions = setOf("txt", "md", "markdown", "json", "xml", "yaml", "yml", "log", "csv", "tsv", "rtf")

    private val pngMagic = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val jpegMagic = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
    private val pdfMagic = "%PDF-".toByteArray(Charsets.US_ASCII)
    private val gif87Magic = "GIF87a".toByteArray(Charsets.US_ASCII)
    private val gif89Magic = "GIF89a".toByteArray(Charsets.US_ASCII)
    private val bmpMagic = byteArrayOf(0x42, 0x4D)
    private val zipMagic = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val rtfMagic = "{\\rtf".toByteArray(Charsets.US_ASCII)

    // Executable / dangerous signatures explicitly blocked regardless of extension
    private val elfMagic = byteArrayOf(0x7F, 0x45, 0x4C, 0x46)
    private val peMagic = byteArrayOf(0x4D, 0x5A) // MZ
    private val dexMagic = byteArrayOf(0x64, 0x65, 0x78, 0x0A) // dex\n
    private val machoMagic1 = byteArrayOf(0xFE.toByte(), 0xED.toByte(), 0xFA.toByte(), 0xCE.toByte())
    private val machoMagic2 = byteArrayOf(0xFE.toByte(), 0xED.toByte(), 0xFA.toByte(), 0xCF.toByte())
    private val machoMagic3 = byteArrayOf(0xCF.toByte(), 0xFA.toByte(), 0xED.toByte(), 0xFE.toByte())

    /**
     * Strips path traversal segments, control chars, and caps length for safe UI & file naming.
     */
    fun sanitizeFileName(raw: String?): String {
        val base = raw.orEmpty()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001F\\u007F]"), "")
            .replace("..", "_")
            .replace(Regex("[^a-zA-Z0-9._ -]"), "_")
            .trim()
            .trimStart('.')
        return when {
            base.isEmpty() -> "attachment"
            base.length > 100 -> {
                val ext = base.substringAfterLast('.', "")
                if (ext.isNotEmpty() && ext.length <= 12) {
                    base.take(100 - ext.length - 1) + "." + ext
                } else base.take(100)
            }
            else -> base
        }
    }

    fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "%.1f KB".format(bytes / 1024.0)
        else -> "%.2f MB".format(bytes / (1024.0 * 1024.0))
    }

    /**
     * Fast header-only signature validation before copying large streams.
     */
    fun validateHeader(
        headerBytes: ByteArray,
        fileName: String,
        reportedMime: String?,
        requestedCategory: AttachmentCategory
    ): ValidationResult {
        if (headerBytes.isEmpty()) {
            return reject("File appears empty or unreadable.")
        }

        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext in blockedExtensions) {
            return reject("Unsupported or unsafe file extension (.$ext).")
        }

        // Explicitly reject disguised executables / DEX / shared libraries
        if (startsWith(headerBytes, elfMagic) ||
            startsWith(headerBytes, dexMagic) ||
            startsWith(headerBytes, machoMagic1) ||
            startsWith(headerBytes, machoMagic2) ||
            startsWith(headerBytes, machoMagic3) ||
            (startsWith(headerBytes, peMagic) && ext !in setOf("bmp"))
        ) {
            return reject("Blocked executable or binary payload disguised as '$fileName'.")
        }

        // Images
        if (startsWith(headerBytes, pngMagic)) {
            return ValidationResult(true, "PNG", "image/png", AttachmentCategory.PHOTO)
        }
        if (startsWith(headerBytes, jpegMagic)) {
            return ValidationResult(true, "JPEG", "image/jpeg", AttachmentCategory.PHOTO)
        }
        if (isWebP(headerBytes)) {
            return ValidationResult(true, "WEBP", "image/webp", AttachmentCategory.PHOTO)
        }
        if (startsWith(headerBytes, gif87Magic) || startsWith(headerBytes, gif89Magic)) {
            return ValidationResult(true, "GIF", "image/gif", AttachmentCategory.PHOTO)
        }
        if (startsWith(headerBytes, bmpMagic) && (ext == "bmp" || reportedMime == "image/bmp")) {
            return ValidationResult(true, "BMP", "image/bmp", AttachmentCategory.PHOTO)
        }

        // PDF
        if (startsWith(headerBytes, pdfMagic)) {
            return ValidationResult(true, "PDF", "application/pdf", AttachmentCategory.DOCUMENT)
        }

        // RTF
        if (startsWith(headerBytes, rtfMagic)) {
            return ValidationResult(true, "RTF", "application/rtf", AttachmentCategory.DOCUMENT, isTextExtractable = false)
        }

        // OOXML / ODF containers (DOCX, XLSX, ODS) — verified structurally after copy via validateContainerFile()
        if (startsWith(headerBytes, zipMagic)) {
            return when (ext) {
                "docx" -> ValidationResult(
                    true, "DOCX",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    AttachmentCategory.DOCUMENT
                )
                "xlsx" -> ValidationResult(
                    true, "XLSX",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    AttachmentCategory.SPREADSHEET
                )
                "ods" -> ValidationResult(
                    true, "ODS",
                    "application/vnd.oasis.opendocument.spreadsheet",
                    AttachmentCategory.SPREADSHEET
                )
                else -> {
                    when (reportedMime) {
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ->
                            ValidationResult(true, "DOCX", reportedMime, AttachmentCategory.DOCUMENT)
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" ->
                            ValidationResult(true, "XLSX", reportedMime, AttachmentCategory.SPREADSHEET)
                        "application/vnd.oasis.opendocument.spreadsheet" ->
                            ValidationResult(true, "ODS", reportedMime, AttachmentCategory.SPREADSHEET)
                        else -> reject("Unsupported archive or container format. Only DOCX, XLSX, and ODS are allowed.")
                    }
                }
            }
        }

        // Plain-text / structured text formats
        val mimeLooksText = reportedMime?.startsWith("text/") == true ||
            reportedMime == "application/json" ||
            reportedMime == "application/xml"
        val isAllowedText = ext in supportedTextExtensions || mimeLooksText ||
            (ext.isEmpty() && requestedCategory != AttachmentCategory.PHOTO)

        if (isAllowedText && looksLikeValidUtf8Text(headerBytes)) {
            return when (ext) {
                "csv" -> ValidationResult(true, "CSV", "text/csv", AttachmentCategory.SPREADSHEET, isTextExtractable = true)
                "tsv" -> ValidationResult(true, "TSV", "text/tab-separated-values", AttachmentCategory.SPREADSHEET, isTextExtractable = true)
                "md", "markdown" -> ValidationResult(true, "MD", "text/markdown", AttachmentCategory.DOCUMENT, isTextExtractable = true)
                "json" -> ValidationResult(true, "JSON", "application/json", AttachmentCategory.DOCUMENT, isTextExtractable = true)
                "xml" -> ValidationResult(true, "XML", "application/xml", AttachmentCategory.DOCUMENT, isTextExtractable = true)
                "yaml", "yml" -> ValidationResult(true, "YAML", "text/plain", AttachmentCategory.DOCUMENT, isTextExtractable = true)
                "log" -> ValidationResult(true, "LOG", "text/plain", AttachmentCategory.DOCUMENT, isTextExtractable = true)
                else -> {
                    val cat = if (requestedCategory == AttachmentCategory.SPREADSHEET || reportedMime?.contains("csv") == true) {
                        AttachmentCategory.SPREADSHEET
                    } else AttachmentCategory.DOCUMENT
                    ValidationResult(true, "TXT", "text/plain", cat, isTextExtractable = true)
                }
            }
        }

        return reject("File signature does not match a supported safe format.")
    }

    /**
     * Deep structural check for OOXML/ODF containers after copy completes.
     * Prevents renamed arbitrary ZIP archives or corrupt Office files from passing as DOCX/XLSX/ODS.
     */
    fun validateContainerFile(file: File, expectedFormat: String): String? {
        if (expectedFormat !in setOf("DOCX", "XLSX", "ODS")) return null
        return runCatching {
            ZipFile(file).use { zip ->
                val names = mutableSetOf<String>()
                val entries = zip.entries()
                var scanned = 0
                while (entries.hasMoreElements() && scanned < 200) {
                    names += entries.nextElement().name
                    scanned++
                }
                when (expectedFormat) {
                    "DOCX" -> {
                        if (names.none { it == "[Content_Types].xml" } || names.none { it.startsWith("word/") }) {
                            "Invalid or corrupted DOCX container (missing Word document entries)."
                        } else null
                    }
                    "XLSX" -> {
                        if (names.none { it == "[Content_Types].xml" } || names.none { it.startsWith("xl/") }) {
                            "Invalid or corrupted XLSX container (missing Excel workbook entries)."
                        } else null
                    }
                    "ODS" -> {
                        if (names.none { it == "content.xml" } || names.none { it == "mimetype" }) {
                            "Invalid or corrupted ODS spreadsheet container."
                        } else null
                    }
                    else -> null
                }
            }
        }.getOrElse {
            "Corrupt or unreadable $expectedFormat file."
        }
    }

    fun looksLikeValidUtf8Text(sample: ByteArray): Boolean {
        if (sample.isEmpty()) return false
        // Reject NUL bytes and excessive control bytes typical of binary blobs
        var controlCount = 0
        for (b in sample) {
            val v = b.toInt() and 0xFF
            if (v == 0x00) return false
            if (v < 0x09 || (v in 0x0E..0x1F)) {
                controlCount++
            }
        }
        if (controlCount.toDouble() / sample.size.toDouble() > 0.05) return false

        // Tolerant UTF-8 decode check: fail only on high replacement ratio
        val decoded = String(sample, Charsets.UTF_8)
        val replacements = decoded.count { it == '\uFFFD' }
        // Ignore at most 1 trailing split multibyte char at header boundary
        return replacements <= 1 || replacements.toDouble() / decoded.length.coerceAtLeast(1) < 0.02
    }

    private fun isWebP(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        return bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()
    }

    private fun startsWith(data: ByteArray, prefix: ByteArray): Boolean {
        if (data.size < prefix.size) return false
        for (i in prefix.indices) {
            if (data[i] != prefix[i]) return false
        }
        return true
    }

    private fun reject(reason: String) = ValidationResult(
        valid = false,
        detectedFormat = "UNSUPPORTED",
        canonicalMime = "application/octet-stream",
        category = AttachmentCategory.FILE,
        rejectionReason = reason
    )
}
