package io.github.filipeneves.omc

import java.math.BigDecimal
import java.math.RoundingMode

/*
 * Small helpers that reproduce JavaScript semantics the reference library relies on, so that
 * the port gives the same results: white space as `/\s/` sees it, `String.prototype.trim`,
 * number-to-string conversion and `Number.prototype.toFixed`.
 */

/** Whether a UTF-16 unit is white space for a JavaScript `\s` (WhiteSpace and LineTerminator). */
internal fun isJsSpace(c: Char): Boolean = when (c) {
    '\t', '\n', '\u000B', '\u000C', '\r', ' ', ' ', ' ', ' ', ' ',
    ' ', ' ', '　', '﻿' -> true
    else -> c in ' '..' '
}

/** `/\s/.test(s)`. */
internal fun hasJsSpace(s: String): Boolean = s.any(::isJsSpace)

/** `/^\s+$/.test(s)`. */
internal fun isAllJsSpace(s: String): Boolean = s.isNotEmpty() && s.all(::isJsSpace)

/** `String.prototype.trim`. */
internal fun jsTrim(s: String): String {
    var a = 0
    var z = s.length
    while (a < z && isJsSpace(s[a])) a++
    while (z > a && isJsSpace(s[z - 1])) z--
    return s.substring(a, z)
}

/** `String(n)` for a number, as JavaScript prints it (1 → "1", 10.5 → "10.5", NaN → "NaN"). */
internal fun jsNum(d: Double): String {
    if (d.isNaN()) return "NaN"
    if (d.isInfinite()) return if (d > 0) "Infinity" else "-Infinity"
    if (d == 0.0) return "0"
    val abs = Math.abs(d)
    if (d == Math.rint(d) && abs < 1e21) return BigDecimal(d).toPlainString()
    val bd = BigDecimal(d.toString()).stripTrailingZeros()
    if (abs >= 1e-6 && abs < 1e21) return bd.toPlainString()
    // Exponent form, as JavaScript writes it: 1.5e-7, 2e+21.
    val unscaled = bd.unscaledValue().abs().toString()
    val exp = unscaled.length - 1 - bd.scale()
    val mantissa = if (unscaled.length == 1) unscaled else unscaled[0] + "." + unscaled.substring(1)
    return (if (d < 0) "-" else "") + mantissa + "e" + (if (exp >= 0) "+" else "-") + Math.abs(exp)
}

/** `Number.prototype.toFixed(digits)`: rounds the exact binary value, ties away from zero. */
internal fun jsToFixed(d: Double, digits: Int): String =
    if (!d.isFinite()) jsNum(d) else BigDecimal(d).setScale(digits, RoundingMode.HALF_UP).toPlainString()

private val JS_DECIMAL = Regex("^[+-]?((\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?|Infinity)$")

/** `Number(s)` for a string. */
internal fun jsNumber(s: String): Double {
    val t = jsTrim(s)
    if (t.isEmpty()) return 0.0
    val lower = t.lowercase()
    val radix = when {
        lower.startsWith("0x") -> 16
        lower.startsWith("0o") -> 8
        lower.startsWith("0b") -> 2
        else -> 0
    }
    if (radix != 0) return t.substring(2).toBigIntegerOrNull(radix)?.toDouble() ?: Double.NaN
    if (!JS_DECIMAL.matches(t)) return Double.NaN
    return when (t) {
        "Infinity", "+Infinity" -> Double.POSITIVE_INFINITY
        "-Infinity" -> Double.NEGATIVE_INFINITY
        else -> t.toDouble()
    }
}

/** `Math.pow`; V8 and `StrictMath` both use fdlibm, so results agree to the last bit. */
internal fun jsPow(a: Double, b: Double): Double = StrictMath.pow(a, b)

/** [jsNum] for the JSON module. */
internal fun jsNumText(d: Double): String = jsNum(d)
