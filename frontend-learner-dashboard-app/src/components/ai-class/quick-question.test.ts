import { describe, expect, it } from "vitest";

import { NO_RIGHT, questionFrom } from "./quick-question";

const draft = (over: object = {}) => ({ prompt: "  What is\n 2 + 2? ", options: ["", "", "", ""], right: NO_RIGHT, seconds: 30, ...over });

describe("a question typed for the whole class", () => {
  it("without choices is one that everyone answers in their own words", () => {
    expect(questionFrom(draft())).toEqual({ question: { prompt: "What is 2 + 2?", options: [], seconds: 30 } });
    // A right answer marked among empty choices means nothing.
    expect(questionFrom(draft({ right: "1" }))).toEqual({ question: { prompt: "What is 2 + 2?", options: [], seconds: 30 } });
  });

  it("with choices and no right one is a poll", () => {
    expect(questionFrom(draft({ options: ["tea", " coffee "] }))).toEqual({
      question: { prompt: "What is 2 + 2?", options: ["tea", "coffee"], seconds: 30 },
    });
  });

  it("keeps the right answer on the same choice when empty ones before it are left out", () => {
    expect(questionFrom(draft({ options: ["", "3", "", "4"], right: "3" }))).toEqual({
      question: { prompt: "What is 2 + 2?", options: ["3", "4"], correct: 1, seconds: 30 },
    });
  });

  it("says what is missing", () => {
    expect(questionFrom(draft({ prompt: "  " }))).toEqual({ problem: "prompt" });
    expect(questionFrom(draft({ options: ["4", "", ""] }))).toEqual({ problem: "one_option" });
    expect(questionFrom(draft({ options: ["3", "4", ""], right: "2" }))).toEqual({ problem: "right_empty" });
  });

  it("cuts what the teacher would cut", () => {
    const made = questionFrom(draft({ prompt: "p".repeat(400), options: ["a".repeat(200), "b", "c", "d", "e", "f", "g"] }));
    expect("question" in made && [made.question.prompt.length, made.question.options.length, made.question.options[0]?.length]).toEqual([300, 6, 120]);
  });
});
