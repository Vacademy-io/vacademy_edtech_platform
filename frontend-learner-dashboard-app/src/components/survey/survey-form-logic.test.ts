import { describe, expect, it } from "vitest";
import type { RespondentSurvey, SurveyQuestion } from "@/services/survey";
import {
  buildSurveyBlocks,
  countAnswered,
  estimateMinutes,
  firstSectionWithIssue,
  isValidEmail,
  isValidNumber,
  isValidPhone,
  isValidUrl,
  questionIssue,
  scaleValues,
  toAnswerPayload,
} from "./survey-form-logic";

const agree = [
  { id: "o1", label: "Disagree" },
  { id: "o2", label: "Neutral" },
  { id: "o3", label: "Agree" },
];
const rating = (id: string, options = agree): SurveyQuestion => ({
  id,
  type: "RATING",
  title: id,
  required: true,
  options,
});
const text = (id: string, required = false): SurveyQuestion => ({
  id,
  type: "SHORT_TEXT",
  title: id,
  required,
});

describe("buildSurveyBlocks", () => {
  it("turns neighbouring ratings with one scale into a single grid", () => {
    const blocks = buildSurveyBlocks([rating("a"), rating("b"), rating("c"), text("t")]);
    expect(blocks.map((b) => b.kind)).toEqual(["grid", "single"]);
    expect(blocks[0].kind === "grid" && blocks[0].questions).toHaveLength(3);
  });

  it("starts a new grid when the scale changes and keeps a lone rating single", () => {
    const other = [
      { id: "x1", label: "No" },
      { id: "x2", label: "Yes" },
    ];
    const blocks = buildSurveyBlocks([rating("a"), rating("b"), rating("c", other)]);
    expect(blocks.map((b) => b.kind)).toEqual(["grid", "single"]);
  });

  it("is not fooled by a text question between two ratings", () => {
    const blocks = buildSurveyBlocks([rating("a"), text("t"), rating("b")]);
    expect(blocks.map((b) => b.kind)).toEqual(["single", "single", "single"]);
  });
});

describe("questionIssue", () => {
  it("asks for a required answer and ignores blank text", () => {
    expect(questionIssue(text("t", true), undefined)).toEqual({ kind: "required" });
    expect(questionIssue(text("t", true), { text: "   " })).toEqual({ kind: "required" });
    expect(questionIssue(text("t", false), undefined)).toBeNull();
    expect(questionIssue(text("t", true), { text: "hi" })).toBeNull();
  });

  it("checks the picks of a multiple choice", () => {
    const q: SurveyQuestion = {
      id: "m",
      type: "MULTI_CHOICE",
      title: "m",
      options: agree,
      min_select: 2,
      max_select: 2,
    };
    expect(questionIssue(q, { optionIds: ["o1"] })).toEqual({ kind: "minSelect", min: 2 });
    expect(questionIssue(q, { optionIds: ["o1", "o2", "o3"] })).toEqual({ kind: "maxSelect", max: 2 });
    expect(questionIssue(q, { optionIds: ["o1", "o2"] })).toBeNull();
  });

  it("accepts a scale value of zero as an answer", () => {
    const q: SurveyQuestion = { id: "s", type: "SCALE", title: "s", required: true, scale_min: 0, scale_max: 10 };
    expect(questionIssue(q, { number: 0 })).toBeNull();
    expect(questionIssue(q, {})).toEqual({ kind: "required" });
  });
});

describe("survey level helpers", () => {
  const survey: RespondentSurvey = {
    id: "s1",
    title: "Culture",
    anonymous: true,
    sections: [
      { id: "p1", title: "One", questions: [rating("a"), text("t")] },
      { id: "p2", title: "Two", questions: [text("u", true)] },
    ],
  };

  it("finds the first page that still needs an answer", () => {
    expect(firstSectionWithIssue(survey, { a: { optionIds: ["o1"] } })).toBe(1);
    expect(firstSectionWithIssue(survey, { a: { optionIds: ["o1"] }, u: { text: "x" } })).toBe(-1);
    expect(firstSectionWithIssue(survey, {})).toBe(0);
  });

  it("sends only answered questions, text trimmed", () => {
    const answers = { a: { optionIds: ["o2"] }, t: { text: "  " }, u: { text: " fine " } };
    expect(toAnswerPayload(survey, answers)).toEqual([
      { question_id: "a", option_ids: ["o2"] },
      { question_id: "u", text: "fine" },
    ]);
    expect(countAnswered(survey, answers)).toBe(2);
  });
});

describe("scaleValues", () => {
  it("lists the numbers of the scale, 0 to 10 included", () => {
    const q: SurveyQuestion = { id: "s", type: "SCALE", title: "s", scale_min: 0, scale_max: 10 };
    expect(scaleValues(q)).toHaveLength(11);
    expect(scaleValues({ ...q, scale_min: 1, scale_max: 5 })).toEqual([1, 2, 3, 4, 5]);
  });
});

describe("contact-style fields", () => {
  const field = (type: SurveyQuestion["type"], required = false): SurveyQuestion => ({
    id: "f",
    type,
    title: "f",
    required,
  });

  it("accepts the shapes people really type", () => {
    expect(isValidEmail("ravi.k@example.co.in")).toBe(true);
    expect(isValidPhone("+91 98765-43210")).toBe(true);
    expect(isValidPhone("(020) 2553 1234")).toBe(true);
    expect(isValidNumber("-12.5")).toBe(true);
    expect(isValidNumber("1e3")).toBe(true);
    expect(isValidUrl("https://example.com/a?b=1")).toBe(true);
  });

  it("refuses what is clearly not that kind of value", () => {
    expect(isValidEmail("ravi@")).toBe(false);
    expect(isValidEmail("ravi example.com")).toBe(false);
    expect(isValidPhone("abc")).toBe(false);
    expect(isValidPhone("12345")).toBe(false); // too short
    expect(isValidPhone("1234567890123456")).toBe(false); // too long
    expect(isValidNumber("12abc")).toBe(false);
    expect(isValidNumber("")).toBe(false);
    expect(isValidUrl("example.com")).toBe(false);
    expect(isValidUrl("javascript:alert(1)")).toBe(false);
    expect(isValidUrl("ftp://example.com")).toBe(false);
  });

  it("reports a bad value as invalid, and a blank optional one as fine", () => {
    expect(questionIssue(field("EMAIL"), { text: "nope" })).toEqual({ kind: "invalid", field: "EMAIL" });
    expect(questionIssue(field("PHONE"), { text: "abc" })).toEqual({ kind: "invalid", field: "PHONE" });
    expect(questionIssue(field("EMAIL"), { text: "  " })).toBeNull();
    expect(questionIssue(field("EMAIL", true), { text: "" })).toEqual({ kind: "required" });
    expect(questionIssue(field("EMAIL", true), { text: "a@b.co" })).toBeNull();
  });

  it("sends the trimmed text of a contact field", () => {
    const survey = {
      id: "s",
      title: "t",
      sections: [{ id: "x", title: "", questions: [field("PHONE")] }],
    } as unknown as RespondentSurvey;
    expect(toAnswerPayload(survey, { f: { text: "  98765 43210 " } })).toEqual([
      { question_id: "f", text: "98765 43210" },
    ]);
  });
});

describe("estimateMinutes", () => {
  const survey = (types: SurveyQuestion["type"][]): RespondentSurvey =>
    ({
      id: "s",
      title: "t",
      sections: [{ id: "x", title: "", questions: types.map((type, i) => ({ id: String(i), type, title: "q" })) }],
    }) as unknown as RespondentSurvey;

  it("is at least one minute", () => {
    expect(estimateMinutes(survey(["RATING"]))).toBe(1);
  });

  it("counts ticking and typing differently", () => {
    // 60 ticks = 10 min; 5 long answers add 5 more.
    const ticks = Array.from({ length: 60 }, () => "RATING" as const);
    expect(estimateMinutes(survey(ticks))).toBe(10);
    expect(estimateMinutes(survey([...ticks, ...Array.from({ length: 5 }, () => "LONG_TEXT" as const)]))).toBe(15);
  });
});
