// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from "vitest";
import {
  assignmentDraftKey,
  buildAssignmentAnswers,
  clearAssignmentDraft,
  loadAssignmentDraft,
  mergeQuestionDetails,
  needsQuestionDetails,
  saveAssignmentDraft,
} from "./assignment-answers";

describe("buildAssignmentAnswers", () => {
  const questions = [
    { id: "q1", question_type: "LONG_ANSWER" },
    { id: "q2", question_type: "MCQS" },
    { id: "q3", question_type: "MCQM" },
    { id: "q4", question_type: "ONE_WORD" },
    { id: "q5", question_type: "NUMERIC" },
  ];

  it("sends typed text, chosen options and keypad numbers, in question order", () => {
    const answers = buildAssignmentAnswers(
      questions,
      {
        q1: { value: "Le lendemain, je suis parti.", type: "LONG_ANSWER" },
        q2: { value: "opt-b", type: "MCQS" },
        q3: { value: ["opt-a", "opt-c"], type: "MCQM" },
      },
      { q5: " 42 " }
    );

    expect(answers).toEqual([
      { question_id: "q1", answer_text: "Le lendemain, je suis parti." },
      { question_id: "q2", selected_option_ids: ["opt-b"] },
      { question_id: "q3", selected_option_ids: ["opt-a", "opt-c"] },
      { question_id: "q5", answer_text: "42" },
    ]);
  });

  it("leaves out blank answers and questions that are not on the slide", () => {
    const answers = buildAssignmentAnswers(
      questions,
      {
        q1: { value: "   ", type: "LONG_ANSWER" },
        q3: { value: [], type: "MCQM" },
        q2: { value: "", type: "MCQS" },
        other: { value: "not on this slide", type: "ONE_WORD" },
      },
      { q5: "" }
    );

    expect(answers).toEqual([]);
  });

  it("drops a draft value saved while the question had another type", () => {
    const answers = buildAssignmentAnswers(
      [
        { id: "was-numeric", question_type: "LONG_ANSWER" },
        { id: "was-text", question_type: "MCQS" },
        { id: "untyped" },
      ],
      {
        "was-numeric": { value: "my essay", type: "LONG_ANSWER" },
        "was-text": { value: "typed when it was one word", type: "ONE_WORD" },
        untyped: { value: "no input was shown", type: "" },
      },
      { "was-numeric": "7" }
    );

    expect(answers).toEqual([{ question_id: "was-numeric", answer_text: "my essay" }]);
  });

  it("keeps one option for a single choice", () => {
    const answers = buildAssignmentAnswers(
      [{ id: "q", question_type: "TRUE_FALSE" }],
      { q: { value: ["t", "f"], type: "TRUE_FALSE" } },
      {}
    );
    expect(answers).toEqual([{ question_id: "q", selected_option_ids: ["t"] }]);
  });
});

describe("question details for the chapter view", () => {
  it("adds the types and options the chapter list lacks, keeping the translated texts", () => {
    const chapter = [
      { id: "q1", text_data: { content: "Décrivez" } },
      { id: "q2", text_data: { content: "Choisissez" } },
    ];
    const full = [
      { id: "q1", text_data: { content: "Describe" }, question_type: "LONG_ANSWER", options: [] },
      { id: "q2", text_data: { content: "Choose" }, question_type: "MCQS", options: [{ id: "o1" }] },
    ];

    expect(needsQuestionDetails(chapter)).toBe(true);
    const merged = mergeQuestionDetails<{
      id: string;
      text_data: { content: string };
      question_type?: string;
      options?: unknown[];
    }>(chapter, full);

    expect(merged.map((q) => [q.text_data.content, q.question_type])).toEqual([
      ["Décrivez", "LONG_ANSWER"],
      ["Choisissez", "MCQS"],
    ]);
    expect(merged[1].options).toEqual([{ id: "o1" }]);
    expect(needsQuestionDetails(merged)).toBe(false);
    expect(mergeQuestionDetails(chapter, undefined)).toBe(chapter);
  });
});

describe("assignment draft on the device", () => {
  const key = assignmentDraftKey("learner-1", "slide-1");

  beforeEach(() => localStorage.clear());

  it("keeps answers until they are submitted", () => {
    const draft = {
      responses: { q1: { value: "Ağaç, très bien", type: "LONG_ANSWER" } },
      numerics: { q2: "7" },
    };

    expect(saveAssignmentDraft(key, draft)).toBe(true);
    expect(loadAssignmentDraft(key)).toEqual(draft);

    clearAssignmentDraft(key);
    expect(loadAssignmentDraft(key)).toBeNull();
  });

  it("is per learner and per slide", () => {
    expect(assignmentDraftKey("learner-1", "slide-1")).not.toBe(assignmentDraftKey("learner-2", "slide-1"));
    expect(assignmentDraftKey("learner-1", "slide-1")).not.toBe(assignmentDraftKey("learner-1", "slide-2"));
  });

  it("removes an empty draft and ignores one it cannot read", () => {
    saveAssignmentDraft(key, { responses: { q1: { value: "x", type: "ONE_WORD" } }, numerics: {} });
    saveAssignmentDraft(key, { responses: {}, numerics: {} });
    expect(localStorage.getItem(key)).toBeNull();

    localStorage.setItem(key, "{not json");
    expect(loadAssignmentDraft(key)).toBeNull();
  });
});
