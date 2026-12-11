package io.github.filipeneves.omc

/**
 * Thrown for every file the spec says a reader must reject (spec §7.1, §8), and by the writer.
 * [code] is one of the stable strings of [OmcErrorCode], so apps can show their own messages.
 */
public class OmcError(
    /** Why the file was rejected; one of the [OmcErrorCode] constants. */
    public val code: String,
    message: String,
) : RuntimeException(message)

/** The values of [OmcError.code]. */
public object OmcErrorCode {
    /** The file is not a ZIP archive. */
    public const val NOT_ZIP: String = "not-zip"

    /** The archive structure is damaged. */
    public const val CORRUPT: String = "corrupt"

    /** The archive uses ZIP64. */
    public const val ZIP64: String = "zip64"

    /** A limit of spec §8.1 is exceeded. */
    public const val LIMIT: String = "limit"

    /** An entry name or a page image path is unsafe, invalid or a duplicate. */
    public const val ENTRY_NAME: String = "entry-name"

    /** An entry is encrypted. */
    public const val ENCRYPTED: String = "encrypted"

    /** An entry is a symbolic link. */
    public const val SYMLINK: String = "symlink"

    /** An entry is compressed. */
    public const val COMPRESSED: String = "compressed"

    /** An entry uses a data descriptor. */
    public const val DATA_DESCRIPTOR: String = "data-descriptor"

    /** The `mimetype` entry is missing or wrong. */
    public const val MIMETYPE: String = "mimetype"

    /** `manifest.json` is missing, is not valid JSON, or lacks `series`, `chapter` or `pages`. */
    public const val MANIFEST: String = "manifest"

    /** `specVersion` is not 1.x. */
    public const val VERSION: String = "version"

    /** A page image is missing. */
    public const val MISSING_IMAGE: String = "missing-image"

    /** A page, cover or patch image is not WebP, PNG or JPEG. */
    public const val IMAGE: String = "image"

    /** The writer found errors, or an entry that isn't in the archive was asked for. */
    public const val INVALID: String = "invalid"
}
