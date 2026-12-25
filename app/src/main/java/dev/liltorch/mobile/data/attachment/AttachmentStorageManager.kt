package dev.liltorch.mobile.data.attachment

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import dev.liltorch.mobile.domain.model.ChatAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Manages private internal attachment directories (ephemeral cache vs user-retained private files),
 * disk headroom checks, stale temp file sweeping, and scoped SAF URI permission retention/release.
 */
class AttachmentStorageManager(private val context: Context) {

    val tempDir: File
        get() = File(context.cacheDir, "attachments_tmp").apply { if (!exists()) mkdirs() }

    val keptDir: File
        get() = File(context.filesDir, "attachments").apply { if (!exists()) mkdirs() }

    val thumbDir: File
        get() = File(context.cacheDir, "attachment_thumbs").apply { if (!exists()) mkdirs() }

    fun hasSufficientSpace(neededBytes: Long, keepPersistent: Boolean): Boolean {
        val dir = if (keepPersistent) keptDir else tempDir
        val reserveBytes = 128L * 1024L * 1024L // Protect app + OS headroom
        return dir.usableSpace >= neededBytes + reserveBytes
    }

    fun targetFile(id: String, safeName: String, keepPersistent: Boolean): File {
        val dir = if (keepPersistent) keptDir else tempDir
        return File(dir, "${id}_${safeName}")
    }

    fun tempPartFile(id: String): File = File(tempDir, "${id}.part")

    fun thumbnailFile(id: String): File = File(thumbDir, "${id}.jpg")

    fun retainReadPermission(uri: Uri): Boolean = runCatching {
        context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION
        )
        true
    }.getOrElse { err ->
        Log.d(TAG, "Persistable read permission unavailable for URI (normal for Photo Picker): ${err.message}")
        false
    }

    fun releaseReadPermission(uriString: String) {
        runCatching {
            val uri = Uri.parse(uriString)
            context.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    fun deleteAttachmentFiles(attachment: ChatAttachment) {
        attachment.localPath?.let { path -> runCatching { File(path).delete() } }
        attachment.thumbnailPath?.let { path -> runCatching { File(path).delete() } }
        runCatching { tempPartFile(attachment.id).delete() }
        if (attachment.uriPermissionPersisted) {
            releaseReadPermission(attachment.sourceUri)
        }
    }

    suspend fun cleanupStaleTempFiles(maxAgeHours: Int = 24): Int = withContext(Dispatchers.IO) {
        val cutoffMs = System.currentTimeMillis() - (maxAgeHours.coerceAtLeast(1) * 3_600_000L)
        var removed = 0
        listOf(tempDir, thumbDir).forEach { dir ->
            dir.listFiles()?.forEach { file ->
                if (file.name.endsWith(".part") || file.lastModified() < cutoffMs) {
                    if (runCatching { file.delete() }.getOrDefault(false)) removed++
                }
            }
        }
        removed
    }

    suspend fun clearTempCache(): Long = withContext(Dispatchers.IO) {
        var freed = 0L
        tempDir.listFiles()?.forEach { f ->
            val len = f.length()
            if (runCatching { f.delete() }.getOrDefault(false)) freed += len
        }
        freed
    }

    suspend fun clearAllAttachments() = withContext(Dispatchers.IO) {
        listOf(tempDir, keptDir, thumbDir).forEach { dir ->
            dir.listFiles()?.forEach { f -> runCatching { f.delete() } }
        }
    }

    suspend fun totalTempBytes(): Long = withContext(Dispatchers.IO) {
        (tempDir.listFiles()?.sumOf { it.length() } ?: 0L) +
            (thumbDir.listFiles()?.sumOf { it.length() } ?: 0L)
    }

    suspend fun totalKeptBytes(): Long = withContext(Dispatchers.IO) {
        keptDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    companion object {
        private const val TAG = "LilTorchAttachStorage"
    }
}
