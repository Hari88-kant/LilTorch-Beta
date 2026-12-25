package dev.liltorch.mobile.data.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.liltorch.mobile.data.local.ModelDao
import dev.liltorch.mobile.data.local.ModelEntity
import dev.liltorch.mobile.data.security.IntegrityVerifier
import dev.liltorch.mobile.domain.format.ModelFormatRegistry
import dev.liltorch.mobile.domain.model.ModelRecord
import dev.liltorch.mobile.domain.model.VerificationStatus
import dev.liltorch.mobile.domain.runtime.ReferenceBenchmarks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Extensible provider abstraction so future remote/LAN/USB model sources can plug in cleanly
 * alongside local Android Storage Access Framework imports.
 */
interface ModelStorageProvider {
    val providerId: String
    fun observeModels(): Flow<List<ModelRecord>>
    suspend fun totalStorageBytes(): Long
    suspend fun importFromUri(
        uri: Uri,
        expectedSha256: String? = null,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result<ModelRecord>
    suspend fun verifyModel(id: String, expectedSha256: String? = null, onProgress: (Float) -> Unit = {}): Result<ModelRecord>
    suspend fun deleteModel(id: String): Result<Unit>
}

class LocalModelRepository(
    private val context: Context,
    private val modelDao: ModelDao
) : ModelStorageProvider {

    override val providerId: String = "local_saf_private"

    private val modelsDir: File
        get() = File(context.filesDir, "models").apply { if (!exists()) mkdirs() }

    override fun observeModels(): Flow<List<ModelRecord>> =
        modelDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override suspend fun totalStorageBytes(): Long = withContext(Dispatchers.IO) {
        modelsDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    override suspend fun importFromUri(
        uri: Uri,
        expectedSha256: String?,
        onProgress: (Float, String) -> Unit
    ): Result<ModelRecord> = withContext(Dispatchers.IO) {
        runCatching {
            val (fileName, reportedSize) = queryDisplayNameAndSize(uri)
            val adapter = ModelFormatRegistry.adapterFor(fileName)
                ?: throw IllegalArgumentException(
                    "Unsupported model format for '$fileName'. Supported: ${ModelFormatRegistry.supportedFormats().joinToString(", ")}"
                )

            val freeBytes = modelsDir.usableSpace
            if (reportedSize > 0L && freeBytes < reportedSize + 256L * 1024L * 1024L) {
                throw IllegalStateException(
                    "Insufficient storage space to import $fileName (need ~%.2f GiB, %.2f GiB free)."
                        .format(reportedSize / GIB, freeBytes / GIB)
                )
            }

            val id = UUID.randomUUID().toString()
            val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val tempFile = File(modelsDir, "$id-$safeName.part")
            val finalFile = File(modelsDir, "$id-$safeName")

            try {
                onProgress(0.02f, "Copying & hashing $fileName...")
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(1024 * 1024)
                var totalCopied = 0L

                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            totalCopied += read
                            if (reportedSize > 0L) {
                                val pct = (totalCopied.toFloat() / reportedSize.toFloat()).coerceIn(0f, 0.94f)
                                onProgress(pct, "Importing %.2f / %.2f GiB...".format(totalCopied / GIB, reportedSize / GIB))
                            }
                        }
                        output.fd.sync()
                    }
                } ?: throw IllegalStateException("Could not open selected document via Storage Access Framework.")

                onProgress(0.96f, "Parsing GGUF header metadata...")
                val metadata = adapter.parseMetadata(tempFile).getOrThrow()

                if (!tempFile.renameTo(finalFile)) {
                    throw IllegalStateException("Failed to finalize imported model file.")
                }

                val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
                val autoExpected = expectedSha256?.takeIf { it.isNotBlank() }
                    ?: if (fileName.equals(ReferenceBenchmarks.MODEL_NAME, ignoreCase = true)) {
                        ReferenceBenchmarks.MODEL_SHA256
                    } else null
                val verification = IntegrityVerifier.classify(sha256, autoExpected)

                val record = ModelRecord(
                    id = id,
                    displayName = metadata.modelName?.takeIf { it.isNotBlank() }
                        ?: fileName.removeSuffix(".gguf").removeSuffix(".GGUF"),
                    fileName = fileName,
                    localPath = finalFile.absolutePath,
                    format = metadata.format,
                    sizeBytes = finalFile.length(),
                    sha256 = sha256,
                    expectedSha256 = autoExpected,
                    verificationStatus = verification,
                    architecture = metadata.architecture,
                    parameterCountLabel = metadata.parameterCountLabel,
                    quantization = metadata.quantization,
                    trainedContextLength = metadata.trainedContextLength,
                    ggufVersion = metadata.formatVersion,
                    tensorCount = metadata.tensorCount,
                    chatTemplateHint = metadata.chatTemplateHint,
                    importedAtMs = System.currentTimeMillis()
                )
                modelDao.upsert(ModelEntity.fromDomain(record))
                onProgress(1f, "Imported ${record.displayName}")
                record
            } catch (t: Throwable) {
                runCatching { tempFile.delete() }
                runCatching { finalFile.delete() }
                throw t
            }
        }
    }

    override suspend fun verifyModel(
        id: String,
        expectedSha256: String?,
        onProgress: (Float) -> Unit
    ): Result<ModelRecord> = withContext(Dispatchers.IO) {
        runCatching {
            val entity = modelDao.getById(id) ?: throw IllegalArgumentException("Model not found.")
            val file = File(entity.localPath)
            if (!file.exists()) throw IllegalStateException("Model file missing on disk.")
            val sha = IntegrityVerifier.computeSha256(file, onProgress)
            val expected = expectedSha256?.takeIf { it.isNotBlank() } ?: entity.expectedSha256
            val status = IntegrityVerifier.classify(sha, expected)
            val updated = entity.toDomain().copy(
                sha256 = sha,
                expectedSha256 = expected,
                verificationStatus = status
            )
            modelDao.upsert(ModelEntity.fromDomain(updated))
            updated
        }
    }

    override suspend fun deleteModel(id: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val entity = modelDao.getById(id) ?: return@runCatching
            runCatching { File(entity.localPath).delete() }
            modelDao.deleteById(id)
        }
    }

    private fun queryDisplayNameAndSize(uri: Uri): Pair<String, Long> {
        var name = "model.gguf"
        var size = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) name = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        return name to size
    }

    companion object {
        private const val GIB = 1024.0 * 1024.0 * 1024.0
    }
}
