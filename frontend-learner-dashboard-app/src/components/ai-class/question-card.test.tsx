import i18n from "i18next";
import { renderToStaticMarkup } from "react-dom/server";
import { initReactI18next } from "react-i18next";
import { beforeAll, expect, it, vi } from "vitest";

import { initialClassState, type OpenQuestion } from "@/lib/ai-class/class-state";
import type { AiClassController } from "@/lib/ai-class/controller";
import type { QuizKind } from "@/lib/ai-class/protocol";
import en from "@/locales/en/aiClass.json";

import { QuestionCard } from "./QuestionCard";

vi.mock("@/lib/auth/axiosInstance", () => ({ default: {} }));

beforeAll(async () => {
  await i18n.use(initReactI18next).init({ lng: "en", resources: { en: { aiClass: en } }, interpolation: { escapeValue: false } });
});

it("says before the answer whether a question counts", () => {
  const label = (number: number, kind: QuizKind): string => {
    const round = { round_id: "r", kind, prompt: "Which is a speed?", options: kind === "open" ? [] : ["10 m", "10 m/s"], number, seconds: 20, closes_at_ms: 25_000 };
    const question = { round, closed: false, answer: { status: "open", choice: null, text: null } } as unknown as OpenQuestion;
    const controller = { state: initialClassState(), serverNow: () => 6_000 } as unknown as AiClassController;
    const page = renderToStaticMarkup(<QuestionCard controller={controller} question={question} />);
    return page.match(/<header[^>]*>.*?<span[^>]*>(.*?)<\/span>/)![1];
  };
  expect(label(3, "mcq")).toBe("Question 3");
  expect(label(3, "open")).toBe("Question 3");
  expect(label(3, "poll")).toBe(en.question.poll);
  // Asked on the spot by whoever runs the class: with a right answer it counts, as the points after it say.
  expect(label(0, "mcq")).toBe(en.question.quick);
  expect(label(0, "poll")).toBe(en.question.poll);
  // Typed freely, or the guess before a topic: nobody marks those.
  expect(label(0, "open")).toBe(en.question.guess);
});
