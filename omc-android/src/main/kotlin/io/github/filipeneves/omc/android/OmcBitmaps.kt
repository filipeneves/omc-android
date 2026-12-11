package io.github.filipeneves.omc.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.filipeneves.omc.OmcFile
import java.io.BufferedInputStream

/**
 * Decoding images of a chapter with downsampling. The header size is already known from
 * [OmcFile.images] (checked against the limits of spec §8.1 when the file was opened), so the
 * sample size is chosen before any pixel is decoded. Animated images decode as their first
 * frame. Geometry never refers to the decoded size: draw the bitmap scaled over image space
 * (spec §3), as [OmcRenderer] does.
 */
public object OmcBitmaps {
    /**
     * The largest power-of-two sample size that keeps the image at least [reqWidth] ×
     * [reqHeight] pixels. 1 when the image is smaller or a size is unknown.
     */
    @JvmStatic
    public fun sampleSize(width: Long, height: Long, reqWidth: Int, reqHeight: Int): Int {
        if (width <= 0 || height <= 0 || reqWidth <= 0 || reqHeight <= 0) return 1
        var s = 1
        while (width / (s * 2) >= reqWidth && height / (s * 2) >= reqHeight) s *= 2
        return s
    }

    /**
     * Decodes the image entry [path], downsampled for an output of about [reqWidth] ×
     * [reqHeight] pixels (pass 0 for full size). Returns null when the image cannot be decoded.
     */
    @JvmStatic
    @JvmOverloads
    public fun decode(file: OmcFile, path: String, reqWidth: Int = 0, reqHeight: Int = 0, config: Bitmap.Config = Bitmap.Config.ARGB_8888): Bitmap? {
        val info = file.images[path]
        val opts = BitmapFactory.Options().apply {
            inSampleSize = if (info != null) sampleSize(info.width, info.height, reqWidth, reqHeight) else 1
            inPreferredConfig = config
        }
        return try {
            BufferedInputStream(file.openStream(path), 64 * 1024).use { BitmapFactory.decodeStream(it, null, opts) }
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}
