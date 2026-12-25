package dev.liltorch.mobile.data.security

import dev.liltorch.mobile.domain.model.VerificationStatus
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest

/**
 * Streaming SHA-256 integrity verifier safe for multi-gigabyte GGUF model files.
 */
object IntegrityVerifier {
    private const val BUFFER_SIZE = 1024 * 1024 // 1 MiB streaming chunks

    fun computeSha256(
        file: File,
        onProgress: (Float) -> Unit = {}
    ): String {
        val total = file.length().coerceAtLeast(1L)
        return FileInputStream(file).use { input ->
            computeSha256(input, total, onProgress)
        }
    }

    fun computeSha256(
        input: InputStream,
        totalBytes: Long = 0L,
        onProgress: (Float) -> Unit = {}
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        var readTotal = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
            readTotal += read
            if (totalBytes > 0L) {
                onProgress((readTotal.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun classify(actualSha256: String, expectedSha256: String?): VerificationStatus {
        if (expectedSha256.isNullOrBlank()) return VerificationStatus.COMPUTED_ONLY
        return if (actualSha256.equals(expectedSha256.trim(), ignoreCase = true)) {
            VerificationStatus.VERIFIED_MATCH
        } else {
            VerificationStatus.MISMATCH
        }
    }
}
