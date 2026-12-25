package dev.liltorch.mobile

import dev.liltorch.mobile.data.attachment.FileSignatureValidator
import dev.liltorch.mobile.domain.model.AttachmentCategory
import dev.liltorch.mobile.domain.model.ChatAttachment
import dev.liltorch.mobile.domain.model.ChatMessage
import dev.liltorch.mobile.domain.model.MessageRole
import dev.liltorch.mobile.domain.runtime.ContextBudgetManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FileSignatureValidatorTest {

    @Test
    fun detectsValidImageSignatures() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00)
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val webp = "RIFF\u0020\u0000\u0000\u0000WEBP".toByteArray(Charsets.ISO_8859_1)

        assertEquals("PNG", FileSignatureValidator.validateHeader(png, "a.png", "image/png", AttachmentCategory.PHOTO).detectedFormat)
        assertEquals("JPEG", FileSignatureValidator.validateHeader(jpg, "b.jpg", "image/jpeg", AttachmentCategory.PHOTO).detectedFormat)
        assertEquals("WEBP", FileSignatureValidator.validateHeader(webp, "c.webp", "image/webp", AttachmentCategory.PHOTO).detectedFormat)
    }

    @Test
    fun detectsPdfAndTextFormats() {
        val pdf = "%PDF-1.7\n...".toByteArray(Charsets.US_ASCII)
        val pdfRes = FileSignatureValidator.validateHeader(pdf, "doc.pdf", "application/pdf", AttachmentCategory.DOCUMENT)
        assertTrue(pdfRes.valid)
        assertEquals("PDF", pdfRes.detectedFormat)

        val csv = "name,score\nAlice,95\nBob,88\n".toByteArray(Charsets.UTF_8)
        val csvRes = FileSignatureValidator.validateHeader(csv, "grades.csv", "text/csv", AttachmentCategory.SPREADSHEET)
        assertTrue(csvRes.valid)
        assertEquals("CSV", csvRes.detectedFormat)
        assertTrue(csvRes.isTextExtractable)
    }

    @Test
    fun rejectsDisguisedExecutablesAndBlockedExtensions() {
        val elf = byteArrayOf(0x7F, 0x45, 0x4C, 0x46, 0x02, 0x01, 0x01, 0x00)
        val pe = byteArrayOf(0x4D, 0x5A, 0x90.toByte(), 0x00)
        val dex = byteArrayOf(0x64, 0x65, 0x78, 0x0A, 0x30, 0x33, 0x39, 0x00)

        assertFalse(FileSignatureValidator.validateHeader(elf, "notes.txt", "text/plain", AttachmentCategory.DOCUMENT).valid)
        assertFalse(FileSignatureValidator.validateHeader(pe, "report.pdf", "application/pdf", AttachmentCategory.DOCUMENT).valid)
        assertFalse(FileSignatureValidator.validateHeader(dex, "data.csv", "text/csv", AttachmentCategory.SPREADSHEET).valid)
        assertFalse(FileSignatureValidator.validateHeader("echo hi".toByteArray(), "run.sh", "text/plain", AttachmentCategory.FILE).valid)
        assertFalse(FileSignatureValidator.validateHeader("abc".toByteArray(), "app.apk", "application/vnd.android.package-archive", AttachmentCategory.FILE).valid)
    }

    @Test
    fun rejectsEmptyFilesAndSanitizesTraversalNames() {
        assertFalse(FileSignatureValidator.validateHeader(ByteArray(0), "empty.txt", "text/plain", AttachmentCategory.DOCUMENT).valid)
        val sanitized = FileSignatureValidator.sanitizeFileName("../../secret/report\u0000?.pdf")
        assertFalse(sanitized.contains(".."))
        assertFalse(sanitized.contains('/'))
        assertFalse(sanitized.contains('\u0000'))
        assertTrue(sanitized.endsWith(".pdf"))
    }

    @Test
    fun validatesGenuineAndRejectsSpoofedXlsxContainers() {
        val validXlsx = File.createTempFile("valid_test_", ".xlsx")
        val spoofXlsx = File.createTempFile("spoof_test_", ".xlsx")
        try {
            ZipOutputStream(FileOutputStream(validXlsx)).use { zos ->
                zos.putNextEntry(ZipEntry("[Content_Types].xml")); zos.write("<Types/>".toByteArray()); zos.closeEntry()
                zos.putNextEntry(ZipEntry("xl/workbook.xml")); zos.write("<workbook/>".toByteArray()); zos.closeEntry()
            }
            ZipOutputStream(FileOutputStream(spoofXlsx)).use { zos ->
                zos.putNextEntry(ZipEntry("payload.bin")); zos.write("not-excel".toByteArray()); zos.closeEntry()
            }
            assertNull(FileSignatureValidator.validateContainerFile(validXlsx, "XLSX"))
            assertNotNull(FileSignatureValidator.validateContainerFile(spoofXlsx, "XLSX"))
        } finally {
            validXlsx.delete()
            spoofXlsx.delete()
        }
    }

    @Test
    fun formatsBoundedAttachmentContextForOfflineInference() {
        val att = ChatAttachment(
            id = "a1",
            sourceUri = "content://local/1",
            displayName = "budget.csv",
            mimeType = "text/csv",
            detectedFormat = "CSV",
            category = AttachmentCategory.SPREADSHEET,
            sizeBytes = 128L,
            extractedTextPreview = "col1,col2\n" + "x".repeat(3000)
        )
        val msg = ChatMessage(
            id = "m1",
            conversationId = "c1",
            role = MessageRole.USER,
            content = "Summarize this",
            createdAtMs = 1L,
            attachments = listOf(att)
        )
        val expanded = ContextBudgetManager.formatMessageWithAttachments(msg, maxAttachmentChars = 300)
        assertTrue(expanded.contains("[Attached CSV: budget.csv (128 bytes)]"))
        assertTrue(expanded.length < 500)
    }
}
