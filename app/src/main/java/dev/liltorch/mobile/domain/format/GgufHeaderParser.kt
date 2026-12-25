package dev.liltorch.mobile.domain.format

import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Real binary GGUF v2/v3 header parser.
 * Reads magic (`GGUF`), version, tensor count, and key-value metadata directly from the model
 * header without loading multi-gigabyte tensor weights into RAM.
 */
class GgufModelFormatAdapter : ModelFormatAdapter {
    override val formatId: String = "GGUF"
    override val supportedExtensions: Set<String> = setOf(".gguf")

    override fun parseMetadata(file: File): Result<ParsedModelMetadata> = runCatching {
        FileInputStream(file).use { fis ->
            BufferedInputStream(fis, 64 * 1024).use { bis ->
                GgufHeaderParser.parse(bis, file.name)
            }
        }
    }
}

object GgufHeaderParser {
    private const val GGUF_MAGIC = 0x46554747 // "GGUF" little-endian
    private const val MAX_STRING_BYTES = 16 * 1024 * 1024 // guard against malformed headers
    private const val MAX_ARRAY_SKIP = 100_000L
    private const val MAX_KV_PAIRS_TO_READ = 256

    // gguf_metadata_value_type enum values
    private const val TYPE_UINT8 = 0
    private const val TYPE_INT8 = 1
    private const val TYPE_UINT16 = 2
    private const val TYPE_INT16 = 3
    private const val TYPE_UINT32 = 4
    private const val TYPE_INT32 = 5
    private const val TYPE_FLOAT32 = 6
    private const val TYPE_BOOL = 7
    private const val TYPE_STRING = 8
    private const val TYPE_ARRAY = 9
    private const val TYPE_UINT64 = 10
    private const val TYPE_INT64 = 11
    private const val TYPE_FLOAT64 = 12

    fun parse(input: InputStream, fallbackFileName: String = ""): ParsedModelMetadata {
        val reader = LittleEndianReader(input)
        val magic = reader.readInt32LE()
        require(magic == GGUF_MAGIC) { "Not a valid GGUF file (bad magic header)." }

        val version = reader.readInt32LE()
        require(version in 2..3) { "Unsupported GGUF version: $version (expected v2 or v3)." }

        val tensorCount = reader.readInt64LE()
        val metadataKvCount = reader.readInt64LE().coerceAtMost(MAX_KV_PAIRS_TO_READ.toLong())

        var arch: String? = null
        var name: String? = null
        var sizeLabel: String? = null
        var ctxLen: Int? = null
        var chatTemplate: String? = null
        var fileTypeCode: Int? = null

        for (i in 0 until metadataKvCount) {
            val key = reader.readString()
            val valueType = reader.readInt32LE()

            when (key) {
                "general.architecture" -> if (valueType == TYPE_STRING) arch = reader.readString() else skipValue(reader, valueType)
                "general.name" -> if (valueType == TYPE_STRING) name = reader.readString() else skipValue(reader, valueType)
                "general.size_label" -> if (valueType == TYPE_STRING) sizeLabel = reader.readString() else skipValue(reader, valueType)
                "general.file_type" -> if (valueType == TYPE_UINT32 || valueType == TYPE_INT32) fileTypeCode = reader.readInt32LE() else skipValue(reader, valueType)
                "tokenizer.chat_template" -> {
                    if (valueType == TYPE_STRING) {
                        val tmpl = reader.readString()
                        chatTemplate = when {
                            tmpl.contains("<|im_start|>") -> "ChatML"
                            tmpl.contains("<|start_header_id|>") -> "Llama-3"
                            tmpl.contains("[INST]") -> "Mistral"
                            tmpl.contains("<start_of_turn>") -> "Gemma"
                            else -> "Custom"
                        }
                    } else {
                        skipValue(reader, valueType)
                    }
                }
                else -> {
                    if (key.endsWith(".context_length") && (valueType == TYPE_UINT32 || valueType == TYPE_INT32)) {
                        ctxLen = reader.readInt32LE()
                    } else {
                        // Stop gracefully if encountering huge non-essential tokenizer arrays after key metadata
                        if (valueType == TYPE_ARRAY && key.startsWith("tokenizer.ggml.") && arch != null && name != null && ctxLen != null) {
                            break
                        }
                        skipValue(reader, valueType)
                    }
                }
            }
        }

        val quant = inferQuantization(fileTypeCode, fallbackFileName)
        return ParsedModelMetadata(
            format = "GGUF",
            architecture = arch,
            modelName = name,
            parameterCountLabel = sizeLabel ?: inferParamLabelFromName(fallbackFileName),
            quantization = quant,
            trainedContextLength = ctxLen,
            formatVersion = version,
            tensorCount = tensorCount,
            chatTemplateHint = chatTemplate
        )
    }

    private fun inferQuantization(fileTypeCode: Int?, fileName: String): String? {
        val fromCode = when (fileTypeCode) {
            0 -> "F32"
            1 -> "F16"
            2 -> "Q4_0"
            3 -> "Q4_1"
            7 -> "Q8_0"
            8 -> "Q5_0"
            9 -> "Q5_1"
            10 -> "Q2_K"
            11 -> "Q3_K_S"
            12 -> "Q3_K_M"
            13 -> "Q3_K_L"
            14 -> "Q4_K_S"
            15 -> "Q4_K_M"
            16 -> "Q5_K_S"
            17 -> "Q5_K_M"
            18 -> "Q6_K"
            else -> null
        }
        if (fromCode != null) return fromCode
        val match = Regex("""(Q[2-8]_[0-9A-Z_]+|IQ[1-4]_[A-Z_]+|F16|F32|BF16)""", RegexOption.IGNORE_CASE)
            .find(fileName)
        return match?.value?.uppercase()
    }

    private fun inferParamLabelFromName(fileName: String): String? {
        val match = Regex("""(\d+(?:\.\d+)?[BM])""", RegexOption.IGNORE_CASE).find(fileName)
        return match?.value?.uppercase()
    }

    private fun skipValue(reader: LittleEndianReader, valueType: Int) {
        when (valueType) {
            TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> reader.skipBytes(1)
            TYPE_UINT16, TYPE_INT16 -> reader.skipBytes(2)
            TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> reader.skipBytes(4)
            TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> reader.skipBytes(8)
            TYPE_STRING -> {
                val len = reader.readInt64LE()
                require(len in 0..MAX_STRING_BYTES) { "Invalid GGUF string length: $len" }
                reader.skipBytes(len)
            }
            TYPE_ARRAY -> {
                val elemType = reader.readInt32LE()
                val count = reader.readInt64LE()
                require(count in 0..MAX_ARRAY_SKIP) { "GGUF array exceeds safe skip limit: $count" }
                val fixedSize = fixedElementSize(elemType)
                if (fixedSize > 0) {
                    reader.skipBytes(count * fixedSize)
                } else {
                    for (j in 0 until count) {
                        skipValue(reader, elemType)
                    }
                }
            }
            else -> throw IllegalArgumentException("Unknown GGUF metadata type: $valueType")
        }
    }

    private fun fixedElementSize(valueType: Int): Int = when (valueType) {
        TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> 1
        TYPE_UINT16, TYPE_INT16 -> 2
        TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> 4
        TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> 8
        else -> -1
    }

    private class LittleEndianReader(private val input: InputStream) {
        private val buf8 = ByteArray(8)

        private fun readFully(target: ByteArray, length: Int) {
            var offset = 0
            while (offset < length) {
                val read = input.read(target, offset, length - offset)
                if (read <= 0) throw EOFException("Unexpected end of GGUF header")
                offset += read
            }
        }

        fun readInt32LE(): Int {
            readFully(buf8, 4)
            return ByteBuffer.wrap(buf8, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        }

        fun readInt64LE(): Long {
            readFully(buf8, 8)
            return ByteBuffer.wrap(buf8, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long
        }

        fun readString(): String {
            val len = readInt64LE()
            require(len in 0..MAX_STRING_BYTES) { "Invalid GGUF string length: $len" }
            val bytes = ByteArray(len.toInt())
            readFully(bytes, bytes.size)
            return String(bytes, Charsets.UTF_8)
        }

        fun skipBytes(count: Long) {
            var remaining = count
            val scratch = ByteArray(minOf(count, 4096L).toInt().coerceAtLeast(1))
            while (remaining > 0) {
                val toRead = minOf(remaining, scratch.size.toLong()).toInt()
                val read = input.read(scratch, 0, toRead)
                if (read <= 0) throw EOFException("Unexpected EOF while skipping GGUF metadata")
                remaining -= read
            }
        }
    }
}
