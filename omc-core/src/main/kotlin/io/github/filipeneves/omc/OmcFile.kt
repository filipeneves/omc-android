package io.github.filipeneves.omc

import io.github.filipeneves.omc.json.Json
import io.github.filipeneves.omc.json.JsonArray
import io.github.filipeneves.omc.json.JsonBool
import io.github.filipeneves.omc.json.JsonNull
import io.github.filipeneves.omc.json.JsonNumber
import io.github.filipeneves.omc.json.JsonObject
import io.github.filipeneves.omc.json.JsonParseException
import io.github.filipeneves.omc.json.JsonString
import io.github.filipeneves.omc.json.JsonValue
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * An opened chapter. Entries are read in place: nothing is extracted or decompressed, and a
 * chapter opened from a [File] is never loaded whole. Close it to release the file.
 */
public class OmcFile internal constructor(
    /** The archive. */
    public val source: OmcSource,
    /** The normalised manifest (spec §7.2 fallbacks applied, missing optional assets removed). */
    public val manifest: OmcManifest,
    /** Archive entries in central-directory order, with their data offsets. */
    public val entries: List<ZipEntry>,
    /** Header info of every page, cover and patch image, by path. */
    public val images: Map<String, ImageInfo>,
    warnings: List<String>,
) : Closeable {
    /**
     * Things a reader should tolerate and may report (spec §7.1), as sentences. The font
     * loader of `omc-android` adds to it, as `loadFonts` does in JavaScript.
     */
    public val warnings: MutableList<String> = Collections.synchronizedList(ArrayList(warnings))

    /** Loaded family name per font id, set by a font loader; passed to layout as `families`. */
    public val families: MutableMap<String, String> = ConcurrentHashMap()

    private val byName: Map<String, ZipEntry> = entries.associateBy { it.name }

    /** Whether the archive has an entry [path]. */
    public fun has(path: String): Boolean = byName.containsKey(path)

    /** The entry [path], or null. */
    public fun entry(path: String): ZipEntry? = byName[path]

    private fun require(path: String): ZipEntry = byName[path] ?: throw OmcError(OmcErrorCode.INVALID, "No entry \"$path\" in the archive.")

    /** The bytes of an entry, as a copy. Throws [OmcError] `invalid` for an unknown path. */
    public fun read(path: String): ByteArray {
        val e = require(path)
        return source.readFully(e.offset, e.size.toInt())
    }

    /** The bytes of an entry as a read-only view into the archive (no copy where the source allows). */
    public fun buffer(path: String): ByteBuffer {
        val e = require(path)
        return source.slice(e.offset, e.size)
    }

    /** A stream over an entry's bytes, bounded to the entry. */
    public fun openStream(path: String): InputStream {
        val e = require(path)
        return source.inputStream(e.offset, e.size)
    }

    /** The media type of an entry: the sniffed image type, the font type, or `application/octet-stream`. */
    public fun mediaType(path: String): String {
        val font = manifest.fonts.firstOrNull { it.filePath == path }
        return images[path]?.type ?: font?.let { FONT_MIME[it.format] } ?: "application/octet-stream"
    }

    /** Closes the archive source. */
    override fun close() {
        source.close()
    }
}

/** Nesting depth of JSON text, counted as the JavaScript library counts it. */
internal fun jsonDepth(text: String): Int {
    var depth = 0
    var max = 0
    var inString = false
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (inString) {
            if (c == '\\') i++ else if (c == '"') inString = false
        } else if (c == '"') {
            inString = true
        } else if (c == '{' || c == '[') {
            depth++
            if (depth > max) max = depth
        } else if (c == '}' || c == ']') {
            depth--
        }
        i++
    }
    return max
}

/** `String(value)` for a JSON value, as JavaScript prints it. */
private fun jsString(v: JsonValue): String = when (v) {
    JsonNull -> "null"
    is JsonBool -> v.value.toString()
    is JsonNumber -> jsNum(v.value)
    is JsonString -> v.value
    is JsonArray -> v.items.joinToString(",") { if (it == JsonNull) "" else jsString(it) }
    is JsonObject -> "[object Object]"
}

private fun truthy(v: JsonValue?): Boolean = when (v) {
    null, JsonNull -> false
    is JsonBool -> v.value
    is JsonNumber -> v.value != 0.0 && !v.value.isNaN()
    is JsonString -> v.value.isNotEmpty()
    else -> true
}

/** Opens a chapter held in memory. See [readOmc] for the [OmcSource] overload. */
public fun readOmc(bytes: ByteArray): OmcFile = readOmc(ByteArraySource(bytes))

/** Opens a chapter file. The file stays open, for reading entries in place, until the [OmcFile] is closed. */
public fun readOmc(file: File): OmcFile {
    if (file.length() > OmcLimits.ARCHIVE_BYTES) throw OmcError(OmcErrorCode.LIMIT, "The file is larger than the 2 GiB limit.")
    val src = FileSource(file)
    return try {
        readOmc(src)
    } catch (e: Throwable) {
        src.close()
        throw e
    }
}

/**
 * Opens an `.omc` archive and applies every check of spec §7.1 and §8 before anything is
 * decoded. Throws [OmcError] for files a reader must reject; everything recoverable becomes a
 * warning. The returned [OmcFile] closes [source] when it is closed.
 */
public fun readOmc(source: OmcSource): OmcFile {
    val entries = readZipEntries(source)
    val warnings = ArrayList<String>()
    val byName = entries.associateBy { it.name }
    fun head(e: ZipEntry, n: Int): ByteArray = source.readFully(e.offset, minOf(e.size, n.toLong()).toInt())

    val mimeEntry = byName["mimetype"] ?: throw OmcError(OmcErrorCode.MIMETYPE, "Not an .omc file: the mimetype entry is missing.")
    val mime = String(head(mimeEntry, 1024), Charsets.UTF_8)
    if (mime != OMC_MIMETYPE || mimeEntry.size != OMC_MIMETYPE.length.toLong()) {
        throw OmcError(OmcErrorCode.MIMETYPE, "Not an .omc file: unexpected mimetype \"$mime\".")
    }
    if (entries[0] !== mimeEntry || mimeEntry.offset != 38L) warnings.add("The mimetype entry is not first or has an extra field.")

    val manifestEntry = byName["manifest.json"] ?: throw OmcError(OmcErrorCode.MANIFEST, "manifest.json is missing.")
    if (manifestEntry.size > OmcLimits.MANIFEST_BYTES) throw OmcError(OmcErrorCode.LIMIT, "manifest.json is larger than 16 MiB.")
    val text = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(source.readFully(manifestEntry.offset, manifestEntry.size.toInt())))
            .toString()
    } catch (_: CharacterCodingException) {
        throw OmcError(OmcErrorCode.MANIFEST, "manifest.json is not valid UTF-8.")
    }
    if (text.isNotEmpty() && text[0] == '﻿') warnings.add("manifest.json starts with a byte-order mark.")
    if (jsonDepth(text) > OmcLimits.JSON_DEPTH) throw OmcError(OmcErrorCode.LIMIT, "manifest.json nests deeper than ${OmcLimits.JSON_DEPTH} levels.")
    val parsed = try {
        Json.parseDetailed(text.removePrefix("﻿"), OmcLimits.JSON_DEPTH + 1)
    } catch (_: JsonParseException) {
        throw OmcError(OmcErrorCode.MANIFEST, "manifest.json is not valid JSON.")
    }
    parsed.duplicateKey?.let { warnings.add("manifest.json repeats the key \"$it\" in one object.") }
    val raw = parsed.value as? JsonObject
    if (raw == null || !truthy(raw["series"]) || !truthy(raw["chapter"]) || raw["pages"] !is JsonArray) {
        throw OmcError(OmcErrorCode.MANIFEST, "manifest.json is incomplete.")
    }
    val version = raw["specVersion"]
    val major = jsNumber((if (version == null || version == JsonNull) "" else jsString(version)).split(".")[0])
    if (major != 1.0) {
        val shown = if (version == null || version == JsonNull) "(none)" else jsString(version)
        throw OmcError(OmcErrorCode.VERSION, "Format version $shown is not supported; this library reads 1.x.")
    }
    val rawPages = (raw["pages"] as JsonArray).items
    if (rawPages.size > OmcLimits.PAGES) throw OmcError(OmcErrorCode.LIMIT, "${rawPages.size} pages; the limit is ${OmcLimits.PAGES}.")
    rawPages.forEachIndexed { i, p ->
        val n = ((p as? JsonObject)?.get("bubbles") as? JsonArray)?.items?.size ?: 0
        if (n > OmcLimits.BUBBLES_PER_PAGE) throw OmcError(OmcErrorCode.LIMIT, "Page ${i + 1} has more than ${OmcLimits.BUBBLES_PER_PAGE} bubbles.")
    }
    var manifest = normalizeManifest(ManifestCodec.fromJson(raw))

    fun present(p: String?): Boolean = !p.isNullOrEmpty() && isValidEntryName(p) && byName.containsKey(p)

    val images = LinkedHashMap<String, ImageInfo>()
    fun checkImage(path: String, what: String): ImageInfo {
        val e = byName.getValue(path)
        val info = imageInfo(source, e.offset, e.size) ?: throw OmcError(OmcErrorCode.IMAGE, "$what $path is not a WebP, PNG or JPEG image.")
        if (info.width > OmcLimits.IMAGE_SIDE || info.height > OmcLimits.IMAGE_SIDE || info.width * info.height > OmcLimits.IMAGE_PIXELS) {
            throw OmcError(OmcErrorCode.LIMIT, "$what $path is ${info.width}×${info.height} px, over the image limit.")
        }
        if (info.animated) warnings.add("$path is animated; only its first frame is shown.")
        images[path] = info
        return info
    }

    manifest.pages.forEachIndexed { i, p ->
        if (!isValidEntryName(p.imagePath)) throw OmcError(OmcErrorCode.ENTRY_NAME, "Page ${i + 1} has an invalid image path \"${p.imagePath}\".")
        if (!byName.containsKey(p.imagePath)) throw OmcError(OmcErrorCode.MISSING_IMAGE, "Page ${i + 1}: ${p.imagePath} is missing from the archive.")
        val info = images[p.imagePath] ?: checkImage(p.imagePath, "Page ${i + 1}")
        if (p.width > 0 && p.height > 0 && Math.abs(p.width / p.height - info.width.toDouble() / info.height) / (p.width / p.height) > 0.01) {
            warnings.add(
                "Page ${i + 1}: the image is ${info.width}×${info.height} but the manifest says ${jsNum(p.width)}×${jsNum(p.height)}; the aspect ratios differ.",
            )
        }
    }
    var series = manifest.series
    series.coverPath?.takeIf { it.isNotEmpty() }?.let { c ->
        if (!present(c)) {
            warnings.add("Series cover $c is missing.")
            series = series.copy(coverPath = null)
        } else {
            checkImage(c, "Series cover")
        }
    }
    var chapter = manifest.chapter
    chapter.coverPath?.takeIf { it.isNotEmpty() }?.let { c ->
        if (!present(c)) {
            warnings.add("Chapter cover $c is missing.")
            chapter = chapter.copy(coverPath = null)
        } else {
            checkImage(c, "Chapter cover")
        }
    }
    val pages = manifest.pages.map { page ->
        page.copy(
            bubbles = page.bubbles.map { b ->
                val patch = b.patchPath
                if (patch.isNullOrEmpty()) {
                    b
                } else if (!present(patch)) {
                    warnings.add("Patch $patch is missing; that mask falls back to a fill.")
                    b.copy(patchPath = null, maskMode = if (b.maskMode == MaskMode.PATCH) MaskMode.FILL else b.maskMode)
                } else {
                    checkImage(patch, "Patch")
                    b
                }
            },
        )
    }
    val fonts = manifest.fonts.filter { f ->
        if (!present(f.filePath)) {
            warnings.add("Font \"${f.id}\" (${f.filePath}) is missing; a system font is used.")
            return@filter false
        }
        val e = byName.getValue(f.filePath)
        if (e.size > OmcLimits.FONT_BYTES) {
            warnings.add("Font \"${f.id}\" is larger than 32 MiB; dropped.")
            return@filter false
        }
        if (!fontMagicMatches(f.format, head(e, 4))) {
            warnings.add("Font \"${f.id}\" does not match its declared format; dropped.")
            return@filter false
        }
        true
    }
    manifest = manifest.copy(series = series, chapter = chapter, pages = pages, fonts = fonts)
    // Problems a writer must not make but a reader tolerates (spec §7.1): reported, never fatal.
    for (issue in validateManifest(manifest)) warnings.add("manifest${issue.path}: ${issue.message}")
    return OmcFile(source, manifest, entries, images, warnings)
}

/** Options of [writeOmc]. */
public data class WriteOptions(
    /** Fill `requires` from what the tracks use (default true). */
    val autoRequires: Boolean = true,
    /** Write even when validation reports errors (default false). */
    val force: Boolean = false,
)

/** What [writeOmc] returns. */
public class WriteResult(
    /** The archive. */
    public val bytes: ByteArray,
    /** Validation warnings (and errors, when `force` was set). */
    public val issues: List<Issue>,
)

/**
 * Packs a chapter into a conforming `.omc` archive: `mimetype` first, every entry STORE, then
 * `manifest.json`, then the files in the order the manifest references them, then the other
 * [files] in their map order. Throws [OmcError] with code `invalid` when the manifest has
 * errors or a referenced file is missing. The same input always gives the same bytes.
 */
public fun writeOmc(manifest: OmcManifest, files: Map<String, ByteArray>, options: WriteOptions = WriteOptions()): WriteResult {
    val out = ByteArrayOutputStream()
    val issues = writeOmc(manifest, files, out, options)
    return WriteResult(out.toByteArray(), issues)
}

/** [writeOmc] to a stream. Returns the issues; nothing is written when it throws. */
public fun writeOmc(manifest: OmcManifest, files: Map<String, ByteArray>, out: OutputStream, options: WriteOptions = WriteOptions()): List<Issue> {
    var m = manifest
    if (m.specVersion.isEmpty()) m = m.copy(specVersion = OMC_SPEC_VERSION)
    if (options.autoRequires) {
        val used = requiredFeatures(m)
        m = m.copy(requires = used.ifEmpty { null })
    }
    val issues = ArrayList(validateManifest(m))
    val order = referencedPaths(m)
    for (p in order) if (files[p] == null) issues.add(Issue(Issue.ERROR, p, "is referenced by the manifest but was not given"))
    for (page in m.pages) {
        val f = files[page.imagePath] ?: continue
        val info = imageInfo(f)
        if (info == null) issues.add(Issue(Issue.ERROR, page.imagePath, "is not a WebP, PNG or JPEG image"))
        else if (info.animated) issues.add(Issue(Issue.ERROR, page.imagePath, "is animated"))
        else if (info.width > OmcLimits.IMAGE_SIDE || info.height > OmcLimits.IMAGE_SIDE || info.width * info.height > OmcLimits.IMAGE_PIXELS) {
            issues.add(Issue(Issue.ERROR, page.imagePath, "is over the image size limit"))
        }
    }
    for (font in m.fonts) {
        val f = files[font.filePath]
        if (f != null && !fontMagicMatches(font.format, f)) issues.add(Issue(Issue.ERROR, font.filePath, "does not look like a ${font.format} font"))
    }
    val errors = issues.filter { it.level == Issue.ERROR }
    if (errors.isNotEmpty() && !options.force) {
        throw OmcError(OmcErrorCode.INVALID, "The chapter is not valid:\n" + errors.joinToString("\n") { "${it.path} ${it.message}" })
    }
    val json = ManifestCodec.stringify(m, 2).toByteArray(Charsets.UTF_8)
    if (json.size > OmcLimits.MANIFEST_BYTES) throw OmcError(OmcErrorCode.LIMIT, "manifest.json would be larger than 16 MiB.")
    val extra = files.keys.filter { it !in order && it != "manifest.json" && it != "mimetype" }
    val entries = listOf(ZipInput("manifest.json", json)) + (order + extra).filter { files[it] != null }.map { ZipInput(it, files.getValue(it)) }
    writeZip(entries, out)
    return issues
}
