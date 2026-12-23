package io.github.artcraftandroid.capcraft.ai

/**
 * Pure-Kotlin RFC 8259 JSON parser and serializer.
 *
 * Used across AI provider adapters, local storage, and the AI-to-Template JSON engine so both
 * Android (API 29+) and JVM JUnit unit tests share identical strict behavior without relying on
 * mocked `org.json` stubs or extra Maven dependencies.
 */
sealed class JsonValue {
    data class Obj(val entries: LinkedHashMap<String, JsonValue>) : JsonValue() {
        operator fun get(key: String): JsonValue? = entries[key]
        fun str(key: String): String? = (entries[key] as? Str)?.value
        fun num(key: String): Double? = (entries[key] as? Num)?.value
        fun int(key: String): Int? = num(key)?.takeIf { it.isFinite() }?.toInt()
        fun long(key: String): Long? = num(key)?.takeIf { it.isFinite() }?.toLong()
        fun bool(key: String): Boolean? = (entries[key] as? Bool)?.value
        fun obj(key: String): Obj? = entries[key] as? Obj
        fun arr(key: String): Arr? = entries[key] as? Arr
        fun isNull(key: String): Boolean = entries[key] == null || entries[key] === Null
    }

    data class Arr(val items: List<JsonValue>) : JsonValue() {
        val size: Int get() = items.size
        operator fun get(index: Int): JsonValue? = items.getOrNull(index)
        fun strList(): List<String> = items.mapNotNull { (it as? Str)?.value }
        fun objList(): List<Obj> = items.mapNotNull { it as? Obj }
    }

    data class Str(val value: String) : JsonValue()
    data class Num(val value: Double) : JsonValue()
    data class Bool(val value: Boolean) : JsonValue()
    data object Null : JsonValue()
}

class JsonParseException(message: String) : Exception(message)

object JsonCodec {
    private const val MAX_DEPTH = 64
    private const val MAX_INPUT_CHARS = 4 * 1024 * 1024

    fun parse(input: String): JsonValue {
        if (input.length > MAX_INPUT_CHARS) {
            throw JsonParseException("JSON payload exceeds maximum allowed size (${MAX_INPUT_CHARS} chars).")
        }
        val parser = Parser(input)
        val value = parser.parseValue(0)
        parser.skipWhitespace()
        if (!parser.eof()) {
            throw JsonParseException("Unexpected trailing character at index ${parser.pos}.")
        }
        return value
    }

    fun parseObject(input: String): JsonValue.Obj =
        parse(input) as? JsonValue.Obj ?: throw JsonParseException("Expected a JSON object.")

    fun objOf(vararg pairs: Pair<String, JsonValue?>): JsonValue.Obj {
        val map = LinkedHashMap<String, JsonValue>()
        for ((k, v) in pairs) {
            if (v != null) map[k] = v
        }
        return JsonValue.Obj(map)
    }

    fun arrOf(items: List<JsonValue>): JsonValue.Arr = JsonValue.Arr(items)

    fun str(value: String): JsonValue.Str = JsonValue.Str(value)
    fun num(value: Number): JsonValue.Num = JsonValue.Num(value.toDouble())
    fun bool(value: Boolean): JsonValue.Bool = JsonValue.Bool(value)

    fun stringify(value: JsonValue, pretty: Boolean = false): String {
        val sb = StringBuilder(256)
        writeValue(value, sb, pretty, 0)
        return sb.toString()
    }

    private fun writeValue(value: JsonValue, sb: StringBuilder, pretty: Boolean, depth: Int) {
        when (value) {
            is JsonValue.Null -> sb.append("null")
            is JsonValue.Bool -> sb.append(if (value.value) "true" else "false")
            is JsonValue.Num -> {
                val d = value.value
                if (!d.isFinite()) {
                    sb.append("null")
                } else if (d == kotlin.math.floor(d) && d >= Long.MIN_VALUE / 2.0 && d <= Long.MAX_VALUE / 2.0 && d.toString().indexOf('E') < 0) {
                    sb.append(d.toLong())
                } else {
                    sb.append(d)
                }
            }
            is JsonValue.Str -> writeString(value.value, sb)
            is JsonValue.Arr -> {
                if (value.items.isEmpty()) {
                    sb.append("[]")
                    return
                }
                sb.append('[')
                value.items.forEachIndexed { idx, item ->
                    if (idx > 0) sb.append(',')
                    if (pretty) {
                        sb.append('\n')
                        repeat((depth + 1) * 2) { sb.append(' ') }
                    }
                    writeValue(item, sb, pretty, depth + 1)
                }
                if (pretty) {
                    sb.append('\n')
                    repeat(depth * 2) { sb.append(' ') }
                }
                sb.append(']')
            }
            is JsonValue.Obj -> {
                if (value.entries.isEmpty()) {
                    sb.append("{}")
                    return
                }
                sb.append('{')
                var first = true
                for ((k, v) in value.entries) {
                    if (!first) sb.append(',')
                    first = false
                    if (pretty) {
                        sb.append('\n')
                        repeat((depth + 1) * 2) { sb.append(' ') }
                    }
                    writeString(k, sb)
                    sb.append(if (pretty) ": " else ":")
                    writeValue(v, sb, pretty, depth + 1)
                }
                if (pretty) {
                    sb.append('\n')
                    repeat(depth * 2) { sb.append(' ') }
                }
                sb.append('}')
            }
        }
    }

    private fun writeString(s: String, sb: StringBuilder) {
        sb.append('"')
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append("\\u%04x".format(ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }

    private class Parser(private val src: String) {
        var pos = 0

        fun eof(): Boolean = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length) {
                when (src[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        fun parseValue(depth: Int): JsonValue {
            if (depth > MAX_DEPTH) {
                throw JsonParseException("JSON nesting exceeds max depth ($MAX_DEPTH).")
            }
            skipWhitespace()
            if (eof()) throw JsonParseException("Unexpected end of JSON input.")
            return when (val c = src[pos]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> JsonValue.Str(parseString())
                't' -> parseLiteral("true", JsonValue.Bool(true))
                'f' -> parseLiteral("false", JsonValue.Bool(false))
                'n' -> parseLiteral("null", JsonValue.Null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw JsonParseException("Unexpected character '$c' at index $pos.")
            }
        }

        private fun parseObject(depth: Int): JsonValue.Obj {
            pos++ // '{'
            val map = LinkedHashMap<String, JsonValue>()
            skipWhitespace()
            if (!eof() && src[pos] == '}') {
                pos++
                return JsonValue.Obj(map)
            }
            while (true) {
                skipWhitespace()
                if (eof() || src[pos] != '"') {
                    throw JsonParseException("Expected object key string at index $pos.")
                }
                val key = parseString()
                skipWhitespace()
                if (eof() || src[pos] != ':') {
                    throw JsonParseException("Expected ':' after key at index $pos.")
                }
                pos++
                map[key] = parseValue(depth)
                skipWhitespace()
                if (eof()) throw JsonParseException("Unterminated JSON object.")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JsonValue.Obj(map)
                    }
                    else -> throw JsonParseException("Expected ',' or '}' in object at index $pos.")
                }
            }
        }

        private fun parseArray(depth: Int): JsonValue.Arr {
            pos++ // '['
            val list = ArrayList<JsonValue>()
            skipWhitespace()
            if (!eof() && src[pos] == ']') {
                pos++
                return JsonValue.Arr(list)
            }
            while (true) {
                list += parseValue(depth)
                skipWhitespace()
                if (eof()) throw JsonParseException("Unterminated JSON array.")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return JsonValue.Arr(list)
                    }
                    else -> throw JsonParseException("Expected ',' or ']' in array at index $pos.")
                }
            }
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (pos >= src.length) throw JsonParseException("Unterminated escape sequence.")
                        val esc = src[pos++]
                        when (esc) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw JsonParseException("Incomplete unicode escape.")
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw JsonParseException("Invalid unicode escape '\\u$hex'.")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw JsonParseException("Invalid escape '\\$esc'.")
                        }
                    }
                    c.code < 0x20 -> throw JsonParseException("Unescaped control character in string at index ${pos - 1}.")
                    else -> sb.append(c)
                }
            }
            throw JsonParseException("Unterminated JSON string.")
        }

        private fun parseLiteral(expected: String, result: JsonValue): JsonValue {
            if (!src.startsWith(expected, pos)) {
                throw JsonParseException("Expected '$expected' at index $pos.")
            }
            pos += expected.length
            return result
        }

        private fun parseNumber(): JsonValue.Num {
            val start = pos
            if (src[pos] == '-') pos++
            if (eof()) throw JsonParseException("Invalid number at index $start.")
            if (src[pos] == '0') {
                pos++
            } else if (src[pos] in '1'..'9') {
                while (!eof() && src[pos] in '0'..'9') pos++
            } else {
                throw JsonParseException("Invalid number at index $start.")
            }
            if (!eof() && src[pos] == '.') {
                pos++
                if (eof() || src[pos] !in '0'..'9') {
                    throw JsonParseException("Invalid fraction in number at index $start.")
                }
                while (!eof() && src[pos] in '0'..'9') pos++
            }
            if (!eof() && (src[pos] == 'e' || src[pos] == 'E')) {
                pos++
                if (!eof() && (src[pos] == '+' || src[pos] == '-')) pos++
                if (eof() || src[pos] !in '0'..'9') {
                    throw JsonParseException("Invalid exponent in number at index $start.")
                }
                while (!eof() && src[pos] in '0'..'9') pos++
            }
            val parsed = src.substring(start, pos).toDoubleOrNull()
                ?: throw JsonParseException("Could not parse number at index $start.")
            if (!parsed.isFinite()) throw JsonParseException("Non-finite number at index $start.")
            return JsonValue.Num(parsed)
        }
    }
}
