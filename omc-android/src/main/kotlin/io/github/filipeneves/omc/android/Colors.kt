package io.github.filipeneves.omc.android

import android.graphics.Color

/**
 * Converts a manifest colour to an Android colour int. Accepts `#RGB`, `#RGBA`, `#RRGGBB` and
 * `#RRGGBBAA` (CSS order: alpha last) and CSS colour names Android knows. Anything else gives
 * [fallback], white by default: a canvas ignores an invalid colour and keeps painting white,
 * which is what the JavaScript renderer then shows.
 */
public fun parseOmcColor(value: String?, fallback: Int = Color.WHITE): Int {
    val s = value?.trim() ?: return fallback
    if (s.startsWith("#")) {
        val h = s.substring(1)
        if (h.isEmpty() || !h.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return fallback
        fun d(c: Char) = Character.digit(c, 16)
        return when (h.length) {
            3 -> Color.argb(255, d(h[0]) * 17, d(h[1]) * 17, d(h[2]) * 17)
            4 -> Color.argb(d(h[3]) * 17, d(h[0]) * 17, d(h[1]) * 17, d(h[2]) * 17)
            6 -> Color.argb(255, h.substring(0, 2).toInt(16), h.substring(2, 4).toInt(16), h.substring(4, 6).toInt(16))
            8 -> Color.argb(h.substring(6, 8).toInt(16), h.substring(0, 2).toInt(16), h.substring(2, 4).toInt(16), h.substring(4, 6).toInt(16))
            else -> fallback
        }
    }
    return try {
        Color.parseColor(s)
    } catch (_: IllegalArgumentException) {
        fallback
    }
}
