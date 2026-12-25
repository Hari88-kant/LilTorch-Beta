package dev.liltorch.mobile

import dev.liltorch.mobile.domain.format.GgufHeaderParser
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GgufHeaderParserTest {

    @Test
    fun parsesSyntheticGgufV3Header() {
        val bytes = buildSyntheticGguf(
            version = 3,
            tensorCount = 310L,
            kvEntries = listOf(
                KvEntry.Str("general.architecture", "qwen2"),
                KvEntry.Str("general.name", "Qwen2.5-3B-Instruct"),
                KvEntry.UInt32("general.file_type", 2), // Q4_0
                KvEntry.UInt32("qwen2.context_length", 32768),
                KvEntry.Str("tokenizer.chat_template", "<|im_start|>user\n{{ content }}<|im_end|>")
            )
        )
        val parsed = GgufHeaderParser.parse(ByteArrayInputStream(bytes), "Qwen2.5-3B-Instruct-Q4_0.gguf")
        assertEquals("GGUF", parsed.format)
        assertEquals("qwen2", parsed.architecture)
        assertEquals("Qwen2.5-3B-Instruct", parsed.modelName)
        assertEquals("Q4_0", parsed.quantization)
        assertEquals(32768, parsed.trainedContextLength)
        assertEquals(3, parsed.formatVersion)
        assertEquals(310L, parsed.tensorCount)
        assertEquals("ChatML", parsed.chatTemplateHint)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidMagic() {
        val bad = byteArrayOf(1, 2, 3, 4, 3, 0, 0, 0)
        GgufHeaderParser.parse(ByteArrayInputStream(bad), "bad.gguf")
    }

    private sealed class KvEntry(val key: String) {
        class Str(key: String, val value: String) : KvEntry(key)
        class UInt32(key: String, val value: Int) : KvEntry(key)
    }

    private fun buildSyntheticGguf(version: Int, tensorCount: Long, kvEntries: List<KvEntry>): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeInt(v: Int) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        fun writeLong(v: Long) = out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
        fun writeStr(s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            writeLong(b.size.toLong())
            out.write(b)
        }
        writeInt(0x46554747) // "GGUF"
        writeInt(version)
        writeLong(tensorCount)
        writeLong(kvEntries.size.toLong())
        kvEntries.forEach { entry ->
            writeStr(entry.key)
            when (entry) {
                is KvEntry.Str -> {
                    writeInt(8) // TYPE_STRING
                    writeStr(entry.value)
                }
                is KvEntry.UInt32 -> {
                    writeInt(4) // TYPE_UINT32
                    writeInt(entry.value)
                }
            }
        }
        return out.toByteArray()
    }
}
