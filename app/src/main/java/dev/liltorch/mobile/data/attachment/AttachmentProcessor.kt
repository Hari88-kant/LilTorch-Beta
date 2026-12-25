package dev.liltorch.mobile.data.attachment

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import dev.liltorch.mobile.domain.model.AttachmentCategory
import dev.liltorch.mobile.domain.model.AttachmentSettings
import dev.liltorch.mobile.domain.model.AttachmentStatus
import dev.liltorch.mobile.domain.model.ChatAttachment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Bounded background processor for local ContentResolver URI streams.
 *
 * Security & resource guarantees:
 * - Limits concurrent processing via `Semaphore(2)` to protect RAM alongside local LLM weights.
 * - Reads in 64 KiB chunks while strictly enforcing `maxSingleFileBytes` even if metadata lies.
 * - Validates file signatures (magic bytes + OOXML/ODF structure) before accepting any file.
 * - Decodes photo thumbnails with `inJustDecodeBounds` + `inSampleSize` (max 256px).
 * - Never transmits any byte outside the device.
 */
class AttachmentProcessor(
    private val context: Context,
    private val storage: AttachmentStorageManager
) {
    private val concurrencyGate = Semaphore(permits = 2)

    suspend fun process(
        draft: ChatAttachment,
        requestedCategory: AttachmentCategory,
        settings: AttachmentSettings,
        keepAttachment: Boolean,
        onUpdate: (ChatAttachment) -> Unit
    ): ChatAttachment = withContext(Dispatchers.IO) {
        concurrencyGate.withPermit {
            val uri = Uri.parse(draft.sourceUri)
            val partFile = storage.tempPartFile(draft.id)
            var finalFile: File? = null
            var thumbFile: File? = null
            var persisted = false

            try {
                currentCoroutineContext().ensureActive()
                onUpdate(draft.copy(status = AttachmentStatus.VALIDATING, progress = 0.05f, errorMessage = null))

                val (rawName, reportedSize, reportedMime) = queryMetadata(uri)
                val safeName = FileSignatureValidator.sanitizeFileName(rawName)

                if (reportedSize > settings.maxSingleFileBytes) {
                    val reason = "File exceeds ${settings.maxSingleFileSizeMb} MB limit (${FileSignatureValidator.formatBytes(reportedSize)})."
                    return@withPermit draft.copy(
                        displayName = safeName,
                        sizeBytes = reportedSize,
                        status = AttachmentStatus.FAILED,
                        errorMessage = reason
                    ).also(onUpdate)
                }

                val estimatedNeed = if (reportedSize > 0L) reportedSize else 1024L * 1024L
                if (!storage.hasSufficientSpace(estimatedNeed, keepAttachment)) {
                    return@withPermit draft.copy(
                        displayName = safeName,
                        status = AttachmentStatus.FAILED,
                        errorMessage = "Insufficient free device storage for attachment."
                    ).also(onUpdate)
                }

                // Retain persistable read permission ONLY when the user explicitly opts to keep attachments.
                if (keepAttachment) {
                    persisted = storage.retainReadPermission(uri)
                }

                val resolver = context.contentResolver
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(STREAM_CHUNK_BYTES)
                var copiedBytes = 0L
                val headerCapture = ByteArray(HEADER_PROBE_BYTES)
                var headerLen = 0
                var signatureChecked = false
                var validationResult: FileSignatureValidator.ValidationResult? = null

                resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(partFile).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break

                            // Hard streaming size guard (protects against spoofed or unknown sizes)
                            copiedBytes += read
                            if (copiedBytes > settings.maxSingleFileBytes) {
                                throw IllegalStateException("File exceeded ${settings.maxSingleFileSizeMb} MB limit while reading.")
                            }

                            if (headerLen < HEADER_PROBE_BYTES) {
                                val take = minOf(read, HEADER_PROBE_BYTES - headerLen)
                                System.arraycopy(buffer, 0, headerCapture, headerLen, take)
                                headerLen += take
                            }

                            if (!signatureChecked && headerLen >= HEADER_PROBE_BYTES) {
                                val res = FileSignatureValidator.validateHeader(
                                    headerBytes = headerCapture.copyOf(headerLen),
                                    fileName = safeName,
                                    reportedMime = reportedMime,
                                    requestedCategory = requestedCategory
                                )
                                if (!res.valid) {
                                    throw IllegalArgumentException(res.rejectionReason ?: "Unsupported file format.")
                                }
                                validationResult = res
                                signatureChecked = true
                                onUpdate(
                                    draft.copy(
                                        displayName = safeName,
                                        mimeType = res.canonicalMime,
                                        detectedFormat = res.detectedFormat,
                                        category = res.category,
                                        status = AttachmentStatus.COPYING,
                                        progress = 0.15f
                                    )
                                )
                            }

                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)

                            if (signatureChecked && reportedSize > 0L) {
                                val pct = 0.15f + (copiedBytes.toFloat() / reportedSize.toFloat()).coerceIn(0f, 0.72f)
                                onUpdate(
                                    draft.copy(
                                        displayName = safeName,
                                        mimeType = validationResult!!.canonicalMime,
                                        detectedFormat = validationResult!!.detectedFormat,
                                        category = validationResult!!.category,
                                        sizeBytes = copiedBytes,
                                        status = AttachmentStatus.COPYING,
                                        progress = pct
                                    )
                                )
                            }
                        }
                        output.fd.sync()
                    }
                } ?: throw FileNotFoundException("Unable to open selected file stream.")

                if (copiedBytes <= 0L) {
                    throw IllegalArgumentException("Selected file is empty.")
                }

                // Files smaller than HEADER_PROBE_BYTES are validated here after EOF
                if (!signatureChecked) {
                    val res = FileSignatureValidator.validateHeader(
                        headerBytes = headerCapture.copyOf(headerLen),
                        fileName = safeName,
                        reportedMime = reportedMime,
                        requestedCategory = requestedCategory
                    )
                    if (!res.valid) {
                        throw IllegalArgumentException(res.rejectionReason ?: "Unsupported file format.")
                    }
                    validationResult = res
                }

                val verified = validationResult!!
                // Structural container validation for OOXML / ODF office files
                val containerErr = FileSignatureValidator.validateContainerFile(partFile, verified.detectedFormat)
                if (containerErr != null) {
                    throw IllegalArgumentException(containerErr)
                }

                currentCoroutineContext().ensureActive()
                val target = storage.targetFile(draft.id, safeName, keepAttachment)
                finalFile = target
                if (target.exists()) target.delete()
                if (!partFile.renameTo(target)) {
                    partFile.copyTo(target, overwrite = true)
                    partFile.delete()
                }

                // Bounded downsampled thumbnail for photos
                val thumbnailPath = if (verified.category == AttachmentCategory.PHOTO) {
                    val tFile = storage.thumbnailFile(draft.id)
                    thumbFile = tFile
                    generateBoundedThumbnail(target, tFile, maxDimPx = THUMB_MAX_DIM_PX)
                } else null

                // Bounded text preview for safe local text/document/spreadsheet inference context
                val textPreview = if (verified.isTextExtractable) {
                    readBoundedUtf8Preview(target, settings.maxExtractedTextChars)
                } else null

                val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
                val ready = draft.copy(
                    displayName = safeName,
                    mimeType = verified.canonicalMime,
                    detectedFormat = verified.detectedFormat,
                    category = verified.category,
                    sizeBytes = copiedBytes,
                    localPath = target.absolutePath,
                    thumbnailPath = thumbnailPath,
                    sha256 = sha256,
                    status = AttachmentStatus.READY,
                    progress = 1f,
                    errorMessage = null,
                    isTemporary = !keepAttachment,
                    uriPermissionPersisted = persisted,
                    extractedTextPreview = textPreview
                )
                onUpdate(ready)
                ready
            } catch (ce: CancellationException) {
                cleanupPartial(partFile, finalFile, thumbFile, persisted, draft.sourceUri)
                val cancelled = draft.copy(
                    status = AttachmentStatus.CANCELLED,
                    progress = 0f,
                    errorMessage = "Cancelled"
                )
                onUpdate(cancelled)
                throw ce
            } catch (se: SecurityException) {
                cleanupPartial(partFile, finalFile, thumbFile, persisted, draft.sourceUri)
                draft.copy(
                    status = AttachmentStatus.FAILED,
                    progress = 0f,
                    errorMessage = "File permission revoked or denied. Please re-select the file."
                ).also(onUpdate)
            } catch (fnf: FileNotFoundException) {
                cleanupPartial(partFile, finalFile, thumbFile, persisted, draft.sourceUri)
                draft.copy(
                    status = AttachmentStatus.FAILED,
                    progress = 0f,
                    errorMessage = "Selected file is missing or inaccessible."
                ).also(onUpdate)
            } catch (t: Throwable) {
                cleanupPartial(partFile, finalFile, thumbFile, persisted, draft.sourceUri)
                draft.copy(
                    status = AttachmentStatus.FAILED,
                    progress = 0f,
                    errorMessage = t.message ?: "Failed to process attachment."
                ).also(onUpdate)
            }
        }
    }

    private fun cleanupPartial(
        partFile: File,
        finalFile: File?,
        thumbFile: File?,
        persisted: Boolean,
        uriString: String
    ) {
        runCatching { partFile.delete() }
        runCatching { finalFile?.delete() }
        runCatching { thumbFile?.delete() }
        if (persisted) storage.releaseReadPermission(uriString)
    }

    private fun queryMetadata(uri: Uri): Triple<String, Long, String?> {
        var name = "attachment"
        var size = -1L
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) name = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        return Triple(name, size, mime)
    }

    private fun generateBoundedThumbnail(source: File, dest: File, maxDimPx: Int): String? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(source.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            var sample = 1
            while ((bounds.outWidth / sample) > maxDimPx * 2 || (bounds.outHeight / sample) > maxDimPx * 2) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565 // Half memory footprint vs ARGB_8888
            }
            val decoded = BitmapFactory.decodeFile(source.absolutePath, decodeOpts) ?: return@runCatching null
            val scale = minOf(
                maxDimPx.toFloat() / decoded.width.coerceAtLeast(1),
                maxDimPx.toFloat() / decoded.height.coerceAtLeast(1),
                1f
            )
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { if (it !== decoded) decoded.recycle() }
            } else decoded

            FileOutputStream(dest).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 78, out)
            }
            scaled.recycle()
            dest.absolutePath
        }.getOrNull()
    }

    private fun readBoundedUtf8Preview(file: File, maxChars: Int): String? {
        if (maxChars <= 0) return null
        return runCatching {
            val maxBytes = maxChars * 4
            val readBytes = file.inputStream().use { input ->
                val buf = ByteArray(minOf(file.length(), maxBytes.toLong()).toInt().coerceAtLeast(1))
                val n = input.read(buf)
                if (n > 0) buf.copyOf(n) else ByteArray(0)
            }
            if (readBytes.isEmpty()) return@runCatching null
            val text = String(readBytes, Charsets.UTF_8).replace("\u0000", "").trim()
            if (text.length > maxChars) text.take(maxChars) + "\n…[truncated]" else text
        }.getOrNull()
    }

    companion object {
        private const val STREAM_CHUNK_BYTES = 64 * 1024
        private const val HEADER_PROBE_BYTES = 512
        private const val THUMB_MAX_DIM_PX = 256
    }
}
