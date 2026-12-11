# Changelog

## 1.0.0

First release, following Open Manga Chapter specification 1.0.0. A Kotlin port of
`@openmangachapter/omc` 1.0.0 with the same behaviour.

`omc-core` (Kotlin/JVM, no dependencies besides the Kotlin standard library):

- Read `.omc` files from memory, from a file (read in place, never loaded whole) or from any
  random-access source, with every check the specification requires (§7.1, §8), stable
  `OmcError` codes and readable warnings.
- Write conforming, deterministic archives, byte-identical to the JavaScript writer.
- Validate manifests, apply forward-compatibility rules, keep unknown members, compute
  required features.
- A strict JSON parser and serialiser that detect duplicate keys and enforce the depth limit.
- Text layout profile (§5): line breaking, CJK rules, vertical text, shrink-to-fit, ruby.
  Checked against the JavaScript library's own outputs.
- Render planning: masks, lettering, notes, drafts and overflow for any track, the learner view
  included, with furigana levels and E-Ink mode.
- Furigana helpers for learners, with any Kuromoji-style tokenizer.

`omc-android` (API 24+):

- `OmcRenderer`: pages onto a `Canvas` or `Bitmap`, with fill, patch and feathered masks,
  rotation, outlines, the SFX halo, vertical text and the E-Ink tone curve.
- `OmcFonts`: embedded TTF and OTF fonts as typefaces scoped to the file, after a structural
  check.
- `PaintMeasurer`, and downsampled image decoding with `OmcBitmaps`.
- `OmcPageView`: background rendering, aspect ratio, note markers and tap callbacks; works in
  Jetpack Compose through `AndroidView`.
