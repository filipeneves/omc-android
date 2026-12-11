# omc-android

Read, validate, write, lay out and render **Open Manga Chapter** (`.omc`) files on Android and
the JVM. Follows specification 1.0.0. A Kotlin port of the JavaScript library
[`@openmangachapter/omc`](https://github.com/filipeneves/omc-js), with the same behaviour, plus
Android rendering and a ready-made page view.

It handles a chapter the way the OMC Reader desktop app does, so an app built on it shows the
chapter the same way. That covers the checks on open, the warnings, text layout, language
tracks, the learner view with furigana levels, translator notes, two-page spreads, E-Ink mode
and reading-progress keys.

| Artifact | Runs on | Contents |
| --- | --- | --- |
| `omc-core` | Any JVM 11+, Android | Model, JSON, ZIP reader and writer, validation, rich text, text layout, furigana, spreads, render planning. No dependencies besides the Kotlin standard library. |
| `omc-android` | Android 7.0+ (API 24) | `OmcRenderer` (Canvas/Bitmap), `OmcFonts` (embedded fonts), `PaintMeasurer`, `OmcBitmaps`, `OmcPageView`. Depends on `omc-core`. |

```kotlin
dependencies {
    implementation("io.github.filipeneves:omc-android:1.0.0")   // brings omc-core
    // or, for a server or desktop tool without Android:
    implementation("io.github.filipeneves:omc-core:1.0.0")
}
```

- [Open a chapter and draw a page](#open-a-chapter-and-draw-a-page)
- [Errors and warnings](#errors-and-warnings)
- [Language tracks and the rendering model](#language-tracks-and-the-rendering-model)
- [Building a reader](#building-a-reader): the page view, notes, taps, spreads, progress, E-Ink, Compose
- [Learner view and furigana](#learner-view-and-furigana)
- [Text layout without a View](#text-layout-without-a-view)
- [Write a chapter](#write-a-chapter)
- [API reference](#api-reference)
- [Differences from the JavaScript library](#differences-from-the-javascript-library)

## Open a chapter and draw a page

```kotlin
import io.github.filipeneves.omc.*
import io.github.filipeneves.omc.android.*

// Off the main thread: opening, font loading and rendering all do I/O.
val file = readOmc(File(path))                 // or readOmc(bytes), or readOmc(source)
val fonts = OmcFonts.load(context, file)        // embedded fonts, scoped to this file
val renderer = OmcRenderer(file, fonts)

tracksOf(file.manifest)                         // ["raw", "en", "pt-BR", ...]
val page = renderer.renderPageToBitmap(0, RenderOptions(
    track = "en",                               // a language, "raw", or "learner"
    scale = 0.5,                                // output pixels per image pixel
))
page.bitmap                                     // page.width × 0.5 by page.height × 0.5
page.result.bubbles                             // outlines, notes and fitted text, in reading order
page.result.overflow                            // ids of bubbles whose text did not fit even at 6 px

// When the chapter is closed:
fonts.close()
file.close()
```

Page indices are 0-based everywhere in the API. A chapter opened from a `File` is read in
place through a `RandomAccessFile`: the central directory and the entries you ask for are read,
nothing else, so a 500 MB chapter does not need 500 MB of memory. Close the `OmcFile` to
release the file.

`renderPage(canvas, pageIndex, options)` draws into any `Canvas` whose drawing area is
`page.width × scale` by `page.height × scale`, if you composite pages yourself.

### Embedded fonts

`OmcFonts.load` loads every font of the chapter as a `Typeface` for this file only (spec §8.4):
nothing is installed system-wide, and each load gets family names of its own.

- Every font must first pass `sfntProblem`, a structural check of its table directory, because
  Android has no font sanitiser like the browsers' OpenType Sanitizer.
- On API 29+ fonts load from memory (`Font.Builder`), with system fallback for missing glyphs.
  On API 24–28 they are written to a private cache file and loaded with
  `Typeface.createFromFile`; `close()` deletes the file.
- **WOFF2 is not supported on Android**, which has no WOFF2 decoder. WOFF2 fonts fall back to a
  system font, with a warning. Chapters meant for Android readers should embed TTF or OTF.

A font that fails adds `Font "id" could not be loaded; a system font is used.` to
`file.warnings`, the same sentence as the JavaScript library. Without embedded fonts, pass
`OmcFonts.SYSTEM` (the default): text uses the system sans serif with the language's locale, so
CJK text gets the right glyph variants.

### Images

Page images are decoded with `BitmapFactory`, downsampled by a power of two to the output size
(the header size is known from `file.images` before any pixel is decoded). Geometry always
stays in image space and the bitmap is drawn scaled over it (spec §3), so a downsampled or
resized image lines up. `OmcBitmaps.decode(file, path, reqWidth, reqHeight)` does the same for
covers and thumbnails. The renderer keeps decoded images in an LRU cache (an eighth of the heap
by default; `OmcRenderer(file, fonts, cacheBytes)` changes it, `clearCache()` empties it).

## Errors and warnings

Before anything is decoded, `readOmc` applies every rule the spec says a reader must reject a
file for (§7.1, §8), and throws an `OmcError` when one fails. Its `code` is stable, so you can
show your own message. The codes are constants of `OmcErrorCode`:

| `code` | Meaning |
| --- | --- |
| `not-zip`, `corrupt` | The file is not a ZIP archive, or its structure is damaged. |
| `zip64` | The archive uses ZIP64. |
| `compressed`, `encrypted`, `data-descriptor`, `symlink` | An entry is not plain STORE. |
| `entry-name` | An entry name, or a page image path, is unsafe, invalid or a duplicate. |
| `mimetype` | The `mimetype` entry is missing or wrong. |
| `manifest` | `manifest.json` is missing, is not valid UTF-8 or JSON, or lacks `series`, `chapter` or `pages`. |
| `version` | `specVersion` is not 1.x. |
| `limit` | A limit of §8.1 is exceeded: size, entries, pages, bubbles, image pixels or JSON depth. |
| `missing-image`, `image` | A page image is missing, or is not WebP, PNG or JPEG. |
| `invalid` | The writer found errors in the manifest or a missing file, or `file.read()` was given a path that isn't in the archive. |

```kotlin
try {
    val file = readOmc(File(path))
    for (w in file.warnings) Log.w("omc", w)
} catch (e: OmcError) {
    showError(e.code, e.message)
}
```

Problems a reader should tolerate go into `file.warnings` instead, as sentences you can show
as they are. The chapter still opens. They include:

- a missing cover, font or patch;
- a font that does not match its declared format, or that could not be loaded;
- an image whose aspect ratio differs from the manifest;
- an animated image;
- a byte-order mark, or a key repeated in one JSON object;
- a feature in `requires` that this library does not know;
- every finding of `validateManifest`, written as, for example,
  `manifest/pages/0/bubbles/1/order: repeats the reading order 1`.

These are the warnings the desktop reader shows in its chapter info panel, word for word.

Entries are read in place: `file.read(path)` returns the bytes (a copy),
`file.buffer(path)` a read-only `ByteBuffer` view (a wrapped array or a memory-mapped region,
no copy), and `file.openStream(path)` a stream bounded to the entry. `file.mediaType(path)`
gives the content type.

## Language tracks and the rendering model

A chapter has these tracks:

- `raw` (`RAW_TRACK`): the page images as they are;
- one track per language in `chapter.availableLanguages`;
- `learner` (`LEARNER_VIEW`), when bubbles carry `sourceText` (`hasLearnerView(manifest)`).

`OmcRenderer` draws the page image first. Then, in reading order, it draws the mask (`fill`,
`patch` or `none`, with `feather`) and the lettering of every bubble that has text in the
selected track. A bubble without text in that track is left exactly as the image shows it.
Another language is never used in its place (§4).

`letteringFor(bubble, track)` returns the text a bubble shows in a track, or `null` when the
bubble is left alone. Use it to outline untranslated bubbles, as the reader does.

What to draw is decided in `omc-core` by `planPage(file, pageIndex, options, measurer)`, which
returns the masks, the fitted layouts with their colours, and the `RenderResult`. The Android
renderer only executes the plan, so you can test or reuse it without a device.

## Building a reader

Beyond drawing pages, the desktop reader is built from these pieces.

**The page view.** `OmcPageView` renders a page in the background, keeps its aspect ratio
(width set and height `wrap_content`, or the other way round; with both fixed it fits and
centres), draws note markers and reports taps:

```kotlin
val view = OmcPageView(context)
view.listener = object : OmcPageView.Listener {
    override fun onBubbleTap(bubble: OmcBubble) = showBubble(bubble.sourceText, bubble.translations, bubble.notes)
    override fun onNoteTap(bubble: OmcBubble, note: String) = showNote(note)
    override fun onPageTap(x: Double, y: Double) = toggleChrome()
    override fun onRendered(result: RenderResult) { /* result.overflow, result.bubbles … */ }
    override fun onError(error: Throwable) = showError(error)
}
view.setPage(renderer, pageIndex = 0, options = RenderOptions(track = "en"))
view.showBubbleOutlines = true        // the reader's text mode: dashed outlines of every bubble
view.maxRenderScale = 1.0             // never render more pixels than the image has
```

The view renders at its own pixel size (up to `maxRenderScale` times image space), on a small
background thread pool, and keeps showing the previous page until the new one is ready.

**Jetpack Compose.** `OmcPageView` is a plain `View`, so it works inside Compose through
`AndroidView`:

```kotlin
@Composable
fun Page(renderer: OmcRenderer, index: Int, track: String, onNote: (String) -> Unit) {
    AndroidView(
        modifier = Modifier.fillMaxWidth(),       // height follows the page's aspect ratio
        factory = { context -> OmcPageView(context) },
        update = { view ->
            view.listener = object : OmcPageView.Listener {
                override fun onNoteTap(bubble: OmcBubble, note: String) = onNote(note)
            }
            view.setPage(renderer, index, RenderOptions(track = track))
        },
    )
}
```

`setPage` is cheap when nothing changed, so calling it on every recomposition is fine. For a
pager, put one `AndroidView` per page in a `HorizontalPager`, with `reverseLayout` set for
`rtl` chapters.

**Translator notes.** `result.bubbles[i].note` holds the bubble's note in the current track. It
is never set in `raw` or `learner`. The view draws the desktop reader's marker: a round button
of diameter `max(30, page.width × 0.03)` image pixels, at the bubble's top-right corner
(`noteMarkerBounds(page, bubble)`), with a `*`. In E-Ink mode it is white with a black ring.
Tapping it calls `onNoteTap`. Turn it off with `showNoteMarkers = false`. If you draw your own:

```kotlin
for (rb in result.bubbles.filter { it.note != null }) {
    val bubble = page.bubbles.first { it.id == rb.id }
    addMarker(noteMarkerBounds(page, bubble)) { showNote(rb.note!!) }   // image-space rectangle
}
```

**Tapping a bubble.** `OmcPageView` does this for you. Elsewhere, map the touch to image space
and ask which bubble is on top there:

```kotlin
val p = toImageSpace(touchX.toDouble(), touchY.toDouble(), scale)
val bubble = bubbleAt(page.bubbles, p.x, p.y)   // null when the tap missed every bubble
```

`bubbleContains(bubble, x, y)` follows the mask shape: ellipse, rectangle or polygon.

**Two-page spreads.** `spreadsOf(manifest)` groups pages for a two-page view:

- the first page stands alone, unless `chapter.spreadStart` is `"paired"`;
- pages stored as spreads stand alone;
- `left` and `right` follow the reading direction.

Render each page on its own and place the bitmaps side by side (spec §3).

**Chapter info.** `creditsFor(manifest, track)` lists the credits that apply to a track.
`manifest.rights` holds the licences of the artwork and of each translation.

**Reading progress.** `chapterKey(manifest)` returns the key the desktop reader saves progress
under: series id, volume and number (`"lanterns#1#1"`). Store progress under it to stay
comparable with the other readers.

**E-Ink.** With `eink = true`, pages render the way they do in the reader's E-Ink mode:

- the page goes to grey, with a contrast curve that sends paper to white and ink to black
  (`einkTone`, `einkGrey`);
- masks and lettering become black or white;
- feathering is skipped;
- patches turn grey.

`blackAndWhite = true` changes only the text colours. Pages flagged `grayscale` are already
8-bit grey; for an E-Ink device, render with `Bitmap.Config.RGB_565` or convert to grey to save
memory.

**SFX legibility.** As in the desktop reader, sound effects without a `stroke` get a soft halo
in the opposite colour. Pass `sfxHalo = false` to draw them without it.

## Learner view and furigana

The `learner` track letters each bubble's `sourceText` back into its balloon, in the source
language (§4.1). `sourceText` is the transcription of the original lettering, and it keeps any
ruby the author wrote. Present it as distinct from the language tracks, as the spec requires.

**Furigana levels.** `furiganaLevel` hides the readings a reader already knows, in any track:

- `0` shows every reading;
- `1` to `6` hide readings of kanji taught up to that school grade;
- `7` hides readings for every jōyō kanji.

A word keeps its reading while any of its kanji is above the level. Glosses, such as 本気 read
as マジ, always stay. `FURIGANA_LEVELS` has labels for a menu.

```kotlin
renderer.renderPageToBitmap(0, RenderOptions(track = LEARNER_VIEW, furiganaLevel = 3))
rubyForLevel("{先輩|せんぱい}と{一|いち}", 1)   // "{先輩|せんぱい}と一"
```

`ruby = false` lays the text out with no readings at all (§5.6), like the reader's furigana
switch.

**Automatic readings.** The desktop reader can add readings to source text that has none, using
a morphological analyser. This library does not bundle one (dictionaries are tens of MB).
Instead, you pass one in: anything that implements `ReadingTokenizer`, returning tokens with a
surface form and a katakana or hiragana reading.

For example, with [Kuromoji for Java](https://github.com/atilika/kuromoji)
(`com.atilika.kuromoji:kuromoji-ipadic`, not a dependency of this library):

```kotlin
import com.atilika.kuromoji.ipadic.Tokenizer

val kuromoji = Tokenizer()   // loads its dictionary: build it once, off the main thread
val tokenizer = ReadingTokenizer { text ->
    kuromoji.tokenize(text).map { ReadingToken(surfaceForm = it.surface, reading = it.reading) }
}

renderer.renderPageToBitmap(0, RenderOptions(
    track = LEARNER_VIEW,
    transformText = { text, _, _ -> if (needsReadings(text)) addReadings(text, tokenizer) else text },
))
```

Readings the author wrote are never replaced; only the rest of the text is analysed. Tell the
user that added readings are automatic and can be wrong (§4.1).

## Text layout without a View

`layoutBubbleText` implements the text layout profile (§5):

- the text box (insets of 14.6% for ellipses and polygons, up to 24 px for rectangles) and font
  resolution;
- greedy line breaking, without hyphenation;
- the CJK line-start rule, with hanging punctuation;
- vertical layout, with rotated and raised punctuation and tate-chu-yoko;
- shrink-to-fit in 7% steps (×0.93), down to 6 px;
- ruby at half size;
- role styles: weight, italic thoughts, upper-cased shouts and SFX, SFX letter spacing.

It is a line-for-line port of the JavaScript implementation: given the same advance widths, it
returns the same sizes and positions, to the last bit. On Android, `PaintMeasurer` measures
with the typefaces the renderer draws with. Anywhere else, pass your own measurer:

```kotlin
val layout = layoutBubbleText(bubble, "Senpai... is it really here?", "en", LayoutOptions(
    measurer = TextMeasurer { text, font -> myFont.advance(text, font.size, font.weight, font.italic) },
))
layout.size     // fitted em size
layout.pieces   // glyph runs with positions, in image space
layout.fits     // false if it overflowed even at 6 px
```

`FontSpec` carries the family, the resolved embedded font, the language, the weight, the slant
and the size; `font.css` is the exact CSS shorthand the JavaScript library uses.

`OmcRenderer.drawTextLayout(canvas, bubble, layout, color, options, fonts)` draws a layout onto
any `Canvas` whose matrix maps image space.

## Write a chapter

```kotlin
validateManifest(manifest)          // [Issue(level = "error" | "warning", path, message)]
val result = writeOmc(manifest, mapOf(
    "pages/001.webp" to page1Bytes,
    "fonts/anime-ace.ttf" to fontBytes,
))
File(out).writeBytes(result.bytes)  // or writeOmc(manifest, files, outputStream)
```

The writer:

- puts `mimetype` first, with its data at byte 38;
- stores every entry uncompressed, with its CRC and sizes in the local header;
- uses no data descriptors and no ZIP64;
- fills `requires` from what the tracks use;
- writes files the manifest doesn't reference after the ones it does;
- always gives the same bytes for the same input (the same bytes as the JavaScript writer for
  the same manifest).

It refuses manifests with errors or missing files with `OmcError("invalid")`. Pass
`WriteOptions(force = true)` to write anyway, or `autoRequires = false` to keep your own
`requires`. Members this library doesn't know are kept in each object's `extra` map and written
back (§7.2).

## API reference

Every public declaration has KDoc. These tables give an overview. Package
`io.github.filipeneves.omc` is `omc-core`; `io.github.filipeneves.omc.android` is
`omc-android`; `io.github.filipeneves.omc.json` is the JSON module.

### Files

| Declaration | Description |
| --- | --- |
| `readOmc(bytes)`, `readOmc(file)`, `readOmc(source)` | Opens a chapter. Returns an `OmcFile`; throws `OmcError`. |
| `OmcFile` | `manifest` (normalised), `warnings`, `entries`, `images` (header sizes by path), `source`, `families`. Methods: `has`, `entry`, `read`, `buffer`, `openStream`, `mediaType`, `close`. |
| `OmcSource`, `ByteArraySource`, `FileSource` | Random access to an archive. Implement `OmcSource` for other storage (a content URI's file descriptor, for example). |
| `writeOmc(manifest, files, options?)` | Packs a conforming archive. Returns `WriteResult(bytes, issues)`; an overload writes to an `OutputStream`. Options: `autoRequires`, `force`. |
| `OmcError`, `OmcErrorCode` | The error and its `code` (see [Errors and warnings](#errors-and-warnings)). |

### Rendering (`omc-android`)

| Declaration | Description |
| --- | --- |
| `OmcRenderer(file, fonts?, cacheBytes?)` | `renderPage(canvas, pageIndex, options)`, `renderPageToBitmap(pageIndex, options, config?)` → `RenderedPage(bitmap, result)`, `plan(pageIndex, options)`, `clearCache()`. |
| `OmcRenderer.drawTextLayout(canvas, bubble, layout, color, options?, fonts?)` | Draws one laid-out text. `DrawTextOptions(strokeColor, halo)`. |
| `OmcRenderer.maskPathOf(bubble, grow?)`, `pathOf(geometry)` | Mask outlines as Android `Path`s. |
| `OmcPageView` | The page view: `setPage(renderer, pageIndex, options)`, `listener`, `showNoteMarkers`, `showBubbleOutlines`, `accentColor`, `maxRenderScale`, `currentResult()`, `viewToImage(x, y)`. |
| `OmcFonts` | `load(context, file)`, `SYSTEM`, `typeface(fontId)`, `typefaceFor(fontSpec)`, `close()`. |
| `PaintMeasurer(fonts?)` | A `TextMeasurer` backed by `Paint`. |
| `OmcBitmaps` | `decode(file, path, reqWidth, reqHeight, config?)`, `sampleSize(...)`. |
| `parseOmcColor(value, fallback?)` | Manifest colours (`#RRGGBBAA` is alpha-last) to Android colour ints. |

### Render planning (`omc-core`)

| Declaration | Description |
| --- | --- |
| `RenderOptions` | `track`, `scale`, `ruby`, `furiganaLevel`, `transformText`, `eink`, `blackAndWhite`, `sfxHalo`, `measurer`. |
| `RenderResult`, `RenderedBubble` | `width`, `height`, `bubbles`, `overflow`; each bubble has `id`, `order`, `path` (SVG path of the mask), `lettered`, `layout`, `note`, `draft`. |
| `planPage(file, pageIndex, options, measurer)` | What to draw: `PagePlan(masks, texts, result)`, with `MaskOp` and `TextOp`. |
| `einkTone(luma)`, `einkGrey(r, g, b)` | The E-Ink tone curve. |
| `inverseOf(color)` | Black behind white, white behind anything else (halos, E-Ink outlines). |
| `noteMarkerBounds(page, bubble)` | Where the desktop reader puts a note marker. |
| `toImageSpace(x, y, scale)` | Converts output pixels back to image space. |

### Manifest

| Declaration | Description |
| --- | --- |
| `OmcManifest`, `OmcSeries`, `OmcChapter`, `OmcPage`, `OmcBubble`, `OmcFont`, `OmcStyle`, `OmcCredit`, `OmcRights`, `OmcRightsEntry`, `TextStroke`, `Rect`, `Point` | The model. Enumerated members are strings; `BubbleRole`, `BubbleShape`, `MaskMode`, `WritingMode`, `TextAlign`, `ReviewState`, `FontFormat`, `ReadingDirection`, `SpreadStart` name the 1.0.0 values. |
| `ManifestCodec` | `parse(text)`, `stringify(manifest)`, `fromJson`, `toJson`. |
| `validateManifest(manifest)` | Checks the writer rules. Returns `Issue`s: `level`, `path`, `message`. |
| `normalizeManifest(manifest)` | Applies the forward-compatibility rules of §7.2. `readOmc` already does this. |
| `requiredFeatures(manifest)` | The §7.3 feature names the language tracks use. |
| `referencedPaths(manifest)` | Every archive path the manifest references. |
| `tracksOf(manifest)`, `hasLearnerView(manifest)` | The tracks to offer. |
| `letteringFor(bubble, track)` | The text a bubble shows in a track, or `null`. Never a substitute language. |
| `layoutLanguage(manifest, track)` | The language a track's text is laid out in (the source language for `learner`). |
| `sortedBubbles(page)` | A page's bubbles in reading order. |
| `spreadsOf(manifest)` | Two-page views: `Spread(pages, left, right)`. |
| `creditsFor(manifest, track)` | Chapter-wide credits, plus those for that track. |
| `chapterKey(manifest)` | A stable key for progress and bookmarks, the same as the desktop reader's. |

### Bubbles, fonts and colour

| Declaration | Description |
| --- | --- |
| `bubbleAt(bubbles, x, y)` | The bubble on top at a point in image space, or `null`. |
| `bubbleContains(bubble, x, y)` | Whether a point is inside a bubble's mask. |
| `maskPath(bubble, grow?)`, `maskGeometry(bubble, grow?)` | The mask outline as SVG path data, or as `MaskGeometry` (`Ellipse`, `Box`, `Polygon`). |
| `textBoxOf(bubble)` | The rectangle text is laid out in (§5.1). |
| `textColorOf(bubble, blackAndWhite?)` | `textColor`, or else black or white depending on the fill's luminance (§5.2). |
| `luminance(hex)` | WCAG 2 relative luminance. |
| `resolveFontId(bubble, lang, fonts)` | The embedded font a bubble uses in a language (§5.2), or `null`. |
| `fontCovers(font, lang)` | Whether a font declares a language (`pt` covers `pt-BR`). |
| `fallbackFonts(lang)`, `fontFamilyFor(bubble, lang, options)` | CSS font stacks, as in JavaScript (carried in `FontSpec.family`). |
| `isCjk(lang)` | Whether a language is Chinese, Japanese or Korean. |

### Text layout

| Declaration | Description |
| --- | --- |
| `layoutBubbleText(bubble, text, lang, options)` | The §5 layout. Returns `TextLayout(size, pieces, fits, vertical, box, letterSpacing)`. Options: `fonts`, `families`, `measurer` (required), `ruby`. |
| `TextMeasurer`, `FontSpec` | The measurer interface: `measure(text, font)`; the font of a run, with `css`. |
| `Piece` | `text`, `x`, `y` (em-box centre), `font`, `sideways`, `maxWidth`, `ruby`. |
| `isVertical(bubble, lang)` | Whether a bubble is laid out in columns (§5.4). |
| `roleStyle(role, lang)` | `RoleStyle(weight, italic, upper, letterSpacing)` (§5.2). |
| `MIN_FONT_SIZE`, `RUBY_SCALE`, `LINE_START_FORBIDDEN` | Layout constants. |

### Rich text (§2.1)

| Declaration | Description |
| --- | --- |
| `parseRich(text)`, `serializeRich(runs)` | Convert markup to `TextRun`s (`text`, `bold`, `italic`, `ruby`) and back. |
| `plainText(text)` | The text without markup or readings. |
| `textChars(text)` | Characters as the spec counts them, each with its combining marks. |
| `hasRuby`, `hasMarkup`, `hasText` | Quick tests on a text. |

### Furigana

| Declaration | Description |
| --- | --- |
| `rubyForLevel(text, level)` | Drops the readings a reader at that level already knows. |
| `FURIGANA_LEVELS` | `FuriganaLevel(value, label)` for levels 0 to 7. |
| `kanjiGrade(char)` | School grade 1 to 6, 8 for other jōyō kanji, or `null`. `KANJI_BY_GRADE` is the table. |
| `addReadings(text, tokenizer)` | Adds readings using a `ReadingTokenizer` (`ReadingToken(surfaceForm, reading)`). |
| `needsReadings(text)` | Whether the text has kanji without readings. |
| `alignReading(word, reading)` | Splits a reading over the kanji parts of a word: `ReadingPart(text, ruby)`. |
| `isKanji(char)`, `toHiragana(text)` | Helpers. |

### Low level

| Declaration | Description |
| --- | --- |
| `readZipEntries(bytes or source)` | The archive's entries, checked against §8.2. |
| `writeZip(entries)`, `writeZip(entries, out)` | A deterministic, STORE-only ZIP with `mimetype` first. |
| `isValidEntryName(name)` | Checks the entry-name rules of §1. |
| `crc32(bytes)` | CRC-32 checksum. |
| `imageInfo(bytes)`, `imageInfo(source, offset, size)`, `sniffImage(bytes)` | An image's type, size and animation flag, from its header alone. |
| `fontMagicMatches(format, bytes)`, `FONT_MIME`, `sfntProblem(bytes)` | Font signature check, media types, and the structural check used before loading. |
| `Json`, `JsonValue` | A strict JSON parser (duplicate keys, depth limit) and a `JSON.stringify`-compatible serialiser. |

### Constants

`OMC_SPEC_VERSION`, `OMC_MIMETYPE`, `OMC_EXTENSION`, `OmcLimits`, `OMC_FEATURES`,
`BUBBLE_ROLES`, `CREDIT_ROLES`, `RAW_TRACK` (`"raw"`) and `LEARNER_VIEW` (`"learner"`).

## Differences from the JavaScript library

The behaviour is the same; the API follows Kotlin and Android conventions.

- The model is Kotlin data classes. Enumerated members are strings, so values from later 1.x
  versions survive a round trip. A member of the wrong JSON type reads as its default (a
  required number as NaN) and validation reports it, where JavaScript keeps the raw value.
- Unknown members live in each object's `extra` map. The writer puts known members in the
  specification's order, then `extra`; JavaScript keeps the input object's order. For manifests
  built in the specification's order (as the tests' are) the archives are byte-identical.
- `credits[].language` is always written, as `null` for the whole chapter.
- `layoutBubbleText` needs a measurer (core has no canvas); fonts are `FontSpec`s rather than
  CSS strings, with `css` giving the same string.
- `OmcFile.read` returns a copy; `buffer` is the zero-copy view.
- A manifest that is not valid UTF-8 throws `OmcError("manifest")` (JavaScript throws a
  `TypeError` from `TextDecoder`).
- `ReadingToken` uses `surfaceForm` for kuromoji's `surface_form`.
- Fonts: WOFF2 is not loaded on Android (see [Embedded fonts](#embedded-fonts)).
- Glyph positions follow the layout exactly; glyph shapes, hinting and the vertical metrics
  used to centre the em box come from Android's font engine, so pixels differ slightly from a
  browser, as the spec allows (§5).

## Develop

```sh
./gradlew :omc-core:test                 # JVM tests, including the JS conformance fixtures
./gradlew :omc-android:testDebugUnitTest # Robolectric rendering tests (native graphics)
./gradlew :omc-android:assembleRelease :omc-android:lint
./gradlew publishToMavenLocal
```

`omc-core/src/test/resources/conformance.json` holds outputs of the JavaScript library (42
layouts, mask paths, validation findings, rich text, furigana, colours and archives) that the
tests compare with, value for value. Regenerate it with
`node scripts/conformance-fixtures.mjs <omc-js>/dist/index.js omc-core/src/test/resources/conformance.json`.

Publishing uses `maven-publish`; signing and repository credentials are not part of the
repository. Configure them in `~/.gradle/gradle.properties` or CI secrets.

## Licence

MIT, see [LICENSE](LICENSE).

The kanji grade table behind `furiganaLevel` and `kanjiGrade` is derived from
[KANJIDIC2](https://www.edrdg.org/wiki/index.php/KANJIDIC_Project), the property of the
[Electronic Dictionary Research and Development Group](https://www.edrdg.org/), and is used in
conformance with the Group's [licence](https://www.edrdg.org/edrdg/licence.html)
([CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)). See [NOTICE](NOTICE).
