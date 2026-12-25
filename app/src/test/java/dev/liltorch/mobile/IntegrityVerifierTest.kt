package dev.liltorch.mobile

import dev.liltorch.mobile.data.security.IntegrityVerifier
import dev.liltorch.mobile.domain.model.VerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream

class IntegrityVerifierTest {

    @Test
    fun computesExactSha256AndClassifies() {
        val data = "LilTorch-offline-test".toByteArray(Charsets.UTF_8)
        val hash = IntegrityVerifier.computeSha256(ByteArrayInputStream(data), data.size.toLong())
        assertEquals(64, hash.length)
        assertEquals(VerificationStatus.VERIFIED_MATCH, IntegrityVerifier.classify(hash, hash.uppercase()))
        assertEquals(VerificationStatus.MISMATCH, IntegrityVerifier.classify(hash, "0".repeat(64)))
        assertEquals(VerificationStatus.COMPUTED_ONLY, IntegrityVerifier.classify(hash, null))
    }
}
