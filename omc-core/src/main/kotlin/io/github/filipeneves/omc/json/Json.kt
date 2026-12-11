package io.github.filipeneves.omc.json

/**
 * A JSON value. Objects keep their member order, like JavaScript objects with string keys.
 * Used for `manifest.json` and for the unknown members a manifest keeps (spec §7.2).
 */
public sealed class JsonValue {
    /** This value as JSON text; see [Json.stringify]. */
    override fun toString(): String = Json.stringify(this)
}

/** JSON `null`. */
public object JsonNull : JsonValue()

/** `true` or `false`. */
public data class JsonBool(
    /** The value. */
    val value: Boolean,
) : JsonValue() {
    override fun toString(): String = Json.stringify(this)
}

/** A number. JSON numbers are IEEE 754 doubles, as in JavaScript. */
public data class JsonNumber(
    /** The value. */
    val value: Double,
) : JsonValue() {
    override fun toString(): String = Json.stringify(this)
}

/** A string. */
public data class JsonString(
    /** The value. */
    val value: String,
) : JsonValue() {
    override fun toString(): String = Json.stringify(this)
}

/** An array. */
public data class JsonArray(
    /** The elements, in order. */
    val items: List<JsonValue>,
) : JsonValue() {
    override fun toString(): String = Json.stringify(this)
}

/** An object. Keys are unique; the map keeps their order. */
public data class JsonObject(
    /** The members, in order. */
    val members: Map<String, JsonValue>,
) : JsonValue() {
    /** The member [key], or null when absent. */
    public operator fun get(key: String): JsonValue? = members[key]

    override fun toString(): String = Json.stringify(this)
}

/** Thrown by [Json.parse] for text that is not valid JSON or nests too deep. */
public class JsonParseException(
    message: String,
    /** Offset in the text, in UTF-16 units. */
    public val offset: Int,
    /** True when the error is the depth limit rather than a syntax error. */
    public val tooDeep: Boolean = false,
) : RuntimeException("$message at offset $offset")

/** What [Json.parseDetailed] returns. */
public class JsonParseResult(
    /** The parsed value. When an object repeats a key, the last value wins, as in `JSON.parse`. */
    public val value: JsonValue,
    /** The first key found repeated within one object, in text order, or null. */
    public val duplicateKey: String?,
)

/**
 * A small, strict JSON (RFC 8259) parser and serializer with no dependencies. It finds
 * duplicate keys and enforces a nesting limit, which spec §2 and §8.1 need.
 */
public object Json {
    /** Parses JSON text. Throws [JsonParseException]. */
    public fun parse(text: String, maxDepth: Int = 512): JsonValue = parseDetailed(text, maxDepth).value

    /** Parses JSON text and reports the first duplicate key. Throws [JsonParseException]. */
    public fun parseDetailed(text: String, maxDepth: Int = 512): JsonParseResult {
        val p = Parser(text, maxDepth)
        p.ws()
        val v = p.value(0)
        p.ws()
        if (p.i != text.length) p.fail("Unexpected character")
        return JsonParseResult(v, p.duplicate)
    }

    /**
     * Serialises a value as `JSON.stringify(value, null, indent)` does: members in order, an
     * [indent] of 0 for compact output, numbers as JavaScript prints them, non-finite numbers
     * as `null`, non-ASCII text as is.
     */
    public fun stringify(value: JsonValue, indent: Int = 0): String {
        val sb = StringBuilder()
        write(sb, value, if (indent > 0) " ".repeat(minOf(indent, 10)) else "", "")
        return sb.toString()
    }

    /** Quotes a string as `JSON.stringify` does. */
    public fun quote(s: String): String = StringBuilder().also { quoteTo(it, s) }.toString()

    private fun write(sb: StringBuilder, v: JsonValue, gap: String, indent: String) {
        when (v) {
            JsonNull -> sb.append("null")
            is JsonBool -> sb.append(v.value)
            is JsonNumber -> sb.append(if (v.value.isFinite()) io.github.filipeneves.omc.jsNumText(v.value) else "null")
            is JsonString -> quoteTo(sb, v.value)
            is JsonArray -> {
                if (v.items.isEmpty()) {
                    sb.append("[]")
                    return
                }
                val inner = indent + gap
                sb.append('[')
                v.items.forEachIndexed { i, item ->
                    if (i > 0) sb.append(',')
                    if (gap.isNotEmpty()) sb.append('\n').append(inner)
                    write(sb, item, gap, inner)
                }
                if (gap.isNotEmpty()) sb.append('\n').append(indent)
                sb.append(']')
            }
            is JsonObject -> {
                if (v.members.isEmpty()) {
                    sb.append("{}")
                    return
                }
                val inner = indent + gap
                sb.append('{')
                var first = true
                for ((k, item) in v.members) {
                    if (!first) sb.append(',')
                    first = false
                    if (gap.isNotEmpty()) sb.append('\n').append(inner)
                    quoteTo(sb, k)
                    sb.append(if (gap.isNotEmpty()) ": " else ":")
                    write(sb, item, gap, inner)
                }
                if (gap.isNotEmpty()) sb.append('\n').append(indent)
                sb.append('}')
            }
        }
    }

    private fun quoteTo(sb: StringBuilder, s: String) {
        sb.append('"')
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\b' -> sb.append("\\b")
                c == '\u000C' -> sb.append("\\f")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u").append(String.format("%04x", c.code))
                Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> {
                    sb.append(c).append(s[i + 1])
                    i++
                }
                Character.isSurrogate(c) -> sb.append("\\u").append(String.format("%04x", c.code))
                else -> sb.append(c)
            }
            i++
        }
        sb.append('"')
    }

    private class Parser(val s: String, val maxDepth: Int) {
        var i = 0
        var duplicate: String? = null

        fun fail(msg: String): Nothing = throw JsonParseException(msg, i)

        fun ws() {
            while (i < s.length) {
                val c = s[i]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++ else break
            }
        }

        fun value(depth: Int): JsonValue {
            if (i >= s.length) fail("Unexpected end of JSON")
            return when (val c = s[i]) {
                '{' -> obj(depth + 1)
                '[' -> arr(depth + 1)
                '"' -> JsonString(str())
                't' -> lit("true", JsonBool(true))
                'f' -> lit("false", JsonBool(false))
                'n' -> lit("null", JsonNull)
                else -> if (c == '-' || c in '0'..'9') num() else fail("Unexpected character")
            }
        }

        fun lit(word: String, v: JsonValue): JsonValue {
            if (!s.startsWith(word, i)) fail("Unexpected character")
            i += word.length
            return v
        }

        fun obj(depth: Int): JsonValue {
            if (depth > maxDepth) throw JsonParseException("JSON nests deeper than $maxDepth levels", i, tooDeep = true)
            i++
            val out = LinkedHashMap<String, JsonValue>()
            ws()
            if (i < s.length && s[i] == '}') {
                i++
                return JsonObject(out)
            }
            while (true) {
                ws()
                if (i >= s.length || s[i] != '"') fail("Expected a string key")
                val key = str()
                ws()
                if (i >= s.length || s[i] != ':') fail("Expected ':'")
                i++
                ws()
                // Reported in text order, before the value's own members are read.
                if (duplicate == null && out.containsKey(key)) duplicate = key
                // JSON.parse: the last value wins, at the position of the first.
                out[key] = value(depth)
                ws()
                if (i >= s.length) fail("Unexpected end of JSON")
                when (s[i]) {
                    ',' -> i++
                    '}' -> {
                        i++
                        return JsonObject(out)
                    }
                    else -> fail("Expected ',' or '}'")
                }
            }
        }

        fun arr(depth: Int): JsonValue {
            if (depth > maxDepth) throw JsonParseException("JSON nests deeper than $maxDepth levels", i, tooDeep = true)
            i++
            val out = ArrayList<JsonValue>()
            ws()
            if (i < s.length && s[i] == ']') {
                i++
                return JsonArray(out)
            }
            while (true) {
                ws()
                out.add(value(depth))
                ws()
                if (i >= s.length) fail("Unexpected end of JSON")
                when (s[i]) {
                    ',' -> i++
                    ']' -> {
                        i++
                        return JsonArray(out)
                    }
                    else -> fail("Expected ',' or ']'")
                }
            }
        }

        fun str(): String {
            i++ // opening quote
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) fail("Unterminated string")
                val c = s[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (i >= s.length) fail("Unterminated string")
                        when (val e = s[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) fail("Bad unicode escape")
                                val hex = s.substring(i, i + 4)
                                if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) fail("Bad unicode escape")
                                sb.append(hex.toInt(16).toChar())
                                i += 4
                            }
                            else -> {
                                i--
                                fail("Bad escape '\\$e'")
                            }
                        }
                    }
                    c < ' ' -> {
                        i--
                        fail("Control character in string")
                    }
                    else -> sb.append(c)
                }
            }
        }

        fun num(): JsonValue {
            val start = i
            if (s[i] == '-') i++
            if (i >= s.length) fail("Bad number")
            if (s[i] == '0') {
                i++
            } else if (s[i] in '1'..'9') {
                while (i < s.length && s[i] in '0'..'9') i++
            } else {
                fail("Bad number")
            }
            if (i < s.length && s[i] == '.') {
                i++
                if (i >= s.length || s[i] !in '0'..'9') fail("Bad number")
                while (i < s.length && s[i] in '0'..'9') i++
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                if (i >= s.length || s[i] !in '0'..'9') fail("Bad number")
                while (i < s.length && s[i] in '0'..'9') i++
            }
            return JsonNumber(s.substring(start, i).toDouble())
        }
    }
}
