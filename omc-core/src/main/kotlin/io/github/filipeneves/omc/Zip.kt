package io.github.filipeneves.omc

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.CRC32

/*
 * The `.omc` container: a ZIP archive whose entries are all STORE (spec §1, §8.2).
 * Every entry is a plain byte range of the file, so reading needs no decompression.
 */

/** One archive entry from the central directory, checked against spec §8.2. */
public data class ZipEntry(
    /** Entry name. */
    val name: String,
    /** Byte offset of the entry's data in the archive. */
    val offset: Long,
    /** Size in bytes (stored, so the same compressed and uncompressed). */
    val size: Long,
)

/** A file to put in an archive with [writeZip]. */
public class ZipInput(
    /** Entry name. */
    public val name: String,
    /** Contents. */
    public val data: ByteArray,
)

private const val EOCD_SIG = 0x06054b50L
private const val CEN_SIG = 0x02014b50L
private const val LOC_SIG = 0x04034b50L
private val ENTRY_NAME = Regex("^[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*$")
private const val MIB = 1024 * 1024

/** The entry-name rules of spec §1. Also applies to every path a manifest references. */
public fun isValidEntryName(name: String?): Boolean =
    name != null && name.isNotEmpty() && name.length <= OmcLimits.NAME_BYTES && ENTRY_NAME.matches(name) &&
        name.split("/").none { it == "." || it == ".." }

/** Lists the entries of an archive in memory; see the [OmcSource] overload. */
public fun readZipEntries(bytes: ByteArray): List<ZipEntry> = readZipEntries(ByteArraySource(bytes))

/**
 * Lists the archive's file entries through the central directory and applies every
 * structural rule of spec §8.2. Directory entries are skipped. Throws [OmcError].
 */
public fun readZipEntries(source: OmcSource): List<ZipEntry> {
    val len = source.size
    if (len > OmcLimits.ARCHIVE_BYTES) throw OmcError(OmcErrorCode.LIMIT, "The file is larger than the 2 GiB limit.")
    if (len < 22) throw OmcError(OmcErrorCode.NOT_ZIP, "The file is too small to be an .omc archive.")
    val r = CachedReader(source)

    // End of central directory: the last 22 bytes, plus a comment of up to 64 KiB.
    val tailStart = maxOf(0L, len - 22 - 0xffff)
    val tail = source.readFully(tailStart, (len - tailStart).toInt())
    fun tail32(i: Long): Long {
        val k = (i - tailStart).toInt()
        return (tail[k].toLong() and 0xff) or ((tail[k + 1].toLong() and 0xff) shl 8) or
            ((tail[k + 2].toLong() and 0xff) shl 16) or ((tail[k + 3].toLong() and 0xff) shl 24)
    }
    var eocd = -1L
    var i = len - 22
    while (i >= tailStart) {
        if (tail32(i) == EOCD_SIG) {
            eocd = i
            break
        }
        i--
    }
    if (eocd < 0) throw OmcError(OmcErrorCode.NOT_ZIP, "Not a ZIP archive (no central directory).")
    val count = r.u16le(eocd + 10)
    val cdOffset = r.u32le(eocd + 16)
    if (count == 0xffff || cdOffset == 0xffffffffL) throw OmcError(OmcErrorCode.ZIP64, "ZIP64 archives are not allowed.")
    if (count > OmcLimits.ENTRIES) throw OmcError(OmcErrorCode.LIMIT, "The archive has $count entries; the limit is ${OmcLimits.ENTRIES}.")

    val entries = ArrayList<ZipEntry>()
    val seen = HashSet<String>()
    var p = cdOffset
    repeat(count) {
        if (p + 46 > len || r.u32le(p) != CEN_SIG) throw OmcError(OmcErrorCode.CORRUPT, "Corrupt central directory.")
        val madeByHost = r.u8(p + 5)
        val flags = r.u16le(p + 8)
        val method = r.u16le(p + 10)
        val compSize = r.u32le(p + 20)
        val size = r.u32le(p + 24)
        val nameLen = r.u16le(p + 28)
        val extraLen = r.u16le(p + 30)
        val commentLen = r.u16le(p + 32)
        val externalAttrs = r.u32le(p + 38)
        val localOffset = r.u32le(p + 42)
        if (p + 46 + nameLen > len) throw OmcError(OmcErrorCode.CORRUPT, "Corrupt central directory.")
        val nameBytes = r.bytes(p + 46, nameLen)
        val name = String(nameBytes, Charsets.UTF_8)
        p += 46L + nameLen + extraLen + commentLen

        val isDir = name.endsWith("/")
        if (!isValidEntryName(if (isDir) name.dropLast(1) else name)) throw OmcError(OmcErrorCode.ENTRY_NAME, "Unsafe or invalid entry name \"$name\".")
        val key = name.lowercase(Locale.ROOT)
        if (!seen.add(key)) throw OmcError(OmcErrorCode.ENTRY_NAME, "Duplicate entry \"$name\".")
        if (flags and 0x0001 != 0) throw OmcError(OmcErrorCode.ENCRYPTED, "$name is encrypted.")
        if (madeByHost == 3 && ((externalAttrs ushr 16) and 0xF000L) == 0xA000L) throw OmcError(OmcErrorCode.SYMLINK, "$name is a symbolic link.")
        if (method != 0 || compSize != size) throw OmcError(OmcErrorCode.COMPRESSED, "$name is compressed; .omc entries must use STORE.")
        if (size > OmcLimits.ENTRY_BYTES) throw OmcError(OmcErrorCode.LIMIT, "$name is larger than the ${OmcLimits.ENTRY_BYTES / MIB} MiB entry limit.")
        if (isDir) return@repeat

        if (localOffset + 30 > len || r.u32le(localOffset) != LOC_SIG) throw OmcError(OmcErrorCode.CORRUPT, "$name: bad local header.")
        val localFlags = r.u16le(localOffset + 6)
        val localMethod = r.u16le(localOffset + 8)
        val localNameLen = r.u16le(localOffset + 26)
        val localExtraLen = r.u16le(localOffset + 28)
        if (localFlags and 0x0001 != 0) throw OmcError(OmcErrorCode.ENCRYPTED, "$name is encrypted.")
        if (localFlags and 0x0008 != 0) throw OmcError(OmcErrorCode.DATA_DESCRIPTOR, "$name uses a data descriptor.")
        if (localMethod != 0) throw OmcError(OmcErrorCode.COMPRESSED, "$name is compressed; .omc entries must use STORE.")
        if (localOffset + 30 + localNameLen > len || !r.bytes(localOffset + 30, localNameLen).contentEquals(nameBytes)) {
            throw OmcError(OmcErrorCode.CORRUPT, "$name: the local header names a different file.")
        }
        val dataStart = localOffset + 30 + localNameLen + localExtraLen
        if (dataStart + size > len) throw OmcError(OmcErrorCode.CORRUPT, "$name runs past the end of the file.")
        entries.add(ZipEntry(name, dataStart, size))
    }
    return entries
}

/** CRC-32 (ISO-HDLC), as ZIP uses it. */
public fun crc32(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Long =
    CRC32().apply { update(data, offset, length) }.value

/**
 * Writes a STORE-only ZIP: `mimetype` first with no extra field (its data at byte 38), sizes and
 * CRC in every local header, no data descriptors, no ZIP64, a fixed timestamp so the same input
 * gives the same bytes. Entries keep the given order after `mimetype`.
 */
public fun writeZip(files: List<ZipInput>): ByteArray {
    val out = ByteArrayOutputStream()
    writeZip(files, out)
    return out.toByteArray()
}

/** [writeZip] to a stream. Nothing is written when a check fails. */
public fun writeZip(files: List<ZipInput>, out: OutputStream) {
    val all = listOf(ZipInput("mimetype", OMC_MIMETYPE.toByteArray(Charsets.US_ASCII))) + files.filter { it.name != "mimetype" }
    if (all.size > OmcLimits.ENTRIES) throw OmcError(OmcErrorCode.LIMIT, "${all.size} entries; the limit is ${OmcLimits.ENTRIES}.")
    val seen = HashSet<String>()
    class Prepared(val name: ByteArray, val data: ByteArray, val crc: Long)
    val prepared = all.map { f ->
        if (!isValidEntryName(f.name)) throw OmcError(OmcErrorCode.ENTRY_NAME, "Invalid entry name \"${f.name}\".")
        if (!seen.add(f.name.lowercase(Locale.ROOT))) throw OmcError(OmcErrorCode.ENTRY_NAME, "Duplicate entry \"${f.name}\".")
        if (f.data.size > OmcLimits.ENTRY_BYTES) throw OmcError(OmcErrorCode.LIMIT, "${f.name} is larger than the 256 MiB entry limit.")
        Prepared(f.name.toByteArray(Charsets.UTF_8), f.data, crc32(f.data))
    }
    val localSize = prepared.sumOf { 30L + it.name.size + it.data.size }
    val centralSize = prepared.sumOf { 46L + it.name.size }
    val total = localSize + centralSize + 22
    if (total > OmcLimits.ARCHIVE_BYTES) throw OmcError(OmcErrorCode.LIMIT, "The archive would be larger than the 2 GiB limit.")

    val w = LeWriter(out)
    val dosTime = 0
    val dosDate = (0 shl 9) or (1 shl 5) or 1 // 1980-01-01
    val offsets = ArrayList<Long>()
    for (f in prepared) {
        offsets.add(w.pos)
        w.u32(LOC_SIG)
        w.u16(10) // version needed: 1.0
        w.u16(0) // flags: no encryption, no data descriptor
        w.u16(0) // STORE
        w.u16(dosTime)
        w.u16(dosDate)
        w.u32(f.crc)
        w.u32(f.data.size.toLong())
        w.u32(f.data.size.toLong())
        w.u16(f.name.size)
        w.u16(0) // no extra field
        w.bytes(f.name)
        w.bytes(f.data)
    }
    val cdStart = w.pos
    prepared.forEachIndexed { i, f ->
        w.u32(CEN_SIG)
        w.u16(20) // made by: MS-DOS host, spec 2.0
        w.u16(10)
        w.u16(0)
        w.u16(0)
        w.u16(dosTime)
        w.u16(dosDate)
        w.u32(f.crc)
        w.u32(f.data.size.toLong())
        w.u32(f.data.size.toLong())
        w.u16(f.name.size)
        w.u16(0)
        w.u16(0)
        w.u16(0)
        w.u16(0)
        w.u32(0)
        w.u32(offsets[i])
        w.bytes(f.name)
    }
    val cdSize = w.pos - cdStart
    w.u32(EOCD_SIG)
    w.u16(0)
    w.u16(0)
    w.u16(prepared.size)
    w.u16(prepared.size)
    w.u32(cdSize)
    w.u32(cdStart)
    w.u16(0)
    out.flush()
}

private class LeWriter(private val out: OutputStream) {
    var pos = 0L
    fun u16(v: Int) {
        out.write(v and 0xff)
        out.write((v ushr 8) and 0xff)
        pos += 2
    }

    fun u32(v: Long) {
        u16((v and 0xffff).toInt())
        u16(((v ushr 16) and 0xffff).toInt())
    }

    fun bytes(b: ByteArray) {
        out.write(b)
        pos += b.size
    }
}
