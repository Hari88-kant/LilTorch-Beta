package dev.liltorch.mobile

import dev.liltorch.mobile.domain.model.ExecutionBackend
import dev.liltorch.mobile.domain.runtime.CorrectnessValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrectnessValidatorTest {

    @Test
    fun detectsHexagonRepeatedNumberCorruption() {
        val corrupt = "1 2 3 4 5 6 7 8 9 10 11 12 13 14 15"
        assertTrue(CorrectnessValidator.detectCorruption(corrupt))
    }

    @Test
    fun detectsRepeatedWordLoop() {
        val loop = "hello hello hello hello hello hello hello world"
        assertTrue(CorrectnessValidator.detectCorruption(loop))
    }

    @Test
    fun passesStandardCorrectnessPrompts() {
        val responses = mapOf(
            "math_add" to "17 plus 25 equals 42.",
            "math_mul" to "12 multiplied by 9 is 108.",
            "geo_india" to "The capital of India is New Delhi.",
            "py_reverse" to "Use `s[::-1]` to reverse a string in Python.",
            "ram_storage" to "RAM is fast, temporary working memory used by active apps. Storage holds files and apps permanently even after power off. RAM is much smaller in capacity than storage on a phone. Both work together so apps load from storage into RAM to run."
        )
        val results = CorrectnessValidator.standardPrompts.map { prompt ->
            CorrectnessValidator.evaluatePrompt(
                prompt = prompt,
                response = responses.getValue(prompt.id),
                tokensPerSecond = 24.0,
                ttftMs = 150.0
            )
        }
        val summary = CorrectnessValidator.summarize(ExecutionBackend.NPU_HEXAGON, results)
        assertTrue(summary.correctnessPassed)
        assertFalse(summary.corruptionDetected)
        assertEquals(5, summary.passedCount)
    }

    @Test
    fun failsWrongAnswerWithoutFalseCorruptionFlag() {
        val mathPrompt = CorrectnessValidator.standardPrompts.first { it.id == "math_add" }
        val res = CorrectnessValidator.evaluatePrompt(mathPrompt, "The answer is 41.", 12.0, 200.0)
        assertFalse(res.passed)
        assertFalse(res.corruptionDetected)
    }
}
