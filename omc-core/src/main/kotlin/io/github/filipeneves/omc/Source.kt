package io.github.filipeneves.omc

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Random access to the bytes of an archive. The reader only ever asks for bounded ranges
 * (spec §8.2), so a chapter on disk is never loaded whole. Implementations must allow reads
 * from several threads at once.
 */
public interface OmcSource : Closeable {
    /** Total size in bytes. */
    public val size: Long

    /**
     * Reads up to [length] bytes at [position] into [dest] at [offset]. Returns the number of
     * bytes read, or -1 at the end of the source.
     */
    public fun read(position: Long, dest: ByteArray, offset: Int, length: Int): Int

    /**
     * The bytes `[position, position + length)` as a read-only buffer. Implementations return a
     * view without copying where they can (a wrapped array, a memory-mapped file).
     */
    public fun slice(position: Long, length: Long): ByteBuffer {
        require(length <= Int.MAX_VALUE) { "Slice too large" }
        return ByteBuffer.wrap(readFully(position, length.toInt())).asReadOnlyBuffer()
    }

    /** Releases the source. The default does nothing. */
    override fun close() {}
}

/**
 * Reads exactly [length] bytes at [position]. Throws [OmcError] with code `corrupt` when fewer
 * bytes are available: spec §8.2 requires checking that every read returned its full size.
 */
public fun OmcSource.readFully(position: Long, length: Int): ByteArray {
    val out = ByteArray(length)
    var done = 0
    while (done < length) {
        val n = read(position + done, out, done, length - done)
        if (n <= 0) throw OmcError(OmcErrorCode.CORRUPT, "Unexpected end of file at byte ${position + done}.")
        done += n
    }
    return out
}

/** An [InputStream] over `[position, position + length)` of a source, bounded to that range. */
public fun OmcSource.inputStream(position: Long, length: Long): InputStream = SourceInputStream(this, position, length)

private class SourceInputStream(private val src: OmcSource, private var pos: Long, length: Long) : InputStream() {
    private val end = pos + length
    private var mark = pos

    override fun read(): Int {
        val b = ByteArray(1)
        return if (read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (pos >= end) return -1
        val n = src.read(pos, b, off, minOf(len.toLong(), end - pos).toInt())
        if (n <= 0) throw IOException("Unexpected end of archive")
        pos += n
        return n
    }

    override fun skip(n: Long): Long {
        val k = maxOf(0L, minOf(n, end - pos))
        pos += k
        return k
    }

    override fun available(): Int = minOf(Int.MAX_VALUE.toLong(), end - pos).toInt()
    override fun markSupported(): Boolean = true

    @Synchronized
    override fun mark(readlimit: Int) {
        mark = pos
    }

    @Synchronized
    override fun reset() {
        pos = mark
    }
}

/** A source over bytes already in memory. Slices are views of the array, not copies. */
public class ByteArraySource(
    /** The bytes. They must not change while the source is in use. */
    public val bytes: ByteArray,
    private val offset: Int = 0,
    private val length: Int = bytes.size - offset,
) : OmcSource {
    init {
        require(offset >= 0 && length >= 0 && offset + length <= bytes.size) { "Range outside the array" }
    }

    override val size: Long get() = length.toLong()

    override fun read(position: Long, dest: ByteArray, offset: Int, length: Int): Int {
        if (position >= this.length) return -1
        val n = minOf(length.toLong(), this.length - position).toInt()
        System.arraycopy(bytes, this.offset + position.toInt(), dest, offset, n)
        return n
    }

    override fun slice(position: Long, length: Long): ByteBuffer {
        require(position >= 0 && length >= 0 && position + length <= this.length) { "Range outside the source" }
        return ByteBuffer.wrap(bytes, offset + position.toInt(), length.toInt()).slice().asReadOnlyBuffer()
    }
}

/**
 * A source over a file, read with positional reads (safe from several threads). Large slices
 * are memory-mapped. Close it when done, or close the [OmcFile] that owns it.
 */
public class FileSource(file: File) : OmcSource {
    private val raf = RandomAccessFile(file, "r")
    private val channel: FileChannel = raf.channel
    override val size: Long = channel.size()

    override fun read(position: Long, dest: ByteArray, offset: Int, length: Int): Int {
        if (position >= size) return -1
        return channel.read(ByteBuffer.wrap(dest, offset, length), position)
    }

    override fun slice(position: Long, length: Long): ByteBuffer {
        require(position >= 0 && length >= 0 && position + length <= size) { "Range outside the source" }
        if (length < MAP_THRESHOLD) return ByteBuffer.wrap(readFully(position, length.toInt())).asReadOnlyBuffer()
        return channel.map(FileChannel.MapMode.READ_ONLY, position, length)
    }

    override fun close() {
        raf.close()
    }

    private companion object {
        const val MAP_THRESHOLD = 64L * 1024
    }
}

/** Byte access with a small block cache, for parsing headers through a source. */
internal class CachedReader(private val src: OmcSource, private val base: Long = 0, val length: Long = src.size - base) {
    private val direct: ByteArray? = (src as? ByteArraySource)?.takeIf { base == 0L && length == src.size }?.let { s ->
        if (s.size == s.bytes.size.toLong()) s.bytes else null
    }
    private var blockStart = -1L
    private var block = ByteArray(0)

    /** The byte at [i] (0–255), or -1 outside the range (like `undefined` in JavaScript). */
    fun u8(i: Long): Int {
        if (i < 0 || i >= length) return -1
        direct?.let { return it[i.toInt()].toInt() and 0xff }
        if (i < blockStart || i >= blockStart + block.size) {
            blockStart = (i / BLOCK) * BLOCK
            val n = minOf(BLOCK.toLong(), length - blockStart).toInt()
            block = src.readFully(base + blockStart, n)
        }
        return block[(i - blockStart).toInt()].toInt() and 0xff
    }

    fun u16le(i: Long): Int = u8(i) or (u8(i + 1) shl 8)
    fun u16be(i: Long): Int = (u8(i) shl 8) or u8(i + 1)
    fun u32le(i: Long): Long = (u8(i).toLong() or (u8(i + 1).toLong() shl 8) or (u8(i + 2).toLong() shl 16) or (u8(i + 3).toLong() shl 24))
    fun u32be(i: Long): Long = ((u8(i).toLong() shl 24) or (u8(i + 1).toLong() shl 16) or (u8(i + 2).toLong() shl 8) or u8(i + 3).toLong())
    fun bytes(i: Long, n: Int): ByteArray = ByteArray(n) { u8(i + it).toByte() }

    private companion object {
        const val BLOCK = 64 * 1024
    }
}
