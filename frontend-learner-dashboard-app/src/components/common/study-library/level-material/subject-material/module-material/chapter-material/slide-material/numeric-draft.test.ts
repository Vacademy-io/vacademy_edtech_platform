import { describe, expect, it } from "vitest";
import { NUMERIC_DRAFT, numericDraftValue, numericInputText } from "./numeric-draft";

/** Types `text` one key at a time the way the quiz does: draft kept, number stored. */
const typeInto = (text: string) => {
  let draft: string | undefined;
  let answer: string | number = "";
  for (let i = 1; i <= text.length; i++) {
    const value = text.slice(0, i);
    if (!NUMERIC_DRAFT.test(value)) break;
    draft = value;
    const meant = numericDraftValue(value);
    answer = meant === null ? "" : meant;
  }
  return { shown: numericInputText(draft, answer), answer };
};

describe("numeric quiz answer box", () => {
  it("lets decimals, negatives and zero be typed", () => {
    expect(typeInto("0.67")).toEqual({ shown: "0.67", answer: 0.67 });
    expect(typeInto("12.50")).toEqual({ shown: "12.50", answer: 12.5 });
    expect(typeInto("-500")).toEqual({ shown: "-500", answer: -500 });
    expect(typeInto(".5")).toEqual({ shown: ".5", answer: 0.5 });
    expect(typeInto("0")).toEqual({ shown: "0", answer: 0 });
  });

  it("keeps a half-typed number on screen without storing an answer", () => {
    expect(typeInto("-")).toEqual({ shown: "-", answer: "" });
    expect(typeInto(".")).toEqual({ shown: ".", answer: "" });
    expect(typeInto("0.")).toEqual({ shown: "0.", answer: 0 });
  });

  it("shows the stored answer when there is no draft (resumed attempt)", () => {
    expect(numericInputText(undefined, 0.67)).toBe("0.67");
    expect(numericInputText(undefined, 0)).toBe("0");
    expect(numericInputText(undefined, undefined)).toBe("");
  });

  it("drops a stale draft once the answer changed elsewhere", () => {
    expect(numericInputText("0.67", undefined)).toBe(""); // retake cleared the answers
    expect(numericInputText("0.67", 4)).toBe("4"); // another tab answered 4
    expect(numericInputText("-", 3)).toBe("3");
  });

  it("keeps invalid text as typed, as the error message refers to it", () => {
    expect(numericInputText("12a", "12a")).toBe("12a");
  });
});
