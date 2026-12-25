package dev.liltorch.mobile

import dev.liltorch.mobile.engine.SseStreamParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SseStreamParserTest {

    @Test
    fun parsesStreamingDeltaChunk() {
        val line = """data: {"choices":[{"delta":{"content":"42"}}]}"""
        val parsed = SseStreamParser.parseLine(line, backendLabel = "NPU", powerModeLabel = "low_balanced")
        assertNotNull(parsed)
        assertEquals("42", parsed?.deltaText)
    }

    @Test
    fun parsesFinalTimingsObject() {
        val line = """data: {"choices":[],"timings":{"cache_n":12,"prompt_n":8,"prompt_ms":120.5,"prompt_per_second":66.4,"predicted_n":24,"predicted_per_second":23.82}}"""
        val parsed = SseStreamParser.parseLine(line, backendLabel = "NPU", powerModeLabel = "balanced", contextLimitTokens = 1024)
        val m = parsed?.metrics
        assertNotNull(m)
        assertEquals(23.82, m!!.tokensPerSecond, 0.001)
        assertEquals(66.4, m.promptTokensPerSecond, 0.001)
        assertEquals(120.5, m.timeToFirstTokenMs, 0.001)
        assertEquals(44, m.contextUsedTokens)
        assertEquals("NPU", m.backendUsed)
    }

    @Test
    fun parsesDoneAndIgnoresComments() {
        assertNull(SseStreamParser.parseLine(": keepalive"))
        assertTrue(SseStreamParser.parseLine("data: [DONE]")?.isDone == true)
    }
}
