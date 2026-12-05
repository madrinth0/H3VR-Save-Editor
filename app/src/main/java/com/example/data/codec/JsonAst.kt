package com.example.data.codec

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Lossless JSON AST preserving exact object key order (LinkedHashMap) and exact numeric
 * representation (integer vs floating-point) so round-trip saving of H3VR2 .json.gz files
 * never drops unknown keys or alters untouched values.
 */
sealed class JsonNode {
    data class Obj(val entries: LinkedHashMap<String, JsonNode>) : JsonNode() {
        fun copyWith(key: String, value: JsonNode): Obj {
            val next = LinkedHashMap(entries)
            next[key] = value
            return Obj(next)
        }

        fun copyWithout(key: String): Obj {
            val next = LinkedHashMap(entries)
            next.remove(key)
            return Obj(next)
        }
    }

    data class Arr(val items: List<JsonNode>) : JsonNode()

    data class Str(val value: String) : JsonNode()

    data class Num(val raw: String, val isIntegral: Boolean) : JsonNode() {
        fun asLongOrNull(): Long? = raw.toLongOrNull() ?: raw.toDoubleOrNull()?.toLong()
        fun asDoubleOrNull(): Double? = raw.toDoubleOrNull()

        companion object {
            fun ofLong(value: Long): Num = Num(value.toString(), isIntegral = true)
            fun ofDouble(value: Double): Num {
                val safe = if (value.isFinite()) value else 0.0
                val formatted = if (safe % 1.0 == 0.0 && safe >= Long.MIN_VALUE && safe <= Long.MAX_VALUE) {
                    "${safe.toLong()}.0"
                } else {
                    safe.toString()
                }
                return Num(formatted, isIntegral = false)
            }
        }
    }

    data class Bool(val value: Boolean) : JsonNode()

    data object Null : JsonNode()
}

sealed interface PathSegment {
    data class Key(val name: String) : PathSegment
    data class Index(val index: Int) : PathSegment
}

data class JsonPath(val segments: List<PathSegment>) {
    fun child(key: String): JsonPath = JsonPath(segments + PathSegment.Key(key))
    fun child(index: Int): JsonPath = JsonPath(segments + PathSegment.Index(index))

    fun toDisplayString(): String = buildString {
        segments.forEachIndexed { idx, seg ->
            when (seg) {
                is PathSegment.Key -> {
                    if (idx > 0) append('.')
                    append(seg.name)
                }
                is PathSegment.Index -> {
                    append('[').append(seg.index).append(']')
                }
            }
        }
    }

    fun lastKeyOrNull(): String? = (segments.lastOrNull() as? PathSegment.Key)?.name

    companion object {
        val ROOT = JsonPath(emptyList())
    }
}

object JsonAstCodec {
    fun parse(text: String): JsonNode {
        val cleaned = if (text.startsWith("\uFEFF")) text.substring(1) else text
        val parser = Parser(cleaned)
        val result = parser.parseValue()
        parser.skipWhitespace()
        if (!parser.isAtEnd()) {
            throw IllegalArgumentException("Unexpected trailing token at position ${parser.pos}")
        }
        return result
    }

    fun serialize(node: JsonNode, pretty: Boolean = false): String {
        val sb = StringBuilder()
        writeNode(node, sb, pretty, 0)
        return sb.toString()
    }

    fun getAtPath(root: JsonNode, path: JsonPath): JsonNode? {
        var current: JsonNode = root
        for (segment in path.segments) {
            current = when (segment) {
                is PathSegment.Key -> (current as? JsonNode.Obj)?.entries?.get(segment.name) ?: return null
                is PathSegment.Index -> (current as? JsonNode.Arr)?.items?.getOrNull(segment.index) ?: return null
            }
        }
        return current
    }

    fun updateAtPath(root: JsonNode, path: JsonPath, transform: (JsonNode) -> JsonNode): JsonNode {
        if (path.segments.isEmpty()) return transform(root)
        return updateRecursive(root, path.segments, 0, transform)
    }

    fun setAtPath(root: JsonNode, path: JsonPath, newValue: JsonNode): JsonNode {
        return updateAtPath(root, path) { newValue }
    }

    private fun updateRecursive(
        node: JsonNode,
        segments: List<PathSegment>,
        depth: Int,
        transform: (JsonNode) -> JsonNode
    ): JsonNode {
        if (depth == segments.size) return transform(node)
        val seg = segments[depth]
        return when (seg) {
            is PathSegment.Key -> {
                val obj = node as? JsonNode.Obj ?: return node
                val existing = obj.entries[seg.name]
                if (existing == null && depth == segments.lastIndex) {
                    obj.copyWith(seg.name, transform(JsonNode.Null))
                } else if (existing != null) {
                    obj.copyWith(seg.name, updateRecursive(existing, segments, depth + 1, transform))
                } else {
                    node
                }
            }
            is PathSegment.Index -> {
                val arr = node as? JsonNode.Arr ?: return node
                if (seg.index !in arr.items.indices) return node
                val updatedItems = arr.items.toMutableList()
                updatedItems[seg.index] = updateRecursive(arr.items[seg.index], segments, depth + 1, transform)
                JsonNode.Arr(updatedItems)
            }
        }
    }

    private fun writeNode(node: JsonNode, sb: StringBuilder, pretty: Boolean, indent: Int) {
        when (node) {
            is JsonNode.Null -> sb.append("null")
            is JsonNode.Bool -> sb.append(if (node.value) "true" else "false")
            is JsonNode.Num -> sb.append(node.raw)
            is JsonNode.Str -> writeEscapedString(node.value, sb)
            is JsonNode.Arr -> {
                if (node.items.isEmpty()) {
                    sb.append("[]")
                    return
                }
                sb.append('[')
                node.items.forEachIndexed { idx, item ->
                    if (idx > 0) sb.append(',')
                    if (pretty) {
                        sb.append('\n')
                        appendIndent(sb, indent + 1)
                    }
                    writeNode(item, sb, pretty, indent + 1)
                }
                if (pretty) {
                    sb.append('\n')
                    appendIndent(sb, indent)
                }
                sb.append(']')
            }
            is JsonNode.Obj -> {
                if (node.entries.isEmpty()) {
                    sb.append("{}")
                    return
                }
                sb.append('{')
                var first = true
                for ((k, v) in node.entries) {
                    if (!first) sb.append(',')
                    first = false
                    if (pretty) {
                        sb.append('\n')
                        appendIndent(sb, indent + 1)
                    }
                    writeEscapedString(k, sb)
                    sb.append(if (pretty) ": " else ":")
                    writeNode(v, sb, pretty, indent + 1)
                }
                if (pretty) {
                    sb.append('\n')
                    appendIndent(sb, indent)
                }
                sb.append('}')
            }
        }
    }

    private fun appendIndent(sb: StringBuilder, level: Int) {
        repeat(level * 2) { sb.append(' ') }
    }

    private fun writeEscapedString(value: String, sb: StringBuilder) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format("\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    private class Parser(private val src: String) {
        var pos: Int = 0
            private set

        fun isAtEnd(): Boolean = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        fun parseValue(): JsonNode {
            skipWhitespace()
            if (isAtEnd()) throw IllegalArgumentException("Unexpected end of JSON input")
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JsonNode.Str(parseString())
                't', 'f' -> parseBoolean()
                'n' -> parseNull()
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected character '${src[pos]}' at position $pos")
            }
        }

        private fun parseObject(): JsonNode.Obj {
            expect('{')
            val map = LinkedHashMap<String, JsonNode>()
            skipWhitespace()
            if (!isAtEnd() && src[pos] == '}') {
                pos++
                return JsonNode.Obj(map)
            }
            while (true) {
                skipWhitespace()
                if (isAtEnd() || src[pos] != '"') {
                    throw IllegalArgumentException("Expected string key at position $pos")
                }
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                if (isAtEnd()) throw IllegalArgumentException("Unterminated object")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JsonNode.Obj(map)
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at position $pos")
                }
            }
        }

        private fun parseArray(): JsonNode.Arr {
            expect('[')
            val list = mutableListOf<JsonNode>()
            skipWhitespace()
            if (!isAtEnd() && src[pos] == ']') {
                pos++
                return JsonNode.Arr(list)
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                if (isAtEnd()) throw IllegalArgumentException("Unterminated array")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return JsonNode.Arr(list)
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at position $pos")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw IllegalArgumentException("Unterminated escape sequence")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) {
                                    throw IllegalArgumentException("Incomplete unicode escape at position $pos")
                                }
                                val hex = src.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc' at position $pos")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated string literal")
        }

        private fun parseBoolean(): JsonNode.Bool {
            return if (src.startsWith("true", pos)) {
                pos += 4
                JsonNode.Bool(true)
            } else if (src.startsWith("false", pos)) {
                pos += 5
                JsonNode.Bool(false)
            } else {
                throw IllegalArgumentException("Invalid boolean literal at position $pos")
            }
        }

        private fun parseNull(): JsonNode.Null {
            if (src.startsWith("null", pos)) {
                pos += 4
                return JsonNode.Null
            }
            throw IllegalArgumentException("Invalid null literal at position $pos")
        }

        private fun parseNumber(): JsonNode.Num {
            val start = pos
            var isIntegral = true
            if (src[pos] == '-') pos++
            if (pos >= src.length || src[pos] !in '0'..'9') {
                throw IllegalArgumentException("Invalid number at position $start")
            }
            if (src[pos] == '0') {
                pos++
            } else {
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && src[pos] == '.') {
                isIntegral = false
                pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Expected fraction digit at position $pos")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isIntegral = false
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                if (pos >= src.length || src[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Expected exponent digit at position $pos")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val raw = src.substring(start, pos)
            return JsonNode.Num(raw = raw, isIntegral = isIntegral)
        }

        private fun expect(expected: Char) {
            if (isAtEnd() || src[pos] != expected) {
                throw IllegalArgumentException("Expected '$expected' at position $pos")
            }
            pos++
        }
    }
}

data class DecodedSavePayload(
    val root: JsonNode,
    val wasGzipped: Boolean,
    val rawByteSize: Int,
    val decodedTextSize: Int,
    val originalPrettyPrinted: Boolean
)

/**
 * Handles transparent GZIP decompression/recompression for H3VR2 .json.gz files
 * as well as uncompressed .json files.
 */
object GzipJsonCodec {
    private const val GZIP_MAGIC_0: Byte = 0x1F.toByte()
    private const val GZIP_MAGIC_1: Byte = 0x8B.toByte()

    fun isGzipped(bytes: ByteArray): Boolean {
        return bytes.size >= 2 && bytes[0] == GZIP_MAGIC_0 && bytes[1] == GZIP_MAGIC_1
    }

    fun decode(bytes: ByteArray): DecodedSavePayload {
        val gzipped = isGzipped(bytes)
        val textBytes = if (gzipped) {
            GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
        } else {
            bytes
        }
        val text = textBytes.toString(StandardCharsets.UTF_8)
        val root = JsonAstCodec.parse(text)
        val pretty = text.contains('\n')
        return DecodedSavePayload(
            root = root,
            wasGzipped = gzipped,
            rawByteSize = bytes.size,
            decodedTextSize = textBytes.size,
            originalPrettyPrinted = pretty
        )
    }

    fun encode(node: JsonNode, compressAsGzip: Boolean, pretty: Boolean = false): ByteArray {
        val jsonText = JsonAstCodec.serialize(node, pretty = pretty)
        val utf8Bytes = jsonText.toByteArray(StandardCharsets.UTF_8)
        if (!compressAsGzip) return utf8Bytes
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { gz ->
            gz.write(utf8Bytes)
        }
        return out.toByteArray()
    }
}
