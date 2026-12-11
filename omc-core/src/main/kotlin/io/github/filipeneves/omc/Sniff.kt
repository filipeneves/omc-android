package io.github.filipeneves.omc

/* Content checks done before anything is decoded (spec §1, §8.1, §8.4). */

/** The image formats the spec allows (spec §1), as media types. */
public object ImageType {
    /** WebP. */
    public const val WEBP: String = "image/webp"

    /** PNG. */
    public const val PNG: String = "image/png"

    /** JPEG. */
    public const val JPEG: String = "image/jpeg"
}

/** What an image header tells, read without decoding the image. */
public data class ImageInfo(
    /** An [ImageType] value. */
    val type: String,
    /** Width in pixels. */
    val width: Long,
    /** Height in pixels. */
    val height: Long,
    /** An animated WebP or APNG; only allowed to be shown as its first frame (spec §1). */
    val animated: Boolean,
)

private fun ascii(s: String) = IntArray(s.length) { s[it].code }

private fun startsWith(r: CachedReader, sig: IntArray, at: Long = 0): Boolean = sig.indices.all { r.u8(at + it) == sig[it] }

/** The image type from its signature, or null when it is not WebP, PNG or JPEG. */
public fun sniffImage(data: ByteArray): String? = sniffImage(CachedReader(ByteArraySource(data)))

private fun sniffImage(r: CachedReader): String? {
    if (r.length >= 12 && startsWith(r, ascii("RIFF")) && startsWith(r, ascii("WEBP"), 8)) return ImageType.WEBP
    if (startsWith(r, intArrayOf(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))) return ImageType.PNG
    if (r.length >= 3 && startsWith(r, intArrayOf(0xff, 0xd8, 0xff))) return ImageType.JPEG
    return null
}

/**
 * Type, pixel size and animation flag from the image header alone. Null when the header is not
 * a supported image or gives no size.
 */
public fun imageInfo(data: ByteArray): ImageInfo? = imageInfo(CachedReader(ByteArraySource(data)))

/** [imageInfo] for an entry of a source, reading only the header bytes it needs. */
public fun imageInfo(source: OmcSource, offset: Long, size: Long): ImageInfo? = imageInfo(CachedReader(source, offset, size))

private fun imageInfo(r: CachedReader): ImageInfo? {
    val type = sniffImage(r) ?: return null
    val len = r.length
    fun has(i: Long, n: Long) = i + n <= len
    fun u24(i: Long) = r.u8(i).toLong() or (r.u8(i + 1).toLong() shl 8) or (r.u8(i + 2).toLong() shl 16)
    fun chunk(i: Long) = String(CharArray(4) { r.u8(i + it).toChar() })
    when (type) {
        ImageType.WEBP -> {
            if (!has(12, 18)) return null
            return when (chunk(12)) {
                "VP8 " -> ImageInfo(type, (r.u16le(26) and 0x3fff).toLong(), (r.u16le(28) and 0x3fff).toLong(), false)
                "VP8L" -> {
                    if (!has(21, 4)) return null
                    val bits = r.u32le(21)
                    ImageInfo(type, (bits and 0x3fff) + 1, ((bits ushr 14) and 0x3fff) + 1, false)
                }
                "VP8X" -> ImageInfo(type, u24(24) + 1, u24(27) + 1, (r.u8(20) and 0x02) != 0)
                else -> null
            }
        }
        ImageType.PNG -> {
            if (!has(16, 8)) return null
            // APNG: an acTL chunk before the first IDAT.
            var animated = false
            var p = 8L
            while (p + 8 <= len) {
                val n = r.u32be(p)
                val name = chunk(p + 4)
                if (name == "acTL") animated = true
                if (name == "IDAT" || name == "IEND") break
                p += 12 + n
            }
            return ImageInfo(type, r.u32be(16), r.u32be(20), animated)
        }
        else -> {
            var i = 2L
            while (i + 9 < len) {
                if (r.u8(i) != 0xff) {
                    i++
                    continue
                }
                val m = r.u8(i + 1)
                if (m in 0xc0..0xcf && m != 0xc4 && m != 0xc8 && m != 0xcc) {
                    return ImageInfo(type, ((r.u8(i + 7) shl 8) or r.u8(i + 8)).toLong(), ((r.u8(i + 5) shl 8) or r.u8(i + 6)).toLong(), false)
                }
                i += if (m == 0xd8 || m == 0x01 || m in 0xd0..0xd7) 2 else 2 + ((r.u8(i + 2) shl 8) or r.u8(i + 3))
            }
            return null
        }
    }
}

/** A font's leading bytes must match its declared format (spec §8.4). */
public fun fontMagicMatches(format: String, data: ByteArray): Boolean {
    val r = CachedReader(ByteArraySource(data))
    return when (format) {
        FontFormat.WOFF2 -> startsWith(r, ascii("wOF2"))
        FontFormat.TTF -> startsWith(r, intArrayOf(0, 1, 0, 0)) || startsWith(r, ascii("true"))
        FontFormat.OTF -> startsWith(r, ascii("OTTO"))
        else -> false
    }
}

/** Media type per font format. */
public val FONT_MIME: Map<String, String> = mapOf(FontFormat.WOFF2 to "font/woff2", FontFormat.TTF to "font/ttf", FontFormat.OTF to "font/otf")
