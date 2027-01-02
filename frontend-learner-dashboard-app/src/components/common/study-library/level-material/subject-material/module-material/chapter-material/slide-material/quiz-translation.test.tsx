// @vitest-environment jsdom
/**
 * Side-by-side quiz translation: reading the server answer, finding a text's
 * translation, the learner's show / hide choice, and the two-column view.
 */
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  NO_QUIZ_TRANSLATION,
  QUIZ_TRANSLATION_VISIBLE_KEY,
  hasQuizTranslation,
  parseQuizTranslation,
  readQuizTranslationVisible,
  originalFor,
  translationDir,
  translationFor,
  writeQuizTranslationVisible,
} from "./quiz-translation";
import { QuizOptionTranslation, QuizSideBySide, QuizTranslationToggle } from "./quiz-translation-view";

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

vi.mock("react-i18next", () => ({
  useTranslation: () => ({
    t: (key: string, opts?: Record<string, unknown>) => `${key}${opts ? JSON.stringify(opts) : ""}`,
  }),
}));

let root: Root | null = null;
let host: HTMLDivElement | null = null;
const draw = (node: React.ReactNode) => {
  host = document.createElement("div");
  document.body.appendChild(host);
  root = createRoot(host);
  act(() => root!.render(node));
  return host;
};
afterEach(() => {
  act(() => root?.unmount());
  host?.remove();
  root = null;
  host = null;
});

describe("parseQuizTranslation", () => {
  it("reads the language, its label and the non-empty translations", () => {
    const parsed = parseQuizTranslation({
      locale: "tr",
      label: "Türkçe",
      translations: { "rt-q": "<p>Soru</p>", "rt-blank": "  ", "rt-bad": 3 },
      originals: { "rt-q": "<p>Question</p>" },
    });
    expect(parsed).toEqual({
      locale: "tr",
      label: "Türkçe",
      translations: { "rt-q": "<p>Soru</p>" },
      originals: { "rt-q": "<p>Question</p>" },
    });
    expect(originalFor(parsed, "rt-q")).toBe("<p>Question</p>");
    expect(originalFor(parsed, "rt-missing")).toBeNull();
    // An older server sends no originals: the slide's own text is used.
    expect(parseQuizTranslation({ locale: "tr", translations: { a: "x" } }).originals).toEqual({});
    expect(hasQuizTranslation(parsed)).toBe(true);
    expect(translationFor(parsed, "rt-q")).toBe("<p>Soru</p>");
    expect(translationFor(parsed, "rt-missing")).toBeNull();
    expect(translationFor(parsed, undefined)).toBeNull();
  });

  it("means no translation for an off quiz or anything unexpected", () => {
    expect(parseQuizTranslation({ locale: null, label: null, translations: {} })).toEqual(NO_QUIZ_TRANSLATION);
    expect(parseQuizTranslation(null)).toEqual(NO_QUIZ_TRANSLATION);
    expect(parseQuizTranslation("tr")).toEqual(NO_QUIZ_TRANSLATION);
    expect(hasQuizTranslation(parseQuizTranslation({ locale: "tr", translations: {} }))).toBe(false);
    expect(parseQuizTranslation({ locale: "tr", translations: { a: "x" } }).label).toBe("tr");
  });
});

describe("translationDir", () => {
  it("flows right to left only for right-to-left scripts", () => {
    expect(translationDir("ar")).toBe("rtl");
    expect(translationDir("ur-PK")).toBe("rtl");
    expect(translationDir("hi")).toBeUndefined();
    expect(translationDir("de")).toBeUndefined();
    expect(translationDir(null)).toBeUndefined();
  });

  it("is set on the translation box", () => {
    const el = draw(<QuizSideBySide originalHtml="<p>Q</p>" translationHtml="<p>س</p>" locale="ar" label="العربية" />);
    expect(el.querySelector('[data-testid="quiz-translation"]')!.getAttribute("dir")).toBe("rtl");
  });
});

describe("show / hide choice", () => {
  beforeEach(() => localStorage.removeItem(QUIZ_TRANSLATION_VISIBLE_KEY));

  it("is shown until the learner hides it, and the choice is kept", () => {
    expect(readQuizTranslationVisible()).toBe(true);
    writeQuizTranslationVisible(false);
    expect(readQuizTranslationVisible()).toBe(false);
    writeQuizTranslationVisible(true);
    expect(readQuizTranslationVisible()).toBe(true);
  });
});

describe("QuizSideBySide", () => {
  it("puts the original and the translation side by side, the translation marked with its language", () => {
    const el = draw(
      <QuizSideBySide originalHtml="<p>Je ___ allé.</p>" translationHtml="<p>___ gittim.</p>" locale="tr" label="Türkçe" />
    );
    const grid = el.querySelector('[data-testid="quiz-side-by-side"]')!;
    expect(grid.className).toContain("md:grid-cols-2");
    expect(grid.children).toHaveLength(2);
    expect(grid.children[0]!.textContent).toBe("Je ___ allé.");
    const translation = el.querySelector('[data-testid="quiz-translation"]')!;
    expect(translation.getAttribute("lang")).toBe("tr");
    expect(translation.textContent).toBe("Türkçe___ gittim.");
  });

  it("shows the original alone when there is no translation", () => {
    const el = draw(<QuizSideBySide originalHtml="<p>Je ___ allé.</p>" translationHtml={null} locale="tr" label="Türkçe" />);
    expect(el.querySelector('[data-testid="quiz-side-by-side"]')).toBeNull();
    expect(el.textContent).toBe("Je ___ allé.");
  });

  it("draws an option translation only when there is one", () => {
    let el = draw(<QuizOptionTranslation html="Seçenek" locale="tr" />);
    expect(el.querySelector('[data-testid="quiz-option-translation"]')!.getAttribute("lang")).toBe("tr");
    act(() => root?.unmount());
    host?.remove();
    el = draw(<QuizOptionTranslation html={null} locale="tr" />);
    expect(el.textContent).toBe("");
  });
});

describe("QuizTranslationToggle", () => {
  it("names the language and says what a click does", () => {
    const onToggle = vi.fn();
    const el = draw(<QuizTranslationToggle label="Türkçe" visible onToggle={onToggle} />);
    const button = el.querySelector("button")!;
    expect(button.getAttribute("aria-pressed")).toBe("true");
    expect(button.textContent).toContain('quizViewer.translation.hide{"language":"Türkçe"}');
    act(() => button.click());
    expect(onToggle).toHaveBeenCalledTimes(1);
  });
});
