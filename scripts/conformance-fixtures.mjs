// Generates omc-core/src/test/resources/conformance.json from the JavaScript library, so the
// Kotlin port is checked against the reference outputs, value for value.
//
//   node scripts/conformance-fixtures.mjs ../omc-js/dist/index.js omc-core/src/test/resources/conformance.json
//
// Layout uses the fixed measurer of the JS tests: 0.5 em per character, 1 em at U+2E80 and up.
import { writeFileSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { resolve } from "node:path";

const omc = await import(pathToFileURL(resolve(process.argv[2])).href);
const out = process.argv[3];

function png(width, height) {
  const chunk = (type, body) => {
    const o = new Uint8Array(12 + body.length);
    const v = new DataView(o.buffer);
    v.setUint32(0, body.length);
    o.set(new TextEncoder().encode(type), 4);
    o.set(body, 8);
    v.setUint32(8 + body.length, omc.crc32(o.subarray(4, 8 + body.length)));
    return o;
  };
  const ihdr = new Uint8Array(13);
  const v = new DataView(ihdr.buffer);
  v.setUint32(0, width);
  v.setUint32(4, height);
  ihdr.set([8, 0, 0, 0, 0], 8);
  const parts = [new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]), chunk("IHDR", ihdr), chunk("IEND", new Uint8Array())];
  const o = new Uint8Array(parts.reduce((s, p) => s + p.length, 0));
  let k = 0;
  for (const p of parts) {
    o.set(p, k);
    k += p.length;
  }
  return o;
}

const bubble = (extra = {}) => ({
  id: "b1", order: 1, role: "dialogue", shape: "ellipse", x: 100, y: 100, w: 200, h: 300, fillColor: "#FFFFFF",
  fontId: null, fontSize: 20, align: "center",
  translations: { en: "Senpai... is it really here?", "pt-BR": "Senpai... é mesmo aqui?" },
  notes: { en: "Senpai: an upperclassman." },
  sourceText: "{先輩|せんぱい}…本当にここですか？",
  ...extra,
});

const manifest = (extra = {}) => ({
  specVersion: "1.0.0",
  series: { id: "lanterns", title: "Lanterns of the Night Ward", originalTitle: "夜回りの灯", author: "", artist: "", publisher: "", genres: [], synopsis: "", readingDirection: "rtl", coverPath: null },
  chapter: { number: 1, volume: 1, title: "The Lanterns Light Themselves", releaseDate: "2026-12-02", coverPath: null, defaultLanguage: "en", availableLanguages: ["en", "pt-BR"], sourceLanguage: "ja" },
  fonts: [],
  pages: [
    { index: 1, imagePath: "pages/001.png", width: 600, height: 850, isSpread: false, grayscale: true, bubbles: [bubble()] },
    { index: 2, imagePath: "pages/002.png", width: 600, height: 850, isSpread: false, grayscale: true, bubbles: [] },
  ],
  ...extra,
});
const files = () => ({ "pages/001.png": png(600, 850), "pages/002.png": png(600, 850) });

const measurer = {
  measure(text, font) {
    const size = Number(/([\d.]+)px/.exec(font)[1]);
    return [...text].reduce((s, ch) => s + ((ch.codePointAt(0) ?? 0) >= 0x2e80 ? 1 : 0.5) * size, 0);
  },
};

// ---------------------------------------------------------------- layout
const L = [];
const lay = (name, b, text, lang, opts = {}) => {
  const families = opts.families ?? {};
  const fonts = opts.fonts ?? [];
  const layout = omc.layoutBubbleText(b, text, lang, { measurer, ruby: opts.ruby, fonts, families });
  L.push({ name, bubble: b, text, lang, ruby: opts.ruby !== false, fonts, families, layout });
};
const box = (extra) => bubble({ x: 0, y: 0, ...extra });
lay("en basic", box({ w: 141.24, h: 400 }), "aaaa bbbb cccc", "en");
lay("en shrink long word", box({ w: 141.24, h: 400 }), "abcdefghijkl", "en");
lay("en overflow", box({ w: 20, h: 20 }), "this text is far too long to ever fit here", "en");
lay("en sentence", bubble(), "Senpai... is it really here?", "en");
lay("pt sentence", bubble(), "Senpai... é mesmo aqui?", "pt-BR");
lay("en align left", box({ w: 300, h: 200, align: "left" }), "Left aligned\nlines here", "en");
lay("en align right", box({ w: 300, h: 200, align: "right" }), "Right aligned lines that wrap a bit more", "en");
lay("en spaces", box({ w: 300, h: 200 }), "  many   spaces\t\there  \n\n  and blank lines  ", "en");
lay("en crlf", box({ w: 300, h: 200 }), "one\r\ntwo\rthree", "en");
lay("en rect", box({ shape: "rect", w: 500, h: 120 }), "A rectangular caption box with a fair amount of text in it.", "en");
lay("en polygon textBox", box({ shape: "polygon", points: [[0, 0], [200, 10], [150, 160]], w: 200, h: 160, textBox: { x: 20, y: 20, w: 120, h: 90 } }), "Polygon text", "en");
lay("shout", box({ role: "shout", w: 300, h: 200 }), "what are you doing?!", "en");
lay("shout tr", box({ role: "shout", w: 300, h: 200 }), "istanbul iyi", "tr");
lay("sfx", box({ role: "sfx", w: 300, h: 200, fontSize: 40 }), "boom", "en");
lay("thought", box({ role: "thought", w: 300, h: 200 }), "I wonder...", "en");
lay("thought ja", box({ role: "thought", w: 300, h: 200, writingMode: "horizontal" }), "そうかな", "ja");
lay("narration bold italic", box({ role: "narration", w: 300, h: 200 }), "**Bold** and *italic* and ***both*** \\*", "en");
lay("en ruby", box({ w: 300, h: 200 }), "The {kanji|reading} word", "en");
lay("ja horizontal kinsoku", box({ w: 141.24, h: 600, writingMode: "horizontal" }), "あいうえお。かきく", "ja");
lay("ja horizontal small", box({ w: 120, h: 100, writingMode: "horizontal" }), "これは、とても長い文章です。「本当に？」", "ja");
lay("ja ideographic space", box({ w: 200, h: 100, writingMode: "horizontal" }), "あい　うえ　お", "ja");
lay("ja vertical basic", box({ w: 100, h: 300 }), "先輩…本当", "ja");
lay("ja vertical sentence", bubble(), "{先輩|せんぱい}…本当にここですか？", "ja");
lay("ja vertical punctuation", box({ w: 160, h: 300 }), "「はい、そうです。」ー〜（笑）", "ja");
lay("ja vertical tcy", box({ w: 160, h: 300 }), "第12話と123ページ!?本当!!!", "ja");
lay("ja vertical latin", box({ w: 160, h: 300 }), "OMCは最高", "ja");
lay("ja vertical newline", box({ w: 200, h: 300 }), "一行目\n二行目", "ja");
lay("ja vertical align left", box({ w: 200, h: 300, align: "left" }), "上揃え", "ja");
lay("ja vertical align right", box({ w: 200, h: 300, align: "right" }), "下揃え", "ja");
lay("ja vertical mono ruby", box({ w: 160, h: 300 }), "{漢字|かん|じ}を{読|よ}む", "ja");
lay("ja vertical group ruby", box({ w: 160, h: 300 }), "{一昨日|おととい}から（{何|なに}）", "ja");
lay("ja vertical forced", box({ w: 300, h: 200, writingMode: "vertical" }), "縦書き", "ja");
lay("ja vertical long", box({ w: 100, h: 160 }), "とても長い縦書きの文章は何列にも分かれます。", "ja");
lay("ja horizontal ruby", box({ w: 400, h: 200, writingMode: "horizontal" }), "{漢字|かんじ}", "ja");
lay("ja horizontal ruby hidden", box({ w: 400, h: 200, writingMode: "horizontal" }), "{漢字|かんじ}", "ja", { ruby: false });
lay("ja horizontal mono ruby wrap", box({ w: 120, h: 200, writingMode: "horizontal" }), "{漢字|かん|じ}の{練習|れんしゅう}をする", "ja");
lay("zh vertical", box({ w: 100, h: 300 }), "你好，世界！", "zh-Hant");
lay("ko never vertical", box({ w: 100, h: 300 }), "안녕하세요 세계", "ko");
lay("sfx vertical", box({ role: "sfx", w: 100, h: 300 }), "ドドド", "ja");
lay("supplementary", box({ w: 200, h: 200, writingMode: "horizontal" }), "𠮟る葛\u{E0100}城", "ja");
lay("embedded family", box({ fontId: "ace", w: 300, h: 200 }), "Embedded", "en", { fonts: [{ id: "ace", name: "Ace", role: "dialogue", langCodes: [], filePath: "fonts/ace.ttf", format: "ttf" }], families: { ace: "omc1-ace" } });
lay("bad fontSize", box({ w: 300, h: 200, fontSize: 3 }), "tiny", "en");

// ---------------------------------------------------------------- geometry
const shapes = [
  bubble(),
  bubble({ shape: "rect", x: 10.123, y: 20.456, w: 30.789, h: 40.111 }),
  bubble({ shape: "polygon", points: [[0, 0], [10.555, 0], [5, 9.999]], x: 0, y: 0, w: 10.555, h: 9.999 }),
];
const masks = [];
for (const b of shapes) for (const grow of [0, 1.5, 4]) masks.push({ bubble: b, grow, path: omc.maskPath(b, grow), box: omc.textBoxOf(b) });

// ---------------------------------------------------------------- validation
const vcases = [];
const v = (name, m) => vcases.push({ name, manifest: m, issues: omc.validateManifest(m) });
v("helper", manifest());
{
  const m = manifest();
  m.series.title = "";
  m.series.id = "bad id!";
  m.series.readingDirection = "ttb";
  m.series.coverPath = "../x.png";
  m.chapter.releaseDate = "2026/12/02";
  m.chapter.availableLanguages = ["en", "EN", "x1"];
  m.chapter.defaultLanguage = "fr";
  m.chapter.sourceLanguage = "j";
  m.chapter.spreadStart = "maybe";
  m.fonts = [
    { id: "a", name: "A", role: "general", langCodes: [], filePath: "fonts/a.ttf", format: "ttf" },
    { id: "a", name: "A", role: "general", langCodes: [], filePath: "fonts/a2.ttf", format: "eot" },
    { id: "", name: "", role: "general", langCodes: [], filePath: "fonts//b.ttf", format: "otf" },
  ];
  m.pages[1].imagePath = "pages/001.png";
  m.pages[1].index = 7;
  m.pages[0].bubbles = [
    bubble(),
    bubble({ id: "b1", x: 500, w: 200, fillColor: "white", textColor: "#FFF", stroke: { color: "#000000", width: 2 }, fontId: "nope", fontIds: { ja: "nope2" }, rotation: 5 }),
    bubble({ id: "b3", order: 2, w: 0, fontSize: 0, maskMode: "patch", writingMode: "vertical", textBox: { x: 0, y: 0, w: 0, h: 1 }, translations: { en: "**hi** {a|b}", fr: "salut", "1x": "", de: "a\r\nb" }, sourceText: "x\ry" }),
    bubble({ id: "b4", order: 3, shape: "polygon", points: [[0, 0], [10, 0], [5, 9]], x: 0, y: 0, w: 99, h: 9, patchPath: "patches/a.png" }),
    bubble({ id: "b5", order: 4, shape: "polygon", points: [[0, 0], [10, 0]] }),
  ];
  m.requires = ["ruby", "hologram", "polygon"];
  m.credits = [{ role: "translator", name: "T", language: "en" }, { role: "wizard", name: "" }];
  v("many problems", m);
}
v("no pages", manifest({ pages: [] }));

// ---------------------------------------------------------------- rich text and furigana
const richCases = [
  "a **b** *c*", "{漢字|かん|じ}", "{漢字|かんじ}", "\\*not\\* {a|} {b|c}", "x **y** {z|w} \\{", "***both*** end", "*open",
  "{a|b|c}", "{ab|c|d}", "{a\\|b|c}", "{a{b|c}", "{a|b\n}", "\\q\\\\", "**{bold|ruby}**", "", "*", "**", "****", "a\\", "{|x}",
];
const rich = richCases.map((t) => ({ text: t, runs: omc.parseRich(t), serialized: omc.serializeRich(omc.parseRich(t)), plain: omc.plainText(t), hasRuby: omc.hasRuby(t), hasMarkup: omc.hasMarkup(t), chars: omc.textChars(t) }));

const tokenizer = {
  dict: { 先輩: "センパイ", 本当: "ホントウ", 食べる: "タベル", 夜回り: "ヨマワリ", 一緒: "イッショ", 人々: "ヒトビト", 東京: "トウキョウ", 本気: "マジ" },
  tokenize(text) {
    const o = [];
    let i = 0;
    while (i < text.length) {
      const word = Object.keys(this.dict).find((w) => text.startsWith(w, i));
      if (word) {
        o.push({ surface_form: word, reading: this.dict[word] });
        i += word.length;
      } else {
        o.push({ surface_form: text[i], reading: "*" });
        i++;
      }
    }
    return o;
  },
};
const furiTexts = ["先輩…本当に？", "{先輩|せんぱい}と**本当**", "人々と一緒に東京へ", "*本気*で食べる", "ひらがな", "夜回りの灯"];
const furigana = furiTexts.map((t) => ({ text: t, withReadings: omc.addReadings(t, tokenizer), needs: omc.needsReadings(t) }));
const levelTexts = ["{先輩|せんぱい}と{一|いち}", "{本気|マジ}", "{人々|ひとびと}", "{漢字|かん|じ}", "{東京|とうきょう}", "{ABC|えーびーしー}", "{夜回|よまわ}り", "{葛\u{E0100}|くず}", "{齟齬|そご}"];
const levels = levelTexts.map((t) => ({ text: t, byLevel: [0, 1, 2, 3, 4, 5, 6, 7].map((l) => omc.rubyForLevel(t, l)) }));
const align = [["食べる", "タベル"], ["夜回り", "ヨマワリ"], ["です", "デス"], ["東京", "トウキョウ"], ["お茶", "オチャ"], ["取り扱い", "トリアツカイ"], ["一ヶ月", "イッカゲツ"], ["本気", "マジ"], ["今日", "*"]].map(([s, r]) => ({ surface: s, reading: r, parts: omc.alignReading(s, r) }));
const grades = Array.from("一右輩齟々葛\u{E0100}A").map((c) => ({ ch: c, grade: omc.kanjiGrade(c) ?? null }));

// ---------------------------------------------------------------- misc
const lum = ["#FFFFFF", "#000000", "#202020", "#808080", "#FF0000", "#00ff0080", "white", " #123456 ", "#abc"].map((h) => ({ hex: h, value: omc.luminance(h) }));
const tones = [0, 10, 23, 24, 25, 100, 127.5, 128, 200, 235, 236, 255].map((y) => ({ y, value: omc.einkTone(y) }));
const keys = [manifest(), manifest({ chapter: { ...manifest().chapter, volume: null, number: 10.5 } })].map((m) => ({ manifest: m, key: omc.chapterKey(m) }));

// ---------------------------------------------------------------- archives
const b64 = (u8) => Buffer.from(u8).toString("base64");
const archives = [];
{
  archives.push({ name: "helper", manifest: manifest(), bytes: b64(omc.writeOmc(manifest(), files()).bytes) });
  const m = manifest();
  m.pages[0].bubbles[0].translations.en = "**Senpai!**";
  m.pages[0].bubbles[0].stroke = { color: "#FFFFFF", width: 3 };
  archives.push({ name: "requires", manifest: m, bytes: b64(omc.writeOmc(m, files()).bytes) });
  const m2 = manifest();
  m2.pages[0].bubbles[0] = bubble({ rotation: -8, feather: 2.5, textBox: { x: 140, y: 280, w: 260, h: 140 }, fontIds: { ja: "x" }, review: { en: "draft" }, writingMode: "vertical", textColor: "#123456", points: [[100, 100], [300, 100], [200, 400]], shape: "polygon", translations: { en: "Unicode: \u0001 \"quoted\" \\ é 𠮟  " } });
  m2.credits = [{ role: "translator", name: "T", language: "en" }, { role: "cleaner", name: "C", language: null }];
  m2.rights = { artwork: { holder: "© 2026", license: null }, translations: { en: { holder: "X", license: "CC-BY-4.0" } } };
  m2.styles = [{ id: "s", name: "S", role: "shout", fontId: null, fontSize: 40, align: "center", fillColor: "#FFFFFF", stroke: { color: "#FFFFFF", width: 3 } }];
  archives.push({ name: "everything", manifest: m2, bytes: b64(omc.writeOmc(m2, { ...files(), "extra/readme.txt": new TextEncoder().encode("hi") }, { force: true }).bytes) });
}

writeFileSync(out, JSON.stringify({ layouts: L, masks, validation: vcases, rich, furigana, levels, align, grades, luminance: lum, tones, keys, archives }, null, 1));
console.log(`wrote ${out}: ${L.length} layouts, ${masks.length} masks, ${vcases.length} validations, ${archives.length} archives`);
