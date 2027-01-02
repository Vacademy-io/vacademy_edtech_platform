// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import type { QuestionDto } from "@/types/assessment";
import { buildSurveyBlocks, isNumberScale } from "./survey-blocks";

const options = (labels: string[]) =>
  labels.map((label, i) => ({
    id: `o${i}`,
    preview_id: `o${i}`,
    question_id: "q",
    text: { id: `t${i}`, type: "HTML", content: label },
    media_id: "",
    option_order: i + 1,
    created_on: "",
    updated_on: "",
  }));

const question = (
  id: string,
  order: number,
  type: string,
  labels: string[] = [],
): QuestionDto =>
  ({
    question_id: id,
    question_order: order,
    question_type: type,
    question: { id, type: "HTML", content: id },
    options: options(labels),
  }) as unknown as QuestionDto;

const AGREE = ["1", "2", "3", "4", "5", "NA"];

describe("buildSurveyBlocks", () => {
  it("turns neighbours that share a scale into one grid", () => {
    const blocks = buildSurveyBlocks([
      question("a", 1, "MCQS", AGREE),
      question("b", 2, "MCQS", AGREE),
      question("c", 3, "MCQS", AGREE),
    ]);
    expect(blocks).toHaveLength(1);
    expect(blocks[0].kind).toBe("grid");
  });

  it("keeps a lone scale question and open text as single cards", () => {
    const blocks = buildSurveyBlocks([
      question("a", 1, "MCQS", AGREE),
      question("b", 2, "LONG_ANSWER"),
    ]);
    expect(blocks.map((b) => b.kind)).toEqual(["single", "single"]);
  });

  it("starts a new grid when the scale changes", () => {
    const blocks = buildSurveyBlocks([
      question("a", 1, "MCQS", AGREE),
      question("b", 2, "MCQS", AGREE),
      question("c", 3, "MCQS", ["Yes", "No", "Maybe"]),
      question("d", 4, "MCQS", ["Yes", "No", "Maybe"]),
    ]);
    expect(blocks.map((b) => b.kind)).toEqual(["grid", "grid"]);
  });

  it("orders by question_order, not by array order", () => {
    const blocks = buildSurveyBlocks([
      question("b", 2, "MCQS", AGREE),
      question("a", 1, "MCQS", AGREE),
    ]);
    expect(blocks[0].kind === "grid" && blocks[0].questions[0].question_id).toBe("a");
  });

  it("never grids multi-choice questions", () => {
    const blocks = buildSurveyBlocks([
      question("a", 1, "MCQM", AGREE),
      question("b", 2, "MCQM", AGREE),
    ]);
    expect(blocks.map((b) => b.kind)).toEqual(["single", "single"]);
  });
});

describe("isNumberScale", () => {
  it("is true for a 0-10 scale", () => {
    const labels = Array.from({ length: 11 }, (_, i) => String(i));
    expect(isNumberScale(question("n", 1, "MCQS", labels))).toBe(true);
  });

  it("is false for worded options", () => {
    expect(isNumberScale(question("w", 1, "MCQS", ["Low", "Medium", "High", "Top", "Max"]))).toBe(false);
  });
});
