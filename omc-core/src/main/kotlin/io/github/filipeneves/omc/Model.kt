package io.github.filipeneves.omc

import io.github.filipeneves.omc.json.JsonValue

/*
 * The `.omc` manifest model, specification 1.0.0 (spec §2).
 *
 * All geometry is in the page's image space (spec §3): origin at the top-left of the stored
 * image, x to the right, y downwards, one unit per pixel of `width` × `height`.
 *
 * Enumerated members (roles, shapes, modes) are plain strings, so that values from later minor
 * versions survive a read and a write (spec §7.2). The constants in [ReadingDirection],
 * [BubbleRole], [BubbleShape] and the like name the values 1.0.0 defines.
 *
 * Every class keeps the members this library does not know in `extra`, and writes them back.
 * A required number that is absent or not a number reads as NaN, so validation reports it.
 */

/** Page order and panel flow (spec §2). */
public object ReadingDirection {
    /** Right to left (manga). */
    public const val RTL: String = "rtl"

    /** Left to right. */
    public const val LTR: String = "ltr"
}

/** Whether the first page stands alone in a two-page view (spec §2.4). */
public object SpreadStart {
    /** The first page stands alone (the default). */
    public const val ALONE: String = "alone"

    /** The first page pairs with the second. */
    public const val PAIRED: String = "paired"
}

/** What a bubble is; it picks the default font style (spec §5.2). */
public object BubbleRole {
    /** Speech. */
    public const val DIALOGUE: String = "dialogue"

    /** Thoughts; italic except in Chinese, Japanese and Korean. */
    public const val THOUGHT: String = "thought"

    /** Captions. */
    public const val NARRATION: String = "narration"

    /** Shouting: heavier, upper case. */
    public const val SHOUT: String = "shout"

    /** Sound effects: heavier, upper case, letter-spaced. */
    public const val SFX: String = "sfx"

    /** For fonts only: any role. */
    public const val GENERAL: String = "general"
}

/** Mask shapes (spec §2). */
public object BubbleShape {
    /** The ellipse inscribed in the box. */
    public const val ELLIPSE: String = "ellipse"

    /** The box itself. */
    public const val RECT: String = "rect"

    /** The polygon through `points`. */
    public const val POLYGON: String = "polygon"
}

/** How the mask is painted before lettering (spec §4). */
public object MaskMode {
    /** Painted with `fillColor`. */
    public const val FILL: String = "fill"

    /** Covered with the `patchPath` image. */
    public const val PATCH: String = "patch"

    /** Not painted: lettering over the art. */
    public const val NONE: String = "none"
}

/** Horizontal or vertical text (spec §5.4). */
public object WritingMode {
    /** Decided by language and shape. */
    public const val AUTO: String = "auto"

    /** Always lines. */
    public const val HORIZONTAL: String = "horizontal"

    /** Always columns. */
    public const val VERTICAL: String = "vertical"
}

/** Horizontal alignment of lines in the text box. */
public object TextAlign {
    /** Flush left (top in vertical text). */
    public const val LEFT: String = "left"

    /** Centred. */
    public const val CENTER: String = "center"

    /** Flush right (bottom in vertical text). */
    public const val RIGHT: String = "right"
}

/** Editorial state of one bubble in one track. Absent means translated. */
public object ReviewState {
    /** Machine or unreviewed text; readers may flag it. */
    public const val DRAFT: String = "draft"

    /** Translated. */
    public const val TRANSLATED: String = "translated"

    /** Checked. */
    public const val PROOFREAD: String = "proofread"
}

/** Embedded font formats (spec §1). */
public object FontFormat {
    /** TrueType. */
    public const val TTF: String = "ttf"

    /** OpenType with CFF outlines. */
    public const val OTF: String = "otf"

    /** WOFF 2.0. */
    public const val WOFF2: String = "woff2"
}

/** The series a chapter belongs to (spec §2). */
public data class OmcSeries(
    /** Stable, URL-safe id shared by every chapter of the series. */
    val id: String = "",
    /** Title. */
    val title: String = "",
    /** Title in the original language. */
    val originalTitle: String = "",
    /** Author. */
    val author: String = "",
    /** Artist. */
    val artist: String = "",
    /** Publisher. */
    val publisher: String = "",
    /** Genres. */
    val genres: List<String> = emptyList(),
    /** Synopsis. */
    val synopsis: String = "",
    /** [ReadingDirection.RTL] or [ReadingDirection.LTR]. */
    val readingDirection: String = ReadingDirection.RTL,
    /** Series cover image path, or null. */
    val coverPath: String? = null,
    /** Members this library does not know (spec §7.2). */
    val extra: Map<String, JsonValue> = emptyMap(),
)

/** The chapter itself and its language tracks (spec §2). */
public data class OmcChapter(
    /** Chapter number; fractional numbers (10.5) are allowed. */
    val number: Double = 1.0,
    /** Volume number, or null. */
    val volume: Double? = null,
    /** Chapter title. */
    val title: String = "",
    /** ISO-8601 date or "". */
    val releaseDate: String = "",
    /** Chapter cover image path, or null. */
    val coverPath: String? = null,
    /** Must appear in [availableLanguages]. */
    val defaultLanguage: String = "",
    /** The typeset language tracks (BCP 47 tags). */
    val availableLanguages: List<String> = emptyList(),
    /** Language of the original lettering (spec §2.2), or null. */
    val sourceLanguage: String? = null,
    /** [SpreadStart.ALONE] (default when null) or [SpreadStart.PAIRED] (spec §2.4). */
    val spreadStart: String? = null,
    /** Members this library does not know (spec §7.2). */
    val extra: Map<String, JsonValue> = emptyMap(),
)

/** An embedded font (spec §2, §5.2). */
public data class OmcFont(
    /** Id that bubbles refer to. */
    val id: String = "",
    /** Display name. */
    val name: String = "",
    /** A [BubbleRole] or [BubbleRole.GENERAL]. */
    val role: String = BubbleRole.GENERAL,
    /** Languages the font is for; empty means any. `pt` covers `pt-BR` (spec §5.2). */
    val langCodes: List<String> = emptyList(),
    /** Archive path of the font file. */
    val filePath: String = "",
    /** A [FontFormat] value. */
    val format: String = FontFormat.TTF,
    /** Members this library does not know (spec §7.2). */
    val extra: Map<String, JsonValue> = emptyMap(),
)

/** An outline drawn behind the glyphs; [width] is in image pixels. */
public data class TextStroke(
    /** `#RRGGBB` or `#RRGGBBAA`. */
    val color: String = "#FFFFFF",
    /** Visible outline width in image pixels. */
    val width: Double = 0.0,
    /** Members this library does not know (spec §7.2). */
    val extra: Map<String, JsonValue> = emptyMap(),
)

/** An axis-aligned rectangle in image space. */
public data class Rect(
    /** Left edge. */
    val x: Double,
    /** Top edge. */
    val y: Double,
    /** Width. */
    val w: Double,
    /** Height. */
    val h: Double,
)

/** A point in image space. */
public data class Point(
    /** Horizontal position. */
    val x: Double,
    /** Vertical position. */
    val y: Double,
)

/** A balloon, caption or sound effect: its mask, its lettering per track, and its notes (spec §2). */
public data class OmcBubble(
    /** Id, unique within the page. */
    val id: String = "",
    /** 1-based reading order within the page. */
    val order: Int = 1,
    /** A [BubbleRole] value. */
    val role: String = BubbleRole.DIALOGUE,
    /** A [BubbleShape] value. */
    val shape: String = BubbleShape.ELLIPSE,
    /** Mask box left edge. For polygons, the bounding box of [points]. */
    val x: Double = 0.0,
    /** Mask box top edge. */
    val y: Double = 0.0,
    /** Mask box width. */
    val w: Double = 0.0,
    /** Mask box height. */
    val h: Double = 0.0,
    /** `#RRGGBB` or `#RRGGBBAA`. */
    val fillColor: String = "#FFFFFF",
    /** A font id, or null for the reader's choice (spec §5.2). */
    val fontId: String? = null,
    /** Em size in image pixels: the largest size layout may use (spec §5.5). */
    val fontSize: Double = 20.0,
    /** A [TextAlign] value. */
    val align: String = TextAlign.CENTER,
    /** Typeset text per language track. */
    val translations: Map<String, String> = emptyMap(),
    /** Translator notes per language track. */
    val notes: Map<String, String> = emptyMap(),
    /** Transcription of the original lettering; never drawn in a track (spec §2.2). */
    val sourceText: String? = null,
    /** Soft mask edge in image pixels. */
    val feather: Double? = null,
    /** Polygon outline, absolute image-space points (at least three). */
    val points: List<Point>? = null,
    /** A [MaskMode] value; null means fill. */
    val maskMode: String? = null,
    /** Archive path of the patch image for [MaskMode.PATCH]. */
    val patchPath: String? = null,
    /** Degrees, clockwise, about the centre of the text box. */
    val rotation: Double? = null,
    /** Text outline. */
    val stroke: TextStroke? = null,
    /** Per-language font override of [fontId]. */
    val fontIds: Map<String, String>? = null,
    /** Per-language [ReviewState]; absent means translated. */
    val review: Map<String, String>? = null,
    /** A [WritingMode] value; null means auto. */
    val writingMode: String? = null,
    /** `#RRGGBB`; null means black or white by contrast with [fillColor]. */
    val textColor: String? = null,
    /** Explicit text area in image space (spec §5.1). */
    val textBox: Rect? = null,
    /** Members this library does not know (spec §7.2). */
    val extra: Map<String, JsonValue> = emptyMap(),
)

/** One page image and its bubbles (spec §2, §3). */
public data class OmcPage(
    /** 1-based position in `pages`. Readers order by the list, not by this. */
    val index: Int = 1,
    /** Archive path of the page image. */
    val imagePath: String = "",
    /** Width of image space. */
    val width: Double = 0.0,
    /** Height of image space. */
    val height: Double = 0.0,
    /** A double page stored as one image. */
    val isSpread: Boolean = false,
    /** The image is 8-bit grey. */
    val grayscale: Boolean = false,
    /** The bubbles, in stored order (see [sortedBubbles]). */
    val bubbles: List<OmcBubble> = emptyList(),
    /** Members this library does not know (spec §7.2). */
    val extra: Map<String, JsonValue> = emptyMap(),
)

/** A named lettering preset for editors. Readers ignore it. */
public data class OmcStyle(
    /** Id. */
    val id: String = "",
    /** Display name. */
    val name: String = "",
    /** A [BubbleRole] value. */
    val role: String = BubbleRole.DIALOGUE,
    /** Font id or null. */
    val fontId: String? = null,
    /** Em size. */
    val fontSize: Double = 20.0,
    /** A [TextAlign] value. */
    val align: String = TextAlign.CENTER,
    /** Fill colour. */
    val fillColor: String = "#FFFFFF",
    /** A [MaskMode] value or null. */
    val maskMode: String? = null,
    /** Feather or null. */
    val feather: Double? = null,
    /** Outline or null. */
    val stroke: TextStroke? = null,
    /** Members this library does not know (spec §7.2). */
    val extra: Map<String, JsonValue> = emptyMap(),
)

/** One credit line (spec §6). */
public data class OmcCredit(
    /** One of [CREDIT_ROLES]; unknown roles read as `other`. */
    val role: String = "other",
    /** Person or group. */
    val name: String = "",
    /** The track the work applies to; null means the whole chapter. */
    val language: String? = null,
    /** Members this library does not know (spec §7.2). */
    val extra: Map<String, JsonValue> = emptyMap(),
)

/** Who holds the rights to something, and under which licence (spec §6). */
public data class OmcRightsEntry(
    /** Free text, such as "© 2026 Example Scans". */
    val holder: String = "",
    /** SPDX expression or short free text; null means none stated. */
    val license: String? = null,
    /** Members this library does not know (spec §7.2). */
    val extra: Map<String, JsonValue> = emptyMap(),
)

/** Rights to the artwork and to each translation (spec §6). */
public data class OmcRights(
    /** The scans and original lettering. */
    val artwork: OmcRightsEntry? = null,
    /** One entry per language track. */
    val translations: Map<String, OmcRightsEntry>? = null,
    /** Members this library does not know (spec §7.2). */
    val extra: Map<String, JsonValue> = emptyMap(),
)

/** The whole `manifest.json` (spec §2). Parse it with [OmcManifest.fromJson]. */
public data class OmcManifest(
    /** `1.x.y`. */
    val specVersion: String = OMC_SPEC_VERSION,
    /** The series. */
    val series: OmcSeries = OmcSeries(),
    /** The chapter. */
    val chapter: OmcChapter = OmcChapter(),
    /** Embedded fonts. */
    val fonts: List<OmcFont> = emptyList(),
    /** Pages in reading order. */
    val pages: List<OmcPage> = emptyList(),
    /** Lettering presets, or null. */
    val styles: List<OmcStyle>? = null,
    /** Features needed to render correctly (spec §7.3), or null. */
    val requires: List<String>? = null,
    /** Credits, or null. */
    val credits: List<OmcCredit>? = null,
    /** Rights, or null. */
    val rights: OmcRights? = null,
    /** Members this library does not know (spec §7.2). */
    val extra: Map<String, JsonValue> = emptyMap(),
) {
    /** This manifest as JSON (see [ManifestCodec]). */
    public fun toJson(): io.github.filipeneves.omc.json.JsonObject = ManifestCodec.toJson(this)

    /** Parsing and serialising manifests. */
    public companion object {
        /** Reads a manifest from parsed JSON, leniently (see [ManifestCodec.fromJson]). */
        public fun fromJson(json: io.github.filipeneves.omc.json.JsonObject): OmcManifest = ManifestCodec.fromJson(json)
    }
}
