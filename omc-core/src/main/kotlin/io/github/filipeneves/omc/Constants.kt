package io.github.filipeneves.omc

/** The specification version this library implements and writes into new manifests. */
public const val OMC_SPEC_VERSION: String = "1.0.0"

/** Contents of the `mimetype` entry, and the media type of `.omc` files. */
public const val OMC_MIMETYPE: String = "application/vnd.open-manga-chapter+zip"

/** File extension, without the dot. */
public const val OMC_EXTENSION: String = "omc"

/** The pseudo-track that shows the page images alone (spec §4). */
public const val RAW_TRACK: String = "raw"

/** The learner view (spec §4.1). It is not a language track. */
public const val LEARNER_VIEW: String = "learner"

/** Resource limits (spec §8.1). Readers accept everything within them; writers stay within them. */
public object OmcLimits {
    /** Largest archive: 2 GiB. */
    public const val ARCHIVE_BYTES: Long = 2L * 1024 * 1024 * 1024

    /** Most archive entries. */
    public const val ENTRIES: Int = 10_000

    /** Largest single entry: 256 MiB. */
    public const val ENTRY_BYTES: Long = 256L * 1024 * 1024

    /** Largest `manifest.json`: 16 MiB. */
    public const val MANIFEST_BYTES: Long = 16L * 1024 * 1024

    /** Most pages. */
    public const val PAGES: Int = 2_000

    /** Most bubbles on one page. */
    public const val BUBBLES_PER_PAGE: Int = 1_000

    /** Longest image side, in pixels. */
    public const val IMAGE_SIDE: Long = 16_384

    /** Most image pixels (100 megapixels). */
    public const val IMAGE_PIXELS: Long = 100_000_000

    /** Largest font file: 32 MiB. */
    public const val FONT_BYTES: Long = 32L * 1024 * 1024

    /** Longest entry name, in bytes. */
    public const val NAME_BYTES: Int = 255

    /** Deepest JSON nesting. */
    public const val JSON_DEPTH: Int = 64
}

/** Feature names defined for `requires` (spec §7.3), in spec order. */
public val OMC_FEATURES: List<String> = listOf(
    "polygon", "patch", "rotation", "stroke", "fontIds", "textColor", "writingMode", "richText", "textBox", "ruby",
)

/** Bubble roles (spec §2). */
public val BUBBLE_ROLES: List<String> = listOf("dialogue", "thought", "narration", "shout", "sfx")

/** Credit roles (spec §6). */
public val CREDIT_ROLES: List<String> = listOf(
    "author", "artist", "translator", "proofreader", "editor", "letterer", "typesetter", "cleaner",
    "redrawer", "qualityChecker", "publisher", "other",
)
