package io.github.filipeneves.omc

import io.github.filipeneves.omc.json.Json
import io.github.filipeneves.omc.json.JsonArray
import io.github.filipeneves.omc.json.JsonNumber
import io.github.filipeneves.omc.json.JsonObject
import io.github.filipeneves.omc.json.JsonParseException
import io.github.filipeneves.omc.json.JsonString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JsonTest {
    @Test
    fun `parses and keeps member order, last duplicate wins in place`() {
        val r = Json.parseDetailed("""{"a":1,"b":[true,null,"x"],"a":3}""")
        val o = r.value as JsonObject
        assertEquals(listOf("a", "b"), o.members.keys.toList())
        assertEquals(JsonNumber(3.0), o["a"])
        assertEquals("a", r.duplicateKey)
    }

    @Test
    fun `reports the first duplicate in text order`() {
        assertEquals("a", Json.parseDetailed("""{"a":1,"a":{"x":1,"x":2}}""").duplicateKey)
        assertEquals("x", Json.parseDetailed("""{"a":{"x":1,"x":2},"a":3}""").duplicateKey)
        assertNull(Json.parseDetailed("""[{"a":1},{"a":2}]""").duplicateKey)
    }

    @Test
    fun `rejects invalid JSON`() {
        for (bad in listOf("", "{", "[1,]", "{\"a\" 1}", "01", "1.", "-", "\"\u0001\"", "\"\\x\"", "tru", "{} x", "NaN")) {
            assertFailsWith<JsonParseException>(bad) { Json.parse(bad) }
        }
    }

    @Test
    fun `enforces the depth limit`() {
        val deep = "[".repeat(65) + "]".repeat(65)
        assertTrue(assertFailsWith<JsonParseException> { Json.parse(deep, 64) }.tooDeep)
        Json.parse("[".repeat(64) + "]".repeat(64), 64)
    }

    @Test
    fun `stringifies like JSON stringify`() {
        val v = Json.parse("""{"n":[1,1.5,-0,1e21,1e-7,0.1],"s":"q\"\\\n\u0001é\u2028","e":{},"a":[]}""")
        assertEquals("{\"n\":[1,1.5,0,1e+21,1e-7,0.1],\"s\":\"q\\\"\\\\\\n\\u0001é\u2028\",\"e\":{},\"a\":[]}", Json.stringify(v))
        assertEquals("{\n  \"a\": [\n    1,\n    {\n      \"b\": \"c\"\n    }\n  ],\n  \"d\": {}\n}", Json.stringify(Json.parse("""{"a":[1,{"b":"c"}],"d":{}}"""), 2))
        assertEquals(JsonString("\uD83D\uDE00"), Json.parse("\"\\ud83d\\ude00\""))
        assertEquals(JsonArray(listOf(JsonNumber(1.0))), Json.parse(" [ 1 ] "))
    }

    @Test
    fun `numbers print as JavaScript prints them`() {
        assertEquals("1", jsNum(1.0))
        assertEquals("10.5", jsNum(10.5))
        assertEquals("100", jsNum(100.0))
        assertEquals("0.1", jsNum(0.1))
        assertEquals("1.5e-7", jsNum(1.5e-7))
        assertEquals("1e+21", jsNum(1e21))
        assertEquals("-2.25", jsNum(-2.25))
        assertEquals("1.00", jsToFixed(1.005, 2)) // the binary value is 1.00499…
        assertEquals("18.60", jsToFixed(20 * 0.93, 2))
        assertEquals(1.0, jsNumber(" 1 "))
        assertEquals(0.0, jsNumber(""))
        assertTrue(jsNumber("1d").isNaN())
    }
}

class FontCheckTest {
    private fun sfnt(tags: List<String>, headMagic: Long = 0x5F0F3CF5L): ByteArray {
        val n = tags.size
        val dirEnd = 12 + 16 * n
        val out = java.io.ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v ushr 8); out.write(v and 0xff) }
        fun u32(v: Long) { u16((v ushr 16).toInt() and 0xffff); u16((v and 0xffff).toInt()) }
        u32(0x00010000L); u16(n); u16(0); u16(0); u16(0)
        tags.forEachIndexed { i, t -> out.write(t.toByteArray()); u32(0); u32(dirEnd + 64L * i); u32(64) }
        tags.forEach { t ->
            val table = ByteArray(64)
            if (t == "head") { table[12] = (headMagic ushr 24).toByte(); table[13] = (headMagic ushr 16).toByte(); table[14] = (headMagic ushr 8).toByte(); table[15] = headMagic.toByte() }
            out.write(table)
        }
        return out.toByteArray()
    }

    @Test
    fun `sfnt structure check`() {
        val ok = listOf("cmap", "glyf", "head", "hhea", "hmtx", "loca", "maxp")
        assertNull(sfntProblem(sfnt(ok)))
        assertEquals("the required table cmap is missing", sfntProblem(sfnt(ok - "cmap")))
        assertEquals("it has no glyph outlines", sfntProblem(sfnt(ok - "glyf")))
        assertEquals("its head table is damaged", sfntProblem(sfnt(ok, headMagic = 1)))
        assertEquals("table cmap runs past the end of the file", sfntProblem(sfnt(ok).copyOf(12 + 16 * 7 + 10)))
        assertEquals("it is not a TrueType or OpenType font", sfntProblem("wOF2xxxxxxxxxxxx".toByteArray()))
    }
}
