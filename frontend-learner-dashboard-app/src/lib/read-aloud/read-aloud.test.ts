// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { languageOf, pickVoice } from "./device-voice";
import { FRAME_READER_SCRIPT } from "./frame-reader";
import { createPageReader, type PageReader } from "./page-reader";
import { pdfParagraphs } from "./pdf-text";

const reader = createPageReader(document, window);
const texts = (html: string, r: PageReader = reader) => {
  document.body.innerHTML = html;
  return r.collect(document.body).map((s) => s.text);
};

describe("what is read from a page", () => {
  it("reads sentences in order and keeps inline words together", () => {
    expect(texts("<h2>Germ theory</h2><p>One <b style=\"display:inline\">agent</b> causes just one single disease. People believed it for a long time.</p>")).toEqual([
      "Germ theory",
      "One agent causes just one single disease.",
      "People believed it for a long time.",
    ]);
  });

  it("leaves out what is not content", () => {
    expect(
      texts(
        `<style>.a{}</style><nav>Menu</nav><p style="display:none">Hidden answer</p><button>Show answer</button>
         <span aria-hidden="true">icon</span><details><summary>More</summary><p>Closed text</p></details><p>Kept.</p>`,
      ),
    ).toEqual(["More", "Kept."]);
  });

  it("reads a table row as one line", () => {
    expect(texts("<table><tr><td>Vitamin A</td><td>Night blindness</td></tr><tr><td>Vitamin C</td><td>Scurvy</td></tr></table>")).toEqual([
      "Vitamin A, Night blindness",
      "Vitamin C, Scurvy",
    ]);
  });

  it("does not stop at abbreviations, and cuts a very long sentence", () => {
    const one = reader.split("Dr. Prakash explains it in Fig. 1.2 of the book, e.g. the pyramid of needs.");
    expect(one).toHaveLength(1);
    const long = reader.split(`${"a long clause of words, ".repeat(40)}and the end.`);
    expect(long.length).toBeGreaterThan(3);
    expect(Math.max(...long.map((s) => s.text.length))).toBeLessThanOrEqual(260);
  });

  it("splits Hindi at the danda", () => {
    expect(reader.split("नर्सिंग एक कला और एक विज्ञान भी है। यह रोगी की देखभाल करना सिखाती है।")).toHaveLength(2);
  });

  it("works on its own source, as it is injected into a slide's frame", () => {
    const make = new Function(`return (${createPageReader.toString()})`)() as typeof createPageReader;
    expect(texts("<p>The first point is here to be read. The second point is here to be read.</p>", make(document, window))).toHaveLength(2);
    expect(FRAME_READER_SCRIPT.match(/<\/script/gi)).toHaveLength(1);
  });
});

describe("text of a PDF page", () => {
  const item = (str: string, y: number, height = 10, hasEOL = true) => ({ str, height, hasEOL, transform: [1, 0, 0, 1, 0, y] });
  it("joins lines, rejoins split words, separates headings and drops page numbers", () => {
    expect(
      pdfParagraphs([
        item("HEALTH FACTORS", 700, 16),
        item("Heredity and environ-", 680),
        item("ment shape health", 668),
        item("every day.", 656),
        item("5", 40),
      ]),
    ).toEqual(["HEALTH FACTORS", "Heredity and environment shape health every day."]);
  });
});

describe("which voice", () => {
  it("goes by the script of the sentence", () => {
    expect(languageOf("Nursing is an art")).toBe("en-IN");
    expect(languageOf("Maslow की hierarchy क्या है और क्यों ज़रूरी है")).toBe("hi-IN");
    expect(languageOf("La enfermera cuida", "es")).toBe("es");
  });
  it("prefers the exact locale and never another language", () => {
    const v = (lang: string, name = lang) => ({ lang, name, default: false }) as SpeechSynthesisVoice;
    expect(pickVoice([v("en-US"), v("en_IN"), v("hi-IN")], "en-IN")?.lang).toBe("en_IN");
    expect(pickVoice([v("en-US")], "ta-IN")).toBeNull();
  });
});
